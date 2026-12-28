package com.aurora.client.config;

import com.aurora.client.config.profile.ControlsBridge;
import com.aurora.client.config.profile.PortableProfile;
import com.aurora.client.config.profile.Profile;
import com.aurora.client.config.profile.ProfileManager;
import com.google.gson.Gson;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConfigSafetyNetTest {
    private static final Gson GSON = new Gson();

    @TempDir
    Path tempDir;

    @Test void legacyHitboxesMigrateOnDiskAndOnProfileSwitch() throws Exception {
        Files.writeString(tempDir.resolve("aurora.json"), """
                {"hitboxEnabled":false,"hitboxTargetEnabled":true,"hitboxColor":123,
                 "hitboxTargetColor":456,"hitboxLineWidth":3.5,"hitboxLookLength":7,
                 "hitboxTargetLookDirection":true,"hitboxProjectileColorEnabled":true,
                 "hitboxProjectileColor":789,"hitboxProjectileLineWidth":5}
                """);
        AuroraConfig.load();
        var cfg = AuroraConfig.get();
        assertTrue(cfg.hitboxEnabled);
        var boxes = cfg.hitboxGroups;
        assertNull(boxes.hostile.resolve(false, false));
        assertEquals(123, boxes.passive.normal.color);
        assertEquals(456, boxes.players.resolve(true, false).color);
        assertEquals(3.5, boxes.players.targeted.width);
        assertEquals(7, boxes.players.targeted.lookLength);
        assertTrue(boxes.players.targeted.lookDirection);
        assertEquals(789, boxes.projectiles.targeted.color);
        assertEquals(5, boxes.projectiles.normal.width);
        assertTrue(AuroraConfig.saveBlocking());
        AuroraConfig.load();
        cfg = AuroraConfig.get();
        assertFalse(cfg.hitboxGroups.players.showNormal);
        var manager = ProfileManager.getInstance();
        manager.load();
        assertTrue(manager.flushPending(5000));
        Files.writeString(tempDir.resolve("profiles/Legacy.json"), """
                {"name":"Legacy","fields":{"hitboxEnabled":true,"hitboxTargetEnabled":false,
                 "hitboxColor":321,"hitboxProjectileColorEnabled":false}}
                """);
        manager.load();
        assertTrue(manager.switchTo("Legacy"));
        assertEquals(321, cfg.hitboxGroups.projectiles.resolve(false, false).color);
        assertNull(cfg.hitboxGroups.players.resolve(true, false));
        assertTrue(manager.switchTo("default"));
        assertEquals(789, cfg.hitboxGroups.projectiles.targeted.color);
    }

    @Test void hitboxGroupsRoundTripThroughGameplaySharingAndReset() {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var cfg = AuroraConfig.get();
        var prefs = new FeaturePreferences("hitbox", List.of("hitbox"));
        assertFalse(prefs.modified(cfg));
        cfg.hitboxGroups.neutral.sneakOnly = true;
        cfg.hitboxGroups.players.targeted.width = 4.5;
        cfg.hitboxGroups.items.enabled = false;
        assertTrue(prefs.modified(cfg));
        String shared = manager.exportActive(PortableProfile.Section.GAMEPLAY);
        assertFalse(manager.exportActive(PortableProfile.Section.APPEARANCE).contains("hitboxGroups"));
        AuroraConfig.resetByPrefix("hitbox");
        assertFalse(prefs.modified(cfg));
        assertTrue(cfg.hitboxGroups.items.enabled);
        assertThrows(IllegalArgumentException.class, () -> manager.importCopy(shared.replace("4.5", "1000.0")));
        assertTrue(manager.switchTo(manager.importCopy(shared)));
        assertEquals(4.5, cfg.hitboxGroups.players.targeted.width);
        assertFalse(cfg.hitboxGroups.items.enabled);
        assertTrue(cfg.hitboxGroups.neutral.sneakOnly);
        assertFalse(cfg.hitboxGroups.passive.sneakOnly);
    }

    @Test void historySurvivesReloadAndRestoresAnInactiveCopy() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var cfg = AuroraConfig.get();
        cfg.crosshairSize = 9;
        assertTrue(manager.create("Travel"));
        cfg.crosshairSize = 14;
        assertTrue(manager.preview("Travel").get().changed().contains("crosshairSize"));
        assertEquals(14, cfg.crosshairSize);
        assertTrue(manager.switchTo("Travel"));
        cfg.crosshairSize = 12;
        assertTrue(manager.switchTo("default"));
        assertTrue(manager.switchTo("Travel"));
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(manager.flushPending(5000));
        AuroraConfig.load();
        manager.load();
        var versions = manager.revisions().get();
        assertEquals(2, versions.size());
        var restored = manager.restoreCopy(versions.getLast());
        assertEquals("Travel", manager.currentProfile());
        assertEquals(12, AuroraConfig.get().crosshairSize);
        assertTrue(manager.switchTo(restored));
        assertEquals(9, AuroraConfig.get().crosshairSize);
        assertTrue(manager.delete("Travel"));
        assertTrue(manager.create("Travel"));
        assertTrue(manager.switchTo("Travel"));
        assertEquals(1, manager.revisions().get().size());
    }

    @Test void selectiveSharingKeepsOtherSettingsAndLocalPreferences() {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var cfg = AuroraConfig.get();
        var crosshair = new FeaturePreferences("crosshair", List.of("crosshair"));
        assertFalse(crosshair.modified(cfg));
        cfg.crosshairSize = 9;
        assertTrue(crosshair.modified(cfg));
        cfg.zoomLevel = 3;
        String full = manager.exportActive();
        cfg.crosshairSize = 11;
        cfg.zoomLevel = 7;
        var copy = manager.importCopy(full, com.aurora.client.config.profile.PortableProfile.Section.APPEARANCE);
        cfg.favoriteFeatureIds.add("zoom"); // Legacy data remains inert and local.
        for (int i = 0; i < 15; i++) FeaturePreferences.edited(cfg, "id" + i);
        FeaturePreferences.edited(cfg, "id12");
        assertTrue(manager.switchTo(copy));
        assertEquals(9, cfg.crosshairSize);
        assertEquals(7, cfg.zoomLevel);
        assertEquals(List.of("zoom"), cfg.favoriteFeatureIds);
        assertEquals(10, cfg.recentFeatureIds.size());
        assertEquals("id12", cfg.recentFeatureIds.getFirst());
        var hud = manager.exportActive(com.aurora.client.config.profile.PortableProfile.Section.HUD);
        assertTrue(hud.contains("moduleLayouts"));
        assertFalse(hud.contains("crosshairSize"));
        assertFalse(manager.exportActive().contains("recentFeatureIds"));
    }

    @Test void pairedSaveUsesOneRevisionAndTheLoadedMetadata() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        assertTrue(manager.setIcon("default", "star"));
        assertTrue(manager.setServers("default", List.of("example.org")));
        assertTrue(manager.flushPending(5000));
        var path = tempDir.resolve("profiles/default.json");
        var original = GSON.fromJson(Files.readString(path), Profile.class);
        Files.delete(path); // No disk read can supply metadata for the next save.
        var live = AuroraConfig.get();
        live.crosshairSize = 8;
        manager.saveCurrentWithConfig();
        live.crosshairSize = 12;
        assertTrue(manager.flushPending(5000));
        assertTrue(AuroraConfig.flushPending(5000));
        var profile = GSON.fromJson(Files.readString(path), Profile.class);
        var saved = GSON.fromJson(Files.readString(tempDir.resolve("aurora.json")), AuroraConfig.class);
        assertEquals(original.createdAtMs, profile.createdAtMs);
        assertEquals("star", profile.icon);
        assertEquals(List.of("example.org"), profile.servers);
        assertEquals(8, profile.fields.get("crosshairSize").getAsInt());
        assertEquals(8, saved.crosshairSize);
        long revision = GSON.toJsonTree(profile).getAsJsonObject().get("revision").getAsLong();
        assertTrue(revision > 0);
        assertEquals(revision, saved.checkpointRevision("default"));
    }

    @Test void interruptedControlSaveBelongsToTheIncomingProfile() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var cfg = AuroraConfig.get();
        cfg.profilesOwnControls = true;
        var interrupted = new java.util.concurrent.atomic.AtomicReference<String>();
        manager.setControlsBridge(new ControlsBridge() {
            public Map<String, String> capture() { return Map.of("key.jump", "key.keyboard.k"); }
            public void apply(Map<String, String> controls) {
                cfg.vanillaKeyModifiers.put("key.jump", 1);
                AuroraConfig.save();
                if (!AuroraConfig.flushPending(5000)) return;
                try { interrupted.set(Files.readString(tempDir.resolve("aurora.json"))); }
                catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
            }
        });
        try {
            cfg.crosshairSize = 17;
            assertTrue(manager.create("Arena"));
            cfg.crosshairSize = 4;
            manager.saveCurrentWithConfig();
            assertTrue(manager.switchAsync("Arena", Runnable::run).get());
        } finally {
            manager.setControlsBridge(null);
        }
        assertTrue(manager.flushPending(5000));
        assertTrue(AuroraConfig.flushPending(5000));
        assertNotNull(interrupted.get());
        Files.writeString(tempDir.resolve("aurora.json"), interrupted.get());
        AuroraConfig.load();
        manager.load();
        assertEquals("Arena", manager.currentProfile());
        assertEquals(17, AuroraConfig.get().crosshairSize);
        assertTrue(manager.switchTo("default"));
        assertEquals(4, AuroraConfig.get().crosshairSize);
    }

    @Test void recoveryConvertsLegacyKeysBeforeOverlayingSharedControls() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        assertTrue(manager.flushPending(5000));
        Path legacy = tempDir.resolve("profiles/Legacy.json");
        Files.writeString(legacy, """
                {"name":"Legacy","fields":{"zoomKey":67,"keystrokesExtraKeys":[65]}}
                """);
        manager.load();
        var cfg = AuroraConfig.get();
        cfg.profilesOwnControls = false;
        assertTrue(manager.switchAsync("Legacy", Runnable::run).get());
        assertEquals(0, cfg.checkpointRevision("Legacy"), "pointer-only save");
        cfg.crosshairSize = 13;
        AuroraConfig.save();
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(manager.flushPending(5000));
        AuroraConfig.load();
        manager.load();
        assertTrue(manager.flushPending(5000));
        var fields = GSON.fromJson(Files.readString(legacy), Profile.class).fields;
        assertEquals(6, fields.get("zoomKey").getAsInt());
        assertEquals(4, fields.get("keystrokesExtraKeys").getAsJsonArray().get(0).getAsInt());
        assertEquals(KeybindMigrator.VERSION, fields.get("keybindVersion").getAsInt());
        assertEquals(13, fields.get("crosshairSize").getAsInt());
    }

    @Test void previewIncludesGameBindingsAndPacksAndRejectsChangedTargets() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var cfg = AuroraConfig.get();
        cfg.profilesOwnControls = cfg.profilesOwnPacks = true;
        var selections = new java.util.HashMap<String, String>();
        selections.put("key.jump", "key.keyboard.k");
        var packs = new java.util.ArrayList<>(List.of("game"));
        manager.setControlsBridge(new ControlsBridge() {
            public Map<String, String> capture() { return selections; }
            public void apply(Map<String, String> controls) { selections.putAll(controls); }
        });
        manager.setPackBridge(new ProfileManager.PackBridge() {
            public List<String> capture() { return packs; }
            public void select(List<String> selected) { packs.clear(); packs.addAll(selected); }
        });
        try {
            assertTrue(manager.create("Packs"));
            selections.put("key.jump", "key.keyboard.space");
            packs.clear();
            var preview = manager.preview("Packs").get();
            assertTrue(preview.changed().containsAll(List.of("gameControls", "resourcePacks")));
            packs.add("extra");
            assertFalse(manager.switchPreview(preview, Runnable::run).get());
            packs.clear();
            selections.put("key.jump", "key.keyboard.j");
            assertFalse(manager.switchPreview(preview, Runnable::run).get());
            selections.put("key.jump", "key.keyboard.space");
            cfg.profilesOwnPacks = false;
            assertFalse(manager.switchPreview(preview, Runnable::run).get());
            assertFalse(manager.preview("Packs").get().changed().contains("resourcePacks"));
            cfg.profilesOwnPacks = true;
            assertTrue(manager.delete("Packs"));
            assertTrue(manager.create("Packs"));
            assertFalse(manager.switchPreview(preview, Runnable::run).get());
            assertEquals("default", manager.currentProfile());
            var fresh = manager.preview("Packs").get();
            assertTrue(manager.flushPending(5000));
            Files.writeString(tempDir.resolve("profiles/Packs.json"), """
                    {"name":"Packs","fields":{"crosshairSize":17},"packs":["new"]}
                    """);
            assertFalse(manager.switchPreview(fresh, Runnable::run).get());
            assertTrue(manager.switchPreview(manager.preview("Packs").get(), Runnable::run).get());
            assertEquals(17, cfg.crosshairSize);
            assertEquals(List.of("new"), packs);
        } finally {
            manager.setControlsBridge(null);
            manager.setPackBridge(null);
        }
    }

    @Test void legacyPackTweaksCannotSuppressClassicDamageTilt() {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var copy = manager.importCopy("""
                Aurora-1:{"hurtCamEnabled":false,"hurtCamStrength":0,
                          "smoothAnimationsEnabled":true,"damageTiltEnabled":true,"damageTiltStrength":0.7}
                """, PortableProfile.Section.ALL);
        assertTrue(manager.switchTo(copy));
        var cfg = AuroraConfig.get();
        assertFalse(cfg.overlaysEnabled);
        assertFalse(manager.exportActive(PortableProfile.Section.ALL).contains("hurtCam"));
        cfg.overlaysEnabled = true;
        cfg.overlaysEnabled = false;
        assertTrue(cfg.smoothAnimationsEnabled && cfg.damageTiltEnabled);
        assertEquals(0.7, cfg.damageTiltStrength);
    }

    @Test void portableSectionsKeepPrivacyLocalAndGroupFeatureColors() {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var cfg = AuroraConfig.get();
        cfg.streamerModeEnabled = cfg.streamerHideCoords = true;
        for (var section : PortableProfile.Section.values()) {
            String text = manager.exportActive(section);
            assertFalse(text.contains("streamer"));
            assertFalse(text.contains("shareAuroraLogo"));
            assertEquals(text.contains("hitboxEnabled"), text.contains("hitboxGroups"));
            assertEquals(text.contains("hitColorEnabled"), text.contains("\"hitColor\""));
            assertEquals(text.contains("armorHudEnabled"), text.contains("armorHudBgMode"));
        }
        var copy = manager.importCopy("""
                Aurora-1:{"zoomLevel":4,"streamerModeEnabled":false,"streamerHideCoords":false}
                """, PortableProfile.Section.GAMEPLAY);
        assertTrue(manager.switchTo(copy));
        assertTrue(cfg.streamerModeEnabled && cfg.streamerHideCoords);
        assertEquals(4, cfg.zoomLevel);
        var prefs = new FeaturePreferences("armor_hud", List.of("armorHud"));
        var before = prefs.snapshot(cfg);
        cfg.armorHudTextColor = 123;
        assertFalse(java.util.Arrays.equals(before, prefs.snapshot(cfg)));
        assertTrue(prefs.modified(cfg));
    }

    @Test void incompleteCanvasesCannotBorrowFactoryDimensionsOrPartiallyApply() {
        for (String prefix : List.of("crosshairCustom", "crosshairIndicatorCustom")) {
            Profile copy = new Profile("Copy");
            copy.fields.put(prefix + "Width", GSON.toJsonTree(8));
            copy.fields.put(prefix + "Height", GSON.toJsonTree(8));
            String partial = "Aurora-1:{\"zoomLevel\":6,\"" + prefix + "Pixels\":\"" + "0".repeat(225) + "\"}";
            assertThrows(IllegalArgumentException.class, () -> PortableProfile.overlay(partial, copy));
            assertFalse(copy.fields.containsKey("zoomLevel"));
        }
    }

    @Test void activeRenameKeepsRecoveryFilesUntilTheNewPointerIsDurable() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var cfg = AuroraConfig.get();
        cfg.crosshairSize = 4;
        assertTrue(manager.create("Arena"));
        assertTrue(manager.switchTo("Arena"));
        cfg.crosshairSize = 17;
        AuroraConfig.save();
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(manager.flushPending(5000));

        var field = AuroraConfig.class.getDeclaredField("WRITER");
        field.setAccessible(true);
        var writer = (AtomicJsonWriter) field.get(null);
        var release = new java.util.concurrent.CountDownLatch(1);
        var dispatch = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        var seconds = java.util.concurrent.TimeUnit.SECONDS;
        var original = tempDir.resolve("profiles/Arena.json");
        var backup = tempDir.resolve("profiles/Arena.json.last-good");
        var config = tempDir.resolve("aurora.json");
        manager.setRenameCompletionExecutor(dispatch::add);
        try {
            writer.submitLazy(tempDir.resolve("hold.json"), () -> {
                try { release.await(10, seconds); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return "{}";
            });
            var rename = manager.renameAsync("Arena", "Training");
            dispatch.poll(5, seconds).run();
            assertTrue(manager.flushPending(5000));
            assertFalse(rename.isDone());
            assertTrue(Files.exists(original) && Files.exists(backup));
            assertFalse(manager.create("Arena"), "cannot reuse a name still needed for recovery");
            var before = GSON.fromJson(Files.readString(config), AuroraConfig.class);
            assertEquals("Arena", before.activeProfile);
            assertEquals(17, before.crosshairSize);
            var staged = GSON.fromJson(Files.readString(tempDir.resolve("profiles/Training.json")), Profile.class);
            assertEquals(17, staged.fields.get("crosshairSize").getAsInt());

            // Even if a newer edit coalesces the pointer write, retirement waits for it.
            cfg.crosshairSize = 19;
            AuroraConfig.save();
            release.countDown();
            dispatch.poll(5, seconds).run();
            assertTrue(rename.get(5, seconds));
            assertTrue(manager.flushPending(5000));
            assertFalse(Files.exists(original) || Files.exists(backup));
            assertEquals("Training", GSON.fromJson(Files.readString(config), AuroraConfig.class).activeProfile);
            AuroraConfig.load();
            manager.load();
            assertEquals("Training", manager.currentProfile());
            assertEquals(19, AuroraConfig.get().crosshairSize);
        } finally {
            release.countDown();
            manager.setRenameCompletionExecutor(Runnable::run);
        }
    }

    @Test void failedConfigWriteLeavesTheOriginalRenameSourceRecoverable() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        assertTrue(manager.create("Arena"));
        assertTrue(manager.setHotkey("Arena", 65));
        assertTrue(manager.setServers("Arena", List.of("play.local")));
        assertTrue(manager.serverChanged("play.local", Runnable::run).get());
        var cfg = AuroraConfig.get();
        cfg.crosshairSize = 17;
        AuroraConfig.save();
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(manager.flushPending(5000));
        var original = tempDir.resolve("profiles/Arena.json");
        var backup = tempDir.resolve("profiles/Arena.json.last-good");
        String before = Files.readString(original);
        String lastGood = Files.readString(backup);
        // Menu scale is machine-local. Only the main config will fail JSON encoding.
        cfg.menuScale = Float.NaN;
        try {
            assertFalse(manager.renameAsync("Arena", "Training").get(5, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            cfg.menuScale = 0;
        }
        assertTrue(manager.flushPending(5000));
        assertEquals(before, Files.readString(original));
        assertEquals(lastGood, Files.readString(backup));
        assertTrue(ConfigRecoveryNotices.snapshot().stream().anyMatch(message -> message.contains("Arena")));
        assertEquals("Arena", manager.currentProfile());
        assertEquals("Arena", cfg.activeProfile);
        assertEquals(List.of("Arena", "default"), manager.listProfileNames());
        assertEquals(Map.of("Arena", 65), manager.hotkeys());
        assertEquals(Map.of("Arena", List.of("play.local")), manager.serverBindings());
        assertFalse(manager.revisions().get().isEmpty());
        assertFalse(Files.exists(tempDir.resolve("profiles/Training.json")));
        AuroraConfig.save();
        assertTrue(AuroraConfig.flushPending(5000));
        assertEquals("Arena", GSON.fromJson(Files.readString(tempDir.resolve("aurora.json")), AuroraConfig.class).activeProfile);
        AuroraConfig.load();
        manager.load();
        assertEquals("Arena", manager.currentProfile());
        assertEquals(17, AuroraConfig.get().crosshairSize);
    }

    @Test void activatingDuringRenameRechecksConfigProtectionAndKeepsDisconnectRestore() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        assertTrue(manager.create("Arena"));
        assertTrue(manager.setServers("Arena", List.of("play.local")));
        var callbacks = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        var blocked = AuroraConfig.class.getDeclaredField("configWritesBlocked");
        blocked.setAccessible(true);
        manager.setRenameCompletionExecutor(callbacks::add);
        try {
            var rename = manager.renameAsync("Arena", "Training");
            var staged = callbacks.poll(5, java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(staged);
            assertTrue(manager.serverChanged("play.local", Runnable::run).get());
            blocked.setBoolean(null, true);
            staged.run();
            assertFalse(rename.get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(manager.flushPending(5000));
            assertFalse(Files.exists(tempDir.resolve("profiles/Training.json")));
            assertEquals("Arena", manager.currentProfile());
            assertEquals("Arena", AuroraConfig.get().activeProfile);
        } finally {
            blocked.setBoolean(null, false);
            manager.setRenameCompletionExecutor(Runnable::run);
        }
        assertTrue(manager.serverChanged(null, Runnable::run).get());
        assertEquals("default", manager.currentProfile());
    }

    @Test void shutdownDrainsReplacementAndPointerEvenWhenClientCallbacksStop() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        assertTrue(manager.create("Arena"));
        var callbacks = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        manager.setRenameCompletionExecutor(callbacks::add);
        try {
            var rename = manager.renameAsync("Arena", "Training");
            var staged = callbacks.poll(5, java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(staged);
            // The previously inactive source becomes active, with an unsaved edit and new metadata.
            assertTrue(manager.switchTo("Arena"));
            AuroraConfig.get().crosshairSize = 17;
            assertTrue(manager.setIcon("Arena", "star"));
            staged.run();
            assertEquals("Arena", manager.currentProfile(), "replacement is still pending");
            manager.saveCurrentBlocking();
            assertTrue(rename.get(5, java.util.concurrent.TimeUnit.SECONDS));
            var dir = tempDir.resolve("profiles");
            assertFalse(Files.exists(dir.resolve("Arena.json")));
            assertFalse(Files.exists(dir.resolve("Arena.json.last-good")));
            var backup = GSON.fromJson(Files.readString(dir.resolve("Training.json.last-good")), Profile.class);
            assertEquals("star", backup.icon);
            assertEquals(17, backup.fields.get("crosshairSize").getAsInt());
            assertEquals("Training", GSON.fromJson(Files.readString(tempDir.resolve("aurora.json")), AuroraConfig.class).activeProfile);
            // Callbacks delivered after shutdown must have no effect on a reused name.
            assertTrue(manager.create("Arena"));
            while (!callbacks.isEmpty()) callbacks.remove().run();
            assertTrue(manager.listProfileNames().contains("Arena"));
        } finally {
            manager.setRenameCompletionExecutor(Runnable::run);
        }
    }

    @Test void previewRejectsActiveEditsBeforeAndDuringPreparation() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var cfg = AuroraConfig.get();
        cfg.streamerModeEnabled = false;
        assertTrue(manager.create("Arena"));
        var preview = manager.preview("Arena").get();
        assertTrue(preview.changed().isEmpty());
        cfg.streamerModeEnabled = true;
        AuroraConfig.save();
        assertFalse(manager.switchPreview(preview, Runnable::run).get());
        assertTrue(cfg.streamerModeEnabled);
        var reviewed = manager.preview("Arena").get();
        var queue = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        var switching = manager.switchPreview(reviewed, queue::add);
        var commit = queue.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        cfg.streamerHideCoords = !cfg.streamerHideCoords;
        commit.run();
        assertFalse(switching.get());
        assertEquals("default", manager.currentProfile());
        assertTrue(cfg.streamerModeEnabled);
        var beforeTheme = manager.preview("Arena").get();
        var applying = manager.switchPreview(beforeTheme, queue::add);
        var apply = queue.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        cfg.theme.backgroundOpacity = .25;
        apply.run();
        assertFalse(applying.get());
    }

    @Test void failedManualSwitchAfterDisconnectRestoresThePreviousProfile() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        assertTrue(manager.create("Server"));
        assertTrue(manager.setServers("Server", List.of("play.local")));
        assertTrue(manager.flushPending(5000));
        Files.writeString(tempDir.resolve("profiles/Broken.json"), "{broken");
        manager.load();
        assertTrue(manager.serverChanged("play.local", Runnable::run).get());
        var queue = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        var manual = manager.switchAsync("Broken", queue::add);
        var commit = queue.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(manager.serverChanged(null, queue::add).join());
        assertEquals("Server", manager.currentProfile());
        commit.run();
        assertFalse(manual.get());
        queue.poll(5, java.util.concurrent.TimeUnit.SECONDS).run();
        assertEquals("default", manager.currentProfile());
    }

    @Test void cancellingAManualSwitchAfterDisconnectResumesTheDeferredRestore() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        assertTrue(manager.create("Server"));
        assertTrue(manager.create("Manual"));
        assertTrue(manager.setServers("Server", List.of("play.local")));
        assertTrue(manager.serverChanged("play.local", Runnable::run).get());
        var queue = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        var manual = manager.switchAsync("Manual", queue::add);
        var superseded = queue.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(manager.serverChanged(null, queue::add).join());
        assertFalse(manager.switchAsync("Server", queue::add).join());
        superseded.run();
        assertFalse(manual.join());
        var restore = queue.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        assertNotNull(restore);
        restore.run();
        assertEquals("default", manager.currentProfile());
        assertTrue(queue.isEmpty());
    }

    @Test void combinedCopyOnlyUsesReviewedDifferencesAndRejectsStaleSettings() throws Exception {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        profiles.load();
        var live = AuroraConfig.get();
        live.zoomLevel = 7;
        live.crosshairSize = 12;
        assertTrue(profiles.create("Target"));
        live.zoomLevel = 3;
        live.crosshairSize = 9;
        var preview = profiles.preview("Target").get();
        assertTrue(profiles.difference(preview, "zoomLevel").contains("7"));
        var picked = java.util.Set.of("zoomLevel");
        String combined = profiles.combine(preview, picked);
        assertEquals(3, live.zoomLevel);
        live.crosshairSize = 11;
        assertThrows(IllegalStateException.class, () -> profiles.combine(preview, picked));
        assertTrue(profiles.switchTo(combined));
        assertEquals(7, live.zoomLevel);
        assertEquals(9, live.crosshairSize);
    }

    @Test void editCheckpointsAreDetachedAndBackupRestoreIsInactive() throws Exception {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        profiles.load();
        var live = AuroraConfig.get();
        live.zoomLevel = 8;
        profiles.checkpointEdits();
        var justSaved = profiles.revisions().get().getFirst();
        assertTrue(profiles.earlierRevisions().get().stream().noneMatch(v -> v.sameEntry(justSaved)));
        live.zoomLevel = 10;
        var copy = profiles.restoreCopy(profiles.revisions().get().getFirst());
        assertEquals(10, live.zoomLevel);
        assertTrue(profiles.switchTo(copy));
        assertEquals(8, live.zoomLevel);
        var backup = profiles.backup("default").get();
        assertNotNull(backup);
        assertNotNull(profiles.restoreCopy(backup));
        assertEquals(copy, profiles.currentProfile());
        var recording = profiles.createGuided(true);
        assertTrue(profiles.switchTo(recording));
        assertTrue(live.memoryEnabled);
        assertFalse(live.memoryAutoRecord || live.memoryContinueAcrossServers);
        assertFalse(live.hitboxEnabled || live.worldMapEnabled);
        assertTrue(profiles.switchTo(profiles.createGuided(false)));
        assertFalse(live.hitboxEnabled || live.worldMapEnabled || live.memoryEnabled);
    }

    @Test void indexReconcilesExternalFilesAndRejectsStaleReads() throws Exception {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        profiles.load();
        assertTrue(profiles.flushPending(5000));
        Path dir = tempDir.resolve("profiles");
        Files.copy(dir.resolve("default.json"), dir.resolve("External.json"));
        assertFalse(profiles.listProfileNames().contains("External"));
        assertTrue(profiles.refreshIndex(Runnable::run).get());
        assertTrue(profiles.listProfileNames().contains("External"));
        var queue = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        var stale = profiles.refreshIndex(queue::add);
        var apply = queue.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        assertNotNull(apply);
        assertTrue(profiles.create("New"));
        apply.run();
        assertFalse(stale.get());
        assertTrue(profiles.listProfileNames().contains("New"));
    }

    @Test void copiesSkipUnindexedExternalNamesAndOrphanBackups() throws Exception {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        profiles.load();
        assertTrue(profiles.flushPending(5000));
        Path dir = tempDir.resolve("profiles");
        Files.writeString(dir.resolve("imported.json.last-good"), "reserved");
        Files.writeString(dir.resolve("default Copy.json"), "reserved");
        assertEquals("Imported Copy", profiles.importCopy("Aurora-1:{\"zoomLevel\":9}"));
        assertEquals("default Copy 2", profiles.duplicate("default"));
        AuroraConfig.get().memoryStorageGiB = 25;
        AuroraConfig.resetByPrefix("memory");
        assertEquals(25, AuroraConfig.get().memoryStorageGiB);
    }

    @Test void connectionUsesSavedMemoryPreferenceAndWaitsForManualChoice() throws Exception {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        profiles.load();
        var live = AuroraConfig.get();
        live.memoryEnabled = true;
        assertTrue(profiles.create("Server"));
        assertTrue(profiles.setServers("Server", List.of("play.local")));
        live.memoryEnabled = false;
        assertTrue(profiles.memoryForServer("play.local"));
        assertTrue(profiles.joinServer("play.local", Runnable::run).get());
        assertTrue(live.memoryEnabled);
        live.memoryEnabled = false;
        assertTrue(profiles.serverChanged(null, Runnable::run).get());
        assertFalse(profiles.memoryForServer("play.local"));
        var queue = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        var manual = profiles.switchAsync("Server", queue::add);
        var join = profiles.joinServer("unbound.local", queue::add);
        assertFalse(join.isDone());
        queue.poll(5, java.util.concurrent.TimeUnit.SECONDS).run();
        assertTrue(manual.get());
        assertTrue(join.get());
        assertEquals("Server", profiles.currentProfile());
    }

    @Test void emptyProfilesCannotReplaceLastGood() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        AuroraConfig.get().zoomLevel = 9;
        manager.saveCurrentBlocking();
        manager.load();
        manager.saveCurrentBlocking();
        Path primary = tempDir.resolve("profiles/default.json");
        Path backup = primary.resolveSibling("default.json.last-good");
        String clean = Files.readString(backup);
        for (String broken : List.of("{}", "{\"fields\":{}}", "{\"fields\":{\"unknown\":1}}")) {
            Files.writeString(primary, broken);
            manager.load();
            manager.saveCurrentBlocking();
            assertEquals(clean, Files.readString(backup));
            assertEquals(9, AuroraConfig.get().zoomLevel);
        }
    }

    @Test void reviewIsInactiveAndRejectsOutOfBoundsControls() {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var scope = PortableProfile.Section.ALL;
        manager.reviewImport(manager.exportActive(scope), scope);
        for (String value : List.of("40", "1", "\"5\"")) {
            assertThrows(IllegalArgumentException.class, () ->
                    manager.reviewImport("Aurora-1:{\"zoomLevel\":" + value + "}", scope));
        }
        AuroraConfig.get().chatEnabled = false;
        AuroraConfig.get().chatPerServerHistory = false;
        var review = manager.reviewImport("""
                Aurora-1:{"chatEnabled":true,"chatPerServerHistory":true,"zoomLevel":9}
                """, scope);
        assertEquals(1, review.changes().size());
        assertTrue(review.changes().getFirst().contains("zoomLevel"));
        assertFalse(manager.listProfileNames().contains("Imported"));
        assertTrue(manager.switchTo(manager.confirmImport(review)));
        assertFalse(AuroraConfig.get().chatEnabled || AuroraConfig.get().chatPerServerHistory);
        assertEquals(9, AuroraConfig.get().zoomLevel);
    }

    @Test void interruptedOptionTrialOnlyRevertsItsOwnValue() {
        var file = tempDir.resolve("trial.json");
        var journal = new com.aurora.client.diagnostics.TrialJournal(file);
        var entry = new com.aurora.client.diagnostics.TrialJournal.Entry(
                com.aurora.client.diagnostics.HardwareAdvice.Adjustment.VIEW, 14, 12);
        assertTrue(journal.arm(entry).join());
        assertTrue(journal.read().matches(12));
        assertFalse(journal.read().matches(16));
        journal.clear();
        assertTrue(journal.flush());
        assertNull(journal.read());
    }

    @Test void selectiveSharesPartitionAllPortableFieldsAndPreserveRecordingPreferences() {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        var cfg = AuroraConfig.get();
        cfg.memoryContinueAcrossServers = false;
        cfg.memoryRecordingIndicator = true;
        cfg.memoryExportAudio = false;
        cfg.memoryExportHud = false;
        var selected = new java.util.HashSet<String>();
        var all = new java.util.HashSet<String>();
        for (var section : PortableProfile.Section.values()) {
            var text = manager.exportActive(section);
            var keys = com.google.gson.JsonParser.parseString(text.substring(text.indexOf(':') + 1))
                    .getAsJsonObject().keySet();
            assertFalse(keys.contains("memoryRecordingIndicator"));
            assertFalse(keys.contains("memoryContinueAcrossServers"));
            assertFalse(keys.contains("memoryExportAudio"));
            assertFalse(keys.contains("memoryExportHud"));
            assertFalse(keys.contains("mediaControlsEnabled") || keys.contains("mediaNowPlayingHudEnabled")
                    || keys.contains("mediaLocalMusic"));
            if (section == PortableProfile.Section.ALL) all.addAll(keys);
            else for (String name : keys) assertTrue(selected.add(name), name);
            if (section == PortableProfile.Section.APPEARANCE)
                assertTrue(keys.containsAll(List.of("reducedMotion", "transitionSpeed")));
            if (section == PortableProfile.Section.GAMEPLAY)
                assertTrue(keys.containsAll(List.of("inventoryHudEnabled", "vanillaHudEnabled", "resourcepackRestore")));
        }
        assertEquals(all, selected);
        for (var section : List.of(PortableProfile.Section.ALL, PortableProfile.Section.GAMEPLAY)) {
            String profile = manager.importCopy("""
                    Aurora-1:{"zoomLevel":5,"memoryRecordingIndicator":false,
                    "memoryContinueAcrossServers":true,"memoryExportAudio":true,"memoryExportHud":true}
                    """, section);
            assertTrue(manager.switchTo(profile));
            assertEquals(5, cfg.zoomLevel);
            assertTrue(cfg.memoryRecordingIndicator);
            assertFalse(cfg.memoryContinueAcrossServers || cfg.memoryExportAudio || cfg.memoryExportHud);
        }
    }

    @BeforeEach
    void setUp() {
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(ProfileManager.getInstance().flushPending(5000));
        ConfigDirectory.set(tempDir);
        ConfigRecoveryNotices.clear();
    }

    @AfterEach
    void tearDown() throws Exception {
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(ProfileManager.getInstance().flushPending(5000));
        // Restore singleton state (active profile = "default", fresh defaults)
        // so later test classes sharing the JVM never inherit "PvP" or dirty config.
        Path resetDir = tempDir.resolve("_reset");
        Files.createDirectories(resetDir);
        ConfigDirectory.set(resetDir);
        AuroraConfig.load();
        ProfileManager.getInstance().load();
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(ProfileManager.getInstance().flushPending(5000));
        ConfigRecoveryNotices.clear();
    }

    @Test void aFlushedEditSurvivesAnInterruptedShutdownAndAnotherSwitch() {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        profiles.load();
        assertTrue(profiles.create("Travel"));
        assertTrue(profiles.switchTo("Travel"));
        assertTrue(profiles.setIcon("Travel", "star"));
        assertTrue(profiles.flushPending(5000));
        var live = AuroraConfig.get();
        live.waypointsByWorld.put("world", List.of(new AuroraConfig.Waypoint()));
        live.zoomLevel = 7.25;
        AuroraConfig.save();
        assertTrue(AuroraConfig.flushPending(5000));

        // No shutdown hook or explicit profile save.
        AuroraConfig.load();
        assertTrue(AuroraConfig.get().waypointsByWorld.containsKey("world"));
        profiles.load();
        assertEquals("Travel", profiles.currentProfile());
        assertEquals("star", profiles.icon("Travel"));
        assertEquals(7.25, AuroraConfig.get().zoomLevel);
        assertEquals(1, AuroraConfig.get().waypointsByWorld.get("world").size());
        assertTrue(profiles.switchTo("default"));
        assertTrue(AuroraConfig.get().waypointsByWorld.isEmpty());
        assertTrue(profiles.switchTo("Travel"));
        assertTrue(AuroraConfig.get().waypointsByWorld.containsKey("world"));
    }

    @Test void aNewerProfileWinsIfShutdownStopsBeforeTheLastConfigWrite() {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        profiles.load();
        AuroraConfig.get().zoomLevel = 5.25;
        AuroraConfig.save();
        assertTrue(AuroraConfig.flushPending(5000));
        AuroraConfig.get().zoomLevel = 8.25;
        profiles.saveCurrentBlocking();
        AuroraConfig.load();
        profiles.load();
        assertEquals(8.25, AuroraConfig.get().zoomLevel);
    }

    @Test void customCanvasesSurviveSharingAtTheirOwnDimensions() {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        profiles.load();
        var cfg = AuroraConfig.get();
        for (int width : new int[]{17, 32, 128}) {
            cfg.crosshairCustomWidth = cfg.crosshairCustomHeight = width;
            cfg.crosshairCustomPixels = new boolean[width * width];
            cfg.crosshairCustomPixels[width] = true;
            cfg.crosshairIndicatorCustomWidth = 3;
            cfg.crosshairIndicatorCustomHeight = 7;
            cfg.crosshairIndicatorCustomPixels = new boolean[21];
            cfg.crosshairIndicatorCustomPixels[20] = true;
            String copy = profiles.importCopy(profiles.exportActive());
            AuroraConfig.resetByPrefix("crosshair");
            assertTrue(profiles.switchTo(copy));
            assertEquals(width, cfg.crosshairCustomWidth);
            assertTrue(cfg.crosshairCustomPixels[width]);
            assertEquals(7, cfg.crosshairIndicatorCustomHeight);
            assertTrue(cfg.crosshairIndicatorCustomPixels[20]);
        }
        assertThrows(IllegalArgumentException.class, () -> profiles.importCopy(
                "Aurora-1:{\"crosshairCustomWidth\":129}"));
        assertThrows(IllegalArgumentException.class, () -> profiles.importCopy(
                "Aurora-1:{\"crosshairIndicatorCustomPixels\":[true]}"));
    }

    @Test void twoMaximumCanvasesFitTheClipboardLimit() {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        profiles.load();
        var live = AuroraConfig.get();
        live.crosshairCustomWidth = live.crosshairCustomHeight = 128;
        live.crosshairIndicatorCustomWidth = live.crosshairIndicatorCustomHeight = 128;
        live.crosshairCustomPixels = new boolean[128 * 128];
        live.crosshairIndicatorCustomPixels = new boolean[128 * 128];
        live.crosshairIndicatorCustomPixels[16383] = true;
        var text = profiles.exportActive();
        assertTrue(text.length() <= 131072);
        String name = profiles.importCopy(text);
        AuroraConfig.resetByPrefix("crosshair");
        assertTrue(profiles.switchTo(name));
        assertEquals(16384, live.crosshairCustomPixels.length);
        assertTrue(live.crosshairIndicatorCustomPixels[16383]);
    }

    @Test void oldProfilesWithoutCanvasFieldsGetIndependentPixels() throws Exception {
        AuroraConfig.load();
        var profiles = ProfileManager.getInstance();
        Path dir = Files.createDirectories(tempDir.resolve("profiles"));
        for (String name : List.of("one", "two")) {
            Profile legacy = new Profile(name);
            legacy.fields.put("zoomLevel", GSON.toJsonTree(5));
            Files.writeString(dir.resolve(name + ".json"), GSON.toJson(legacy));
        }
        profiles.load();
        assertTrue(profiles.switchTo("one"));
        var live = AuroraConfig.get();
        live.crosshairCustomPixels[0] ^= true;
        assertTrue(profiles.switchTo("two"));
        assertArrayEquals(new AuroraConfig().crosshairCustomPixels, live.crosshairCustomPixels);
    }

    @Test void resetNeverSharesEditablePixelsWithFactoryDefaults() {
        AuroraConfig.load();
        var cfg = AuroraConfig.get();
        var expected = new AuroraConfig();
        AuroraConfig.resetByPrefix("crosshair");
        cfg.crosshairCustomPixels[0] ^= true;
        cfg.crosshairIndicatorCustomPixels[0] ^= true;
        AuroraConfig.resetByPrefix("crosshair");
        assertArrayEquals(expected.crosshairCustomPixels, cfg.crosshairCustomPixels);
        assertArrayEquals(expected.crosshairIndicatorCustomPixels, cfg.crosshairIndicatorCustomPixels);
    }

    @Test
    void cleanLoadWritesMigratedLastGoodAndRoutineSaveDoesNotOverwriteIt() throws Exception {
        Path config = tempDir.resolve("aurora.json");
        Path lastGood = tempDir.resolve("aurora.json.last-good");
        // Legacy GLFW freeLookKey = 86 (V) migrates to SDL 25.
        Files.writeString(config, "{\"zoomLevel\":7.25,\"freeLookKey\":86}");

        AuroraConfig.load();
        assertTrue(AuroraConfig.flushPending(5000));

        assertTrue(Files.exists(lastGood), "clean load must write aurora.json.last-good");
        AuroraConfig snap = GSON.fromJson(Files.readString(lastGood), AuroraConfig.class);
        assertEquals(7.25, snap.zoomLevel, 1e-6);
        assertEquals(25, snap.freeLookKey, "last-good stores migrated config");
        assertTrue(ConfigRecoveryNotices.isEmpty(), "clean load queues no recovery notice");

        // Routine saves must NOT overwrite aurora.json.last-good (once per launch).
        AuroraConfig.get().zoomLevel = 9.5;
        assertTrue(AuroraConfig.saveBlocking());
        AuroraConfig snapAfterSave = GSON.fromJson(Files.readString(lastGood), AuroraConfig.class);
        assertEquals(7.25, snapAfterSave.zoomLevel, 1e-6, "save() must leave aurora.json.last-good untouched");
    }

    @Test
    void unchangedProfileBackupIsNotRewrittenAtLaunch() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        assertTrue(manager.create("Same"));
        assertTrue(manager.flushPending(5000));
        Path backup = tempDir.resolve("profiles/Same.json.last-good");
        Files.setLastModifiedTime(backup, FileTime.fromMillis(100000));
        manager.load();
        assertTrue(manager.flushPending(5000));
        assertEquals(100000, Files.getLastModifiedTime(backup).toMillis());
    }

    @Test
    void unknownEnumKeepsOtherProfileSettings() throws Exception {
        AuroraConfig.load();
        var manager = ProfileManager.getInstance();
        manager.load();
        Files.writeString(tempDir.resolve("profiles/Future.json"),
                "{\"fields\":{\"zoomLevel\":9,\"memoryExportResolution\":\"FUTURE_8K\"}}");
        assertTrue(manager.refreshIndex(Runnable::run).join());
        assertTrue(manager.switchTo("Future"));
        assertEquals(9f, AuroraConfig.get().zoomLevel);
        assertEquals(new AuroraConfig().memoryExportResolution, AuroraConfig.get().memoryExportResolution);
    }

    @Test
    void emptyConfigAndUndecodableProfileDoNotDisplaceBackups() throws Exception {
        Path config = tempDir.resolve("aurora.json");
        Files.writeString(config, "{\"memoryStorageGiB\":25,\"activeProfile\":\"Spare\"}");
        AuroraConfig.load();
        for (String invalid : List.of("{}", "{\"bogus\":1}", "{\"keybindFormat\":2}", "{\"keybindVersion\":1}")) {
            Files.writeString(config, invalid);
            AuroraConfig.load();
            assertEquals(25, AuroraConfig.get().memoryStorageGiB);
            assertEquals("Spare", AuroraConfig.get().activeProfile);
        }
        Path profiles = Files.createDirectories(tempDir.resolve("profiles"));
        Files.writeString(profiles.resolve("Spare.json.last-good"), "{\"fields\":{\"zoomLevel\":9}}");
        Files.writeString(profiles.resolve("Spare.json"), "{\"fields\":{\"zoomLevel\":\"oops\",\"reducedMotion\":true}}");
        var manager = ProfileManager.getInstance();
        manager.load();
        assertEquals(9f, AuroraConfig.get().zoomLevel);
        manager.flushPending(5000);
        assertFalse(Files.readString(profiles.resolve("Spare.json.last-good")).contains("oops"));
    }

    @Test
    void corruptConfigRestoresFromLastGoodKeepsCorruptBackupAndQueuesNotice() throws Exception {
        Path config = tempDir.resolve("aurora.json");
        Path lastGood = tempDir.resolve("aurora.json.last-good");
        Files.writeString(config, "{\"zoomLevel\":8.75,\"infoEnabled\":true}");

        AuroraConfig.load();
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(Files.exists(lastGood));

        Instant savedAt = ZonedDateTime.of(2026, 12, 5, 14, 32, 0, 0, ZoneId.systemDefault()).toInstant();
        Files.setLastModifiedTime(lastGood, FileTime.from(savedAt));

        String broken = "{corrupt aurora json";
        Files.writeString(config, broken);
        ConfigRecoveryNotices.clear();

        AuroraConfig.load();

        assertEquals(8.75, AuroraConfig.get().zoomLevel, 1e-6, "restored zoomLevel from last-good");
        assertTrue(AuroraConfig.get().infoEnabled, "restored infoEnabled from last-good");
        assertTrue(AuroraConfig.loadedFromDisk(), "restored config counts as existing data");
        assertEquals(broken, Files.readString(config), "corrupt input is not overwritten during load()");
        try (var files = Files.list(tempDir)) {
            assertTrue(files.filter(p -> p.getFileName().toString().startsWith("aurora.json.corrupt-"))
                    .anyMatch(p -> {
                        try { return Files.readString(p).equals(broken); }
                        catch (Exception e) { return false; }
                    }), "corrupt backup must still be written");
        }
        String notice = ConfigRecoveryNotices.poll();
        assertEquals("Aurora settings restored from Dec 5, 14:32", notice);
        assertTrue(ConfigRecoveryNotices.isEmpty());
    }

    @Test
    void corruptConfigWithoutLastGoodFallsBackToDefaultsAndQueuesNotice() throws Exception {
        Path config = tempDir.resolve("aurora.json");
        String broken = "{not json";
        Files.writeString(config, broken);

        AuroraConfig.load();

        AuroraConfig defaults = new AuroraConfig();
        assertEquals(defaults.zoomLevel, AuroraConfig.get().zoomLevel, 1e-6);
        assertEquals("Aurora settings couldn't be read, reset to defaults", ConfigRecoveryNotices.poll());
        assertTrue(ConfigRecoveryNotices.isEmpty());
    }

    @Test
    void corruptConfigWithCorruptLastGoodFallsBackToDefaultsAndQueuesNotice() throws Exception {
        Files.writeString(tempDir.resolve("aurora.json"), "{broken primary");
        Files.writeString(tempDir.resolve("aurora.json.last-good"), "{broken last good");

        AuroraConfig.load();

        AuroraConfig defaults = new AuroraConfig();
        assertEquals(defaults.zoomLevel, AuroraConfig.get().zoomLevel, 1e-6);
        assertEquals("Aurora settings couldn't be read, reset to defaults", ConfigRecoveryNotices.poll());
    }

    @Test
    void profileLoadSnapshotsLastGoodWithoutPollutingNamesAndSwitchRestoresCorruptProfile() throws Exception {
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();

        AuroraConfig.get().zoomLevel = 6.5;
        assertTrue(pm.create("PvP"));
        assertTrue(pm.flushPending(5000));
        assertTrue(pm.switchTo("default") || "default".equals(pm.currentProfile()));

        // Reload simulates next launch: snapshots .last-good for every valid profile.
        pm.load();
        assertTrue(pm.flushPending(5000));

        List<String> names = pm.listProfileNames();
        assertEquals(List.of("PvP", "default"), names, ".last-good files must never appear in profile list");

        Path pvpFile = tempDir.resolve("profiles/PvP.json");
        Path pvpLastGood = tempDir.resolve("profiles/PvP.json.last-good");
        assertTrue(Files.exists(pvpLastGood));

        Instant savedAt = ZonedDateTime.of(2026, 12, 5, 14, 32, 0, 0, ZoneId.systemDefault()).toInstant();
        Files.setLastModifiedTime(pvpLastGood, FileTime.from(savedAt));

        // Corrupt PvP.json externally and set a different zoomLevel on default.
        AuroraConfig.get().zoomLevel = 3.0;
        String broken = "{corrupt pvp profile";
        Files.writeString(pvpFile, broken);
        ConfigRecoveryNotices.clear();

        assertTrue(pm.switchTo("PvP"), "switching to corrupt profile with last-good must succeed via restore");
        assertTrue(pm.flushPending(5000));

        assertEquals("PvP", pm.currentProfile());
        assertEquals(6.5, AuroraConfig.get().zoomLevel, 1e-6, "restored PvP settings from last-good");
        assertEquals("Profile 'PvP' restored from Dec 5, 14:32", ConfigRecoveryNotices.poll());

        // Primary PvP.json was repaired and corrupt copy preserved.
        Profile repaired = GSON.fromJson(Files.readString(pvpFile), Profile.class);
        assertNotNull(repaired);
        assertEquals("PvP", repaired.name);
        try (var files = Files.list(tempDir.resolve("profiles"))) {
            assertTrue(files.filter(p -> p.getFileName().toString().startsWith("PvP.json.corrupt-"))
                    .anyMatch(p -> {
                        try { return Files.readString(p).equals(broken); }
                        catch (Exception e) { return false; }
                    }), "corrupt profile backup must be created");
        }
    }

    @Test
    void switchingToCorruptProfileWithoutLastGoodIsRefusedAndKeepsCurrentSettings() throws Exception {
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();
        assertTrue(pm.flushPending(5000));

        AuroraConfig.get().zoomLevel = 9.25;
        AuroraConfig.get().infoEnabled = true;
        pm.saveCurrentBlocking();

        // Drop a corrupt profile file with no .last-good snapshot.
        Path brokenProfile = tempDir.resolve("profiles/PvP.json");
        Files.writeString(brokenProfile, "{corrupt no backup");
        pm.load(); // keeps default active, lists PvP for recovery/refusal
        assertTrue(pm.flushPending(5000));
        assertTrue(pm.listProfileNames().contains("PvP"));

        AuroraConfig.get().zoomLevel = 9.25;
        AuroraConfig.get().infoEnabled = true;
        ConfigRecoveryNotices.clear();

        assertFalse(pm.switchAsync("PvP", Runnable::run).get());
        assertFalse(ConfigRecoveryNotices.isEmpty());
        ConfigRecoveryNotices.clear();
        assertFalse(pm.switchTo("PvP"), "must refuse to apply corrupt profile with no last-good");
        assertEquals("default", pm.currentProfile(), "current profile must stay unchanged");
        assertEquals(9.25, AuroraConfig.get().zoomLevel, 1e-6, "current settings must not be reset");
        assertTrue(AuroraConfig.get().infoEnabled, "current toggles must stay untouched");
        assertEquals("Profile 'PvP' couldn't be read, kept current settings", ConfigRecoveryNotices.poll());
    }

    @Test
    void startupRefusesCorruptActiveProfileWithoutLastGoodAndPreservesLoadedConfig() throws Exception {
        Path config = tempDir.resolve("aurora.json");
        Files.writeString(config, "{\"activeProfile\":\"PvP\",\"zoomLevel\":7.75,\"infoEnabled\":true}");
        Files.createDirectories(tempDir.resolve("profiles"));
        Files.writeString(tempDir.resolve("profiles/PvP.json"), "{corrupt startup profile");

        AuroraConfig.load();
        ConfigRecoveryNotices.clear();

        ProfileManager pm = ProfileManager.getInstance();
        pm.load();

        assertEquals("PvP", pm.currentProfile());
        assertEquals(7.75, AuroraConfig.get().zoomLevel, 1e-6, "live settings from aurora.json must be preserved");
        assertTrue(AuroraConfig.get().infoEnabled, "profile-scoped flags must not be reset to defaults");
        assertEquals("Profile 'PvP' couldn't be read, kept current settings", ConfigRecoveryNotices.poll());
    }

    @Test
    void copiedProfileUsesItsOwnFileForListingMetadataAndRecovery() throws Exception {
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();
        assertTrue(pm.create("Duel"));
        assertTrue(pm.flushPending(5000));
        Path original = tempDir.resolve("profiles/Duel.json");
        String unchanged = Files.readString(original);
        Path copy = tempDir.resolve("profiles/Practice.json");
        Files.writeString(copy, """
                {"name":"Duel","icon":"swords","fields":{"zoomLevel":7.5}}
                """);
        pm.load();
        assertTrue(pm.flushPending(5000));

        assertEquals(List.of("Duel", "Practice", "default"), pm.listProfileNames());
        assertEquals("swords", pm.icon("Practice"));
        assertFalse(pm.create("Practice"), "a copy reserves its actual filename");
        assertTrue(pm.setIcon("Practice", "star"));
        assertTrue(pm.flushPending(5000));
        assertEquals("star", GSON.fromJson(Files.readString(copy), Profile.class).icon);
        assertEquals(unchanged, Files.readString(original));

        Files.writeString(copy, "{broken");
        assertTrue(pm.switchTo("Practice"));
        assertTrue(pm.flushPending(5000));
        assertEquals(7.5, AuroraConfig.get().zoomLevel, 1e-6);
        assertEquals("Practice", GSON.fromJson(Files.readString(copy), Profile.class).name);
        assertEquals(unchanged, Files.readString(original));
    }

    @Test
    void displayNameCanDifferFromFilenameWhenItSanitizesToThatFile() throws Exception {
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();
        assertTrue(pm.create("Day/Night"));
        assertTrue(pm.flushPending(5000));
        pm.load();
        assertEquals(List.of("Day/Night", "default"), pm.listProfileNames());
        assertTrue(pm.setIcon("Day/Night", "sunny"));
        assertTrue(pm.flushPending(5000));
        var file = tempDir.resolve("profiles/Day_Night.json");
        assertEquals("Day/Night", GSON.fromJson(Files.readString(file), Profile.class).name);
    }

    @Test
    void namesAndServerSearchInputsChangeIndependentlyAndCopiesKeepTheirOwnNames() throws Exception {
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();
        String name = "a".repeat(64);
        assertTrue(pm.create(name));
        var names = pm.listProfileNames();
        var bindings = pm.serverBindings();
        assertThrows(UnsupportedOperationException.class, () -> names.remove(name));
        assertTrue(pm.setServers(name, List.of("play.example")));
        assertSame(names, pm.listProfileNames());
        assertNotSame(bindings, pm.serverBindings());
        assertEquals(List.of("play.example"), pm.servers(name));

        String copy = pm.duplicate(name);
        assertEquals("a".repeat(59) + " Copy", copy);
        assertEquals("a".repeat(57) + " Copy 2", pm.duplicate(name));
        assertTrue(pm.servers(copy).isEmpty());
        assertNotSame(names, pm.listProfileNames());
        assertTrue(pm.flushPending(5000));
        pm.load();
        assertTrue(pm.listProfileNames().containsAll(List.of(name, copy)));
    }

    @Test
    void duplicatingTheActiveProfileIncludesTheLatestLiveSettings() throws Exception {
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();
        assertTrue(pm.setIcon("default", "sunny"));
        assertTrue(pm.create("Inactive"));
        AuroraConfig.get().zoomLevel = 7.25;
        assertTrue(pm.duplicate("default", "Live copy"));
        assertTrue(pm.duplicate("Inactive", "Saved copy"));
        assertEquals("sunny", pm.icon("Live copy"));
        assertTrue(pm.flushPending(5000));
        Profile live = GSON.fromJson(Files.readString(tempDir.resolve("profiles/Live copy.json")), Profile.class);
        Profile saved = GSON.fromJson(Files.readString(tempDir.resolve("profiles/Saved copy.json")), Profile.class);
        assertEquals(7.25, live.fields.get("zoomLevel").getAsDouble());
        assertNotEquals(7.25, saved.fields.get("zoomLevel").getAsDouble());
    }

    @Test
    void surroundingSpacesCannotRenameAProfileOntoItsOwnFile() throws Exception {
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();
        assertTrue(pm.create("Duel"));
        assertTrue(pm.flushPending(5000));
        assertFalse(pm.renameAsync("Duel", " Duel ").get());
        assertTrue(pm.flushPending(5000));
        assertTrue(Files.isRegularFile(tempDir.resolve("profiles/Duel.json")));
    }

    @Test
    void deleteAndRenameMaintainProfileLastGoodSnapshots() throws Exception {
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();

        assertTrue(pm.create("Alpha"));
        assertTrue(pm.flushPending(5000));
        assertTrue(Files.exists(tempDir.resolve("profiles/Alpha.json.last-good")));

        assertTrue(pm.renameAsync("Alpha", "Beta").get());
        assertTrue(pm.flushPending(5000));
        assertFalse(Files.exists(tempDir.resolve("profiles/Alpha.json")));
        assertFalse(Files.exists(tempDir.resolve("profiles/Alpha.json.last-good")));
        assertTrue(Files.exists(tempDir.resolve("profiles/Beta.json")));
        assertTrue(Files.exists(tempDir.resolve("profiles/Beta.json.last-good")));

        assertTrue(pm.delete("Beta"));
        assertTrue(pm.flushPending(5000));
        assertFalse(Files.exists(tempDir.resolve("profiles/Beta.json")));
        assertFalse(Files.exists(tempDir.resolve("profiles/Beta.json.last-good")));
    }

    @Test
    void recoveryNoticesFormatTimestampsAndDrainInFifoOrder() {
        Instant instant = ZonedDateTime.of(2026, 12, 5, 14, 32, 0, 0, ZoneId.of("UTC")).toInstant();
        assertEquals("Dec 5, 14:32", ConfigRecoveryNotices.formatTimestamp(instant, ZoneId.of("UTC")));

        ConfigRecoveryNotices.record("First");
        ConfigRecoveryNotices.record("");
        ConfigRecoveryNotices.record(null);
        ConfigRecoveryNotices.record("Second");

        assertEquals(List.of("First", "Second"), ConfigRecoveryNotices.snapshot());
        assertEquals("First", ConfigRecoveryNotices.poll());
        assertEquals("Second", ConfigRecoveryNotices.poll());
        assertNull(ConfigRecoveryNotices.poll());
        assertTrue(ConfigRecoveryNotices.isEmpty());
    }
}
