package com.aurora.client.config.profile;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.MotionBlurType;
import com.aurora.client.config.ConfigDirectory;
import com.google.gson.Gson;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class ConfigAndProfilePersistenceTest {
    @TempDir static Path temporary;
    private static final Gson GSON = new Gson();

    @BeforeAll static void isolateAllPersistenceFromDeveloperSettings() {
        // AuroraConfig and ProfileManager resolve their paths from this on every use.
        ConfigDirectory.set(temporary);
    }

    @Test void hitboxFillsSurviveProfileSwitchAndReset() {
        var cfg = AuroraConfig.get();
        var manager = ProfileManager.getInstance();
        var original = manager.captureCurrent();
        try {
            var style = cfg.hitboxGroups.players.targeted;
            style.fill = true;
            style.fillColor = 0x30223344;
            style.changeInReach = true;
            style.reachColor = 0x80556677;
            var saved = manager.captureCurrent();
            AuroraConfig.resetByPrefix("hitbox");
            assertFalse(cfg.hitboxGroups.hasFill());
            manager.applyProfile(saved);
            assertEquals(0x30223344, cfg.hitboxGroups.players.targeted.fillArgb(false));
            assertEquals(0x80556677, cfg.hitboxGroups.players.targeted.fillArgb(true));
            manager.applyProfile(new Profile());
            assertFalse(cfg.hitboxGroups.hasFill());
        } finally {
            manager.applyProfile(original);
        }
    }

    @Test void motionBlurTypesSurviveConfigProfileAndAppearanceSharing() throws Exception {
        assertTrue(AuroraConfig.flushPending(5000));
        Path path = temporary.resolve("aurora.json");
        Files.writeString(path, """
                {"motionBlurDirectional":true,"motionBlurStrength":0.6}
                """);
        AuroraConfig.load();
        var cfg = AuroraConfig.get();
        assertEquals(MotionBlurType.DIRECTIONAL, cfg.motionBlurType);
        assertTrue(cfg.visualEffectsEnabled);
        assertFalse(cfg.motionBlurKeepHandsSharp);
        assertEquals(0.6, cfg.motionBlurStrength);

        var manager = ProfileManager.getInstance();
        manager.applyProfile(GSON.fromJson("""
                {"name":"old","fields":{"motionBlurDirectional":false,"motionBlurStrength":0.4}}
                """, Profile.class));
        assertEquals(MotionBlurType.CLASSIC, cfg.motionBlurType);
        assertEquals(0.4, cfg.motionBlurStrength);
        var copy = manager.captureCurrent();
        PortableProfile.overlay("Aurora-1:{\"motionBlurDirectional\":true}", copy, PortableProfile.Section.APPEARANCE);
        manager.applyProfile(copy);
        assertEquals(MotionBlurType.DIRECTIONAL, cfg.motionBlurType);
        assertEquals(0.4, cfg.motionBlurStrength);
        PortableProfile.overlay("Aurora-1:{\"motionBlurDirectional\":false,\"motionBlurType\":\"HYBRID\"}", copy);
        manager.applyProfile(copy);
        assertEquals(MotionBlurType.HYBRID, cfg.motionBlurType);

        for (var type : MotionBlurType.values()) {
            cfg.motionBlurType = type;
            cfg.motionBlurKeepHandsSharp = true;
            String text = PortableProfile.encode(manager.captureCurrent(), PortableProfile.Section.APPEARANCE);
            assertFalse(text.contains("motionBlurDirectional"));
            AuroraConfig.resetByPrefix("motionBlur");
            assertEquals(MotionBlurType.CLASSIC, cfg.motionBlurType);
            assertFalse(cfg.motionBlurKeepHandsSharp);
            assertEquals(0.0, cfg.motionBlurStrength);
            copy = manager.captureCurrent();
            PortableProfile.overlay(text, copy);
            manager.applyProfile(copy);
            assertEquals(type, cfg.motionBlurType);
            assertTrue(cfg.motionBlurKeepHandsSharp);
            assertEquals(0.4, cfg.motionBlurStrength);
        }
        manager.applyProfile(new Profile());
        assertEquals(MotionBlurType.CLASSIC, cfg.motionBlurType);
        assertFalse(cfg.motionBlurKeepHandsSharp);
        assertEquals(0.0, cfg.motionBlurStrength);
    }

    @Test void legacyConfigsAndProfilesWithRemovedPacingFieldsLoadCleanly() throws Exception {
        assertTrue(AuroraConfig.flushPending(5000));
        Path path = temporary.resolve("aurora.json");
        String legacy = "{\"smoothFramePacer\":true,\"framePacingStrategy\":\"PARK\","
                + "\"framePacerSpinThresholdMicros\":500,\"framePacerParkThresholdMicros\":2000,"
                + "\"framePacerLowCpuMode\":false,\"frameCapFps\":240,\"lowLatencyRender\":true,"
                + "\"disableVSync\":true,\"adaptiveRenderSleeping\":true,\"guiFpsLimit\":60,"
                + "\"perfUnfocusedLimit\":true,\"perfUnfocusedFps\":30,\"zoomLevel\":7.5}";
        Files.writeString(path, legacy);
        AuroraConfig.load();
        assertEquals(7.5, AuroraConfig.get().zoomLevel, 1e-6);

        var manager = ProfileManager.getInstance();
        manager.applyProfile(GSON.fromJson(
                "{\"name\":\"old\",\"fields\":{\"framePacingStrategy\":\"YIELD\",\"frameCapFps\":120,\"zoomLevel\":6.0}}",
                Profile.class));
        assertEquals(6.0, AuroraConfig.get().zoomLevel, 1e-6);
    }

    @Test void categoryChoicePreservesCustomOrderAcrossProfilesAndOldConfigs() throws Exception {
        assertTrue(AuroraConfig.flushPending(5000));
        Path path = temporary.resolve("aurora.json");
        Files.writeString(path, "{\"moduleCardOrder\":[\"crosshair\",\"zoom\"]}");
        AuroraConfig.load();
        assertFalse(AuroraConfig.get().moduleCategories);
        Files.writeString(path, "{\"moduleCategories\":true,\"moduleCardOrder\":[\"crosshair\",\"zoom\"]}");
        AuroraConfig.load();
        assertTrue(AuroraConfig.get().moduleCategories);
        ProfileManager.getInstance().applyProfile(GSON.fromJson("""
                {"name":"imported","fields":{"moduleCategories":false,"moduleCardOrder":["zoom"]}}
                """, Profile.class));
        assertTrue(AuroraConfig.get().moduleCategories);
        assertEquals(java.util.List.of("crosshair", "zoom"), AuroraConfig.get().moduleCardOrder);
        assertTrue(AuroraConfig.flushPending(5000));
        Files.writeString(path, "{}");
        AuroraConfig.load();
        assertTrue(AuroraConfig.get().moduleCategories);
    }

    @Test void legacyHudBackgroundsAreNormalizedOnLoadAndProfileApply() throws Exception {
        assertTrue(AuroraConfig.flushPending(5000));
        String fields = """
                {"scoreboardBackground":"VANILLA","inventoryHudBgMode":"VANILLA","mediaHudBgMode":"VANILLA",
                 "armorHudBgMode":"VANILLA","potionBgMode":"VANILLA","scoreboardBgColor":123456}
                """;
        Files.writeString(temporary.resolve("aurora.json"), fields);
        AuroraConfig.load();
        assertHudBackgrounds();
        ProfileManager.getInstance().applyProfile(GSON.fromJson("""
                {"name":"legacy","fields":%s}
                """.formatted(fields), Profile.class));
        assertHudBackgrounds();
    }

    private static void assertHudBackgrounds() {
        AuroraConfig cfg = AuroraConfig.get();
        assertEquals(AuroraConfig.HudBackground.SOLID, cfg.scoreboardBackground);
        assertEquals(AuroraConfig.HudBackground.SOLID, cfg.inventoryHudBgMode);
        assertEquals(AuroraConfig.HudBackground.SOLID, cfg.mediaHudBgMode);
        assertEquals(AuroraConfig.HudBackground.VANILLA, cfg.armorHudBgMode);
        assertEquals(AuroraConfig.HudBackground.VANILLA, cfg.potionBgMode);
        assertEquals(123456, cfg.scoreboardBgColor);
    }

    @Test void hudEditorGuideChoiceSurvivesReloadsAndProfileChanges() throws Exception {
        assertTrue(AuroraConfig.flushPending(5000));
        Files.writeString(temporary.resolve("aurora.json"), "{}");
        AuroraConfig.load();
        assertFalse(AuroraConfig.get().hudEditorGuideHidden, "older installs start with the guide visible");

        var manager = ProfileManager.getInstance();
        for (boolean hidden : new boolean[]{true, false}) {
            AuroraConfig.get().hudEditorGuideHidden = hidden;
            AuroraConfig.save();
            assertTrue(AuroraConfig.flushPending(5000));
            AuroraConfig.load();
            assertEquals(hidden, AuroraConfig.get().hudEditorGuideHidden);
            assertFalse(manager.captureCurrent().fields.containsKey("hudEditorGuideHidden"));
            manager.applyProfile(GSON.fromJson("""
                    {"name":"imported","fields":{"hudEditorGuideHidden":%s}}
                    """.formatted(!hidden), Profile.class));
            assertEquals(hidden, AuroraConfig.get().hudEditorGuideHidden);
        }
    }

    @Test void importingMediaSettingsCannotGrantDesktopAudioPermission() {
        var manager = ProfileManager.getInstance();
        var before = manager.captureCurrent();
        boolean permission = AuroraConfig.get().mediaDesktopSpectrum;
        try {
            AuroraConfig.get().mediaDesktopSpectrum = false;
            manager.applyProfile(GSON.fromJson("""
                    {"name":"media","fields":{"mediaControlsEnabled":true,"mediaNowPlayingHudEnabled":true,
                    "mediaHudSpectrum":true,"mediaDesktopSpectrum":true}}
                    """, Profile.class));
            assertTrue(AuroraConfig.get().mediaHudSpectrum);
            assertFalse(AuroraConfig.get().mediaDesktopSpectrum);
            AuroraConfig.get().mediaDesktopSpectrum = true;
            assertFalse(manager.captureCurrent().fields.containsKey("mediaDesktopSpectrum"));
        } finally {
            AuroraConfig.get().mediaDesktopSpectrum = permission;
            manager.applyProfile(before);
        }
    }

    @Test void profileApplyNormalizesNullCollections() {
        var manager = ProfileManager.getInstance();
        var before = manager.captureCurrent();
        try {
            manager.applyProfile(GSON.fromJson("""
                    {"name":"nulls","fields":{
                        "effectExpiryIncludedEffects":null,
                        "effectExpiryExcludedEffects":null,
                        "moduleLayouts":null,
                        "waypointsByWorld":null,
                        "soundVolumes":null,
                        "keystrokesExtraKeys":null
                    }}
                    """, Profile.class));
            var live = AuroraConfig.get();
            assertTrue(live.effectExpiryIncludedEffects.isEmpty());
            assertTrue(live.effectExpiryExcludedEffects.isEmpty());
            assertTrue(live.moduleLayouts.isEmpty());
            assertTrue(live.waypointsByWorld.isEmpty());
            assertTrue(live.soundVolumes.isEmpty());
            assertTrue(live.keystrokesExtraKeys.isEmpty());
        } finally {
            manager.applyProfile(before);
        }
    }

    @Test void legacyProfileMigratesEffectExpiryExclusionsAndPreservesExplicitEmptyList() {
        var manager = ProfileManager.getInstance();
        var before = manager.captureCurrent();
        try {
            manager.setRegisteredEffectIds(() -> java.util.List.of("minecraft:speed", "minecraft:strength", "minecraft:regeneration"));
            manager.applyProfile(GSON.fromJson("""
                    {"name":"legacy","fields":{
                        "effectExpiryExcludedEffects":["minecraft:speed"]
                    }}
                    """, Profile.class));
            assertEquals(java.util.List.of("minecraft:strength", "minecraft:regeneration"),
                    AuroraConfig.get().effectExpiryIncludedEffects);

            manager.applyProfile(GSON.fromJson("""
                    {"name":"explicit-empty","fields":{
                        "effectExpiryExcludedEffects":["minecraft:speed"],
                        "effectExpiryIncludedEffects":[]
                    }}
                    """, Profile.class));
            assertTrue(AuroraConfig.get().effectExpiryIncludedEffects.isEmpty(),
                    "explicitly empty inclusion list must be preserved");
        } finally {
            manager.setRegisteredEffectIds(java.util.List::of);
            manager.applyProfile(before);
        }
    }

    @Test void renameAsyncDispatchesCompletionAndUpdatesCachedIconMetadata() throws Exception {
        var manager = ProfileManager.getInstance();
        String oldName = "icon-old-" + System.nanoTime();
        String newName = "icon-new-" + System.nanoTime();
        var dispatched = new java.util.concurrent.atomic.AtomicBoolean(false);
        try {
            manager.setRenameCompletionExecutor(r -> {
                dispatched.set(true);
                r.run();
            });
            assertTrue(manager.create(oldName));
            manager.setIcon(oldName, "swords");
            assertEquals("swords", manager.icon(oldName));

            assertTrue(manager.renameAsync(oldName, newName).get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(dispatched.get(), "renameAsync must dispatch completion through configured executor");
            assertEquals("swords", manager.icon(newName));
            assertEquals("", manager.icon(oldName));
        } finally {
            manager.setRenameCompletionExecutor(Runnable::run);
            manager.delete(oldName);
            manager.delete(newName);
            manager.flushPending(5000);
        }
    }

    @Test void createThenImmediateSwitchSeesTheQueuedProfileAndDeleteIsNotUndone() throws Exception {
        // Regression (2026-10-19 relaunch acceptance): create() queues the
        // file asynchronously; switchTo() used to scan the directory before
        // it existed and silently refuse the switch.
        var manager = ProfileManager.getInstance();
        manager.saveCurrentBlocking();
        String name = "ryw-" + System.nanoTime();
        assertTrue(manager.create(name));
        assertTrue(manager.switchTo(name), "switching to a just-created profile must work");
        assertEquals(name, manager.currentProfile());
        assertTrue(manager.switchTo("default"));
        assertTrue(manager.delete(name));
        assertFalse(manager.listProfileNames().contains(name), "a queued delete is visible at once");
        assertTrue(AuroraConfig.flushPending(5000));
        manager.saveCurrentBlocking();
        assertFalse(Files.exists(temporary.resolve("profiles/" + name + ".json")), "no queued save resurrects it");
    }

    @Test void aFreshInstallHasEveryFairPlaySwitchOff() throws Exception {
        // ADR 0007. The effective default is the field initializer overlaid by
        // the release-defaults resource, so it is checked on a real instance.
        AuroraConfig fresh = new AuroraConfig();
        for (var feature : com.aurora.client.feature.FeatureCatalog.features()) {
            for (String name : feature.offByDefault()) {
                assertFalse(AuroraConfig.class.getField(name).getBoolean(fresh),
                        name + " (" + feature.name() + ") must be off in a fresh install");
            }
        }
        // Owner decision 2026-11-11: these two ship off now; the loop above covers
        // them through the catalog, checked here by name so a catalog edit can't drop them.
        assertFalse(fresh.fullBright);
        assertFalse(fresh.noFogEnabled);
        assertFalse(fresh.playerHealthShowPlayers);
        // docs/FAIR_PLAY.md tells server owners this one is on.
        assertTrue(fresh.hitboxEnabled);
    }

    @Test void aSavedPreferenceBeatsAChangedDefault() throws Exception {
        // A player who had FreeLook on before it became default-off keeps it on.
        var live = AuroraConfig.get();
        boolean original = live.freeLookEnabled;
        try {
            live.freeLookEnabled = true;
            assertTrue(AuroraConfig.saveBlocking());
            live.freeLookEnabled = false;
            AuroraConfig.load();
            assertTrue(AuroraConfig.get().freeLookEnabled, "the saved value wins over the new default");
        } finally {
            AuroraConfig.get().freeLookEnabled = original;
            AuroraConfig.saveBlocking();
        }
    }

    @Test void aSwitchHeldOffForABrokenMixinIsSavedAsThePlayerSetIt() throws Exception {
        // ADR 0004: a mixin that could not apply turns its feature off for the
        // session only. Neither aurora.json nor the profile may record that.
        var live = AuroraConfig.get();
        boolean original = live.zoomEnabled;
        live.zoomEnabled = true;
        try {
            com.aurora.client.health.HealthTestAccess.fail("GameRendererMixin");
            com.aurora.client.health.FeatureHealth.enforce(live);
            assertFalse(live.zoomEnabled, "held off in the running game");

            assertTrue(AuroraConfig.saveBlocking());
            Path configFile = temporary.resolve("aurora.json");
            var saved = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(configFile)).getAsJsonObject();
            assertTrue(saved.get("zoomEnabled").getAsBoolean(), "aurora.json keeps the player's value");
            assertTrue(ProfileManager.getInstance().captureCurrent().fields.get("zoomEnabled").getAsBoolean(),
                    "the profile snapshot keeps the player's value");

            // A feature reset replaces the value on purpose and is held off again.
            AuroraConfig.resetByPrefix("zoomEnabled");
            assertFalse(live.zoomEnabled);

            // Applying a profile replaces every value; the hold is re-applied at once.
            ProfileManager.getInstance().applyProfile(ProfileManager.getInstance().captureCurrent());
            assertFalse(live.zoomEnabled);
            assertTrue(ProfileManager.getInstance().captureCurrent().fields.get("zoomEnabled").getAsBoolean());
        } finally {
            com.aurora.client.health.HealthTestAccess.reset(live);
            live.zoomEnabled = original;
            AuroraConfig.saveBlocking();
        }
        assertEquals(original, live.zoomEnabled);
    }

    @Test void aWriteOrDeleteThatLandsDuringTheDirectoryScanIsStillSeen() {
        // Regression (2026-11-10 CI flake in the test above): the name scan read
        // the directory before snapshotting the writer's pending operations, so
        // an operation the worker finished in between was in neither view: a
        // just-created profile was missing, a just-deleted one still listed.
        // Filler profiles lengthen the directory read to widen that window.
        var manager = ProfileManager.getInstance();
        String stem = "scan-" + System.nanoTime();
        var fillers = new java.util.ArrayList<String>();
        try {
            for (int i = 0; i < 48; i++) {
                String filler = stem + "-f" + i;
                assertTrue(manager.create(filler));
                fillers.add(filler);
            }
            manager.saveCurrentBlocking();
            for (int i = 0; i < 40; i++) {
                String name = stem + "-" + i;
                assertTrue(manager.create(name));   // queued; the worker starts at once
                assertTrue(manager.listProfileNames().contains(name), "created profile missing on iteration " + i);
                manager.saveCurrentBlocking();      // the new file is on disk
                assertTrue(manager.delete(name));   // queued; the worker starts at once
                assertFalse(manager.listProfileNames().contains(name), "deleted profile listed on iteration " + i);
            }
        } finally {
            for (String filler : fillers) manager.delete(filler);
            manager.saveCurrentBlocking();
        }
    }

    @Test void releaseDefaultsArePortableIndependentAndKeepTheOwnersVisualChoices() throws Exception {
        var first = new AuroraConfig();
        var second = new AuroraConfig();
        assertEquals(AuroraConfig.FontType.FIRA_SANS, first.activeFont);
        assertEquals(AuroraConfig.TextRendererMode.ALL_TEXT, first.textRendererMode);
        assertFalse(first.infoEnabled);
        assertFalse(first.cpsEnabled);
        assertTrue(first.keystrokesEnabled);
        assertTrue(first.armorHudEnabled);
        assertTrue(first.potionHudEnabled);
        assertFalse(first.minimapEnabled);
        assertFalse(first.hitregEnabled);
        assertEquals(27, first.freeLookKey); // SDL X (release resource overlay)
        assertTrue(first.waypointsByWorld.isEmpty());
        assertTrue(first.playtimePerWorld.isEmpty());
        assertEquals(0, first.playtimeTotalMs);
        assertNotSame(first.theme, second.theme);
        assertNotSame(first.crosshairCustomPixels, second.crosshairCustomPixels);
        first.moduleLayouts.get("minimap").offsetX = 999;
        assertEquals(-5, second.moduleLayouts.get("minimap").offsetX);
        try (var in = getClass().getResourceAsStream("/assets/aurora/defaults/3.2.0.json")) {
            String resource = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            for (String forbidden : new String[]{"C:\\", "Users", "accessToken", "activeProfile",
                    "waypointsByWorld", "waypointNavigationByWorld", "playtimeTotalMs",
                    "playtimePerWorld", "fightStats", "framePacer", "worldMapCacheRegions"})
                assertFalse(resource.contains(forbidden), forbidden);
        }
    }

    @Test void freshLoadAndExistingUpgradePreserveTheirSeparateSettings() throws Exception {
        assertTrue(AuroraConfig.flushPending(5000));
        Path path = temporary.resolve("aurora.json");
        Files.deleteIfExists(path);
        AuroraConfig.load();
        assertTrue(AuroraConfig.flushPending(5000));
        var fresh = GSON.fromJson(Files.readString(path), AuroraConfig.class);
        assertEquals(AuroraConfig.FontType.FIRA_SANS, fresh.activeFont);
        assertEquals(-5, fresh.moduleLayouts.get("minimap").offsetX);
        String old = "{\"activeFont\":\"INTER\",\"freeLookKey\":86,\"infoEnabled\":true,"
                + "\"moduleLayouts\":{\"info\":{\"anchor\":\"BOTTOM_LEFT\",\"offsetX\":73,\"scale\":1.5}},"
                + "\"playtimeTotalMs\":123456,\"waypointsByWorld\":{}}";
        Files.writeString(path, old);
        AuroraConfig.load();
        var live = AuroraConfig.get();
        assertEquals(AuroraConfig.FontType.INTER, live.activeFont);
        assertEquals(25, live.freeLookKey); // migrated SDL V
        assertTrue(live.infoEnabled);
        assertEquals(73, live.moduleLayouts.get("info").offsetX);
        assertEquals(123456, live.playtimeTotalMs);
        assertEquals(old, Files.readString(path), "loading an existing config must not rewrite it");
        assertTrue(live.keystrokesEnabled, "missing fields receive release defaults");
        var manager = ProfileManager.getInstance();
        var snapshot = manager.captureCurrent();
        manager.applyProfile(snapshot);
        assertEquals(73, live.moduleLayouts.get("info").offsetX);
        assertEquals(AuroraConfig.FontType.INTER, live.activeFont);
        assertEquals(25, live.freeLookKey); // migrated SDL V
        AuroraConfig.save();
        assertTrue(AuroraConfig.flushPending(5000));
        AuroraConfig.load();
        assertEquals(73, AuroraConfig.get().moduleLayouts.get("info").offsetX);
    }

    @Test void corruptInputIsBackedUpBeforeRecoveryCanSave() throws Exception {
        assertTrue(AuroraConfig.flushPending(5000));
        Path path = temporary.resolve("aurora.json");
        String broken = "{broken config";
        Files.writeString(path, broken);
        AuroraConfig.load();
        try (var backups = Files.list(temporary)) {
            assertTrue(backups.filter(p -> p.getFileName().toString().startsWith("aurora.json.corrupt-"))
                    .anyMatch(p -> { try { return Files.readString(p).equals(broken); }
                        catch (Exception e) { return false; } }));
        }
        assertEquals(broken, Files.readString(path));
    }

    @Test void resetPositionsRestoresReleaseGeometryAndPreservesVisibilityAndLocks() {
        for (String id : new String[]{"info", "cps", "armor", "reach", "ping", "potion",
                "totem_pop", "toggle_sprint_sneak", "toggle_sprint", "toggle_sneak", "keystrokes", "minimap"}) {
            var module = new com.aurora.client.hud.module.HudModule(id) {
                public int getWidth() { return 20; }
                public int getHeight() { return 20; }
                protected void renderContent(net.minecraft.client.gui.GuiGraphicsExtractor g,
                        net.minecraft.client.Minecraft mc, int x, int y) {}
            };
            module.offsetX = 999;
            module.enabled = false;
            module.locked = true;
            module.scale = 3;
            module.resetLayoutToDefaults();
            var expected = com.aurora.client.config.ReleaseDefaults.layout(id);
            assertEquals(expected.anchor, module.anchor, id);
            assertEquals(expected.offsetX, module.offsetX, id);
            assertEquals(expected.offsetY, module.offsetY, id);
            assertEquals(expected.scale, module.scale, id);
            assertFalse(module.enabled, id);
            assertTrue(module.locked, id);
        }
    }

    @Test void defaultVisibleHudBoundsStaySeparateAtReleaseDisplaySizes() {
        var defaults = new AuroraConfig();
        // Conservative GUI-space envelopes: 4 armor slots, 8 effect rows,
        // movement/mouse/space keys. The owner's minimap is disabled by default.
        for (int[] size : new int[][]{{480,270},{640,360},{854,480},{960,540},{1280,720}}) {
            var boxes = new java.util.ArrayList<int[]>();
            for (Object[] spec : new Object[][]{{"armor",104,40},{"potion",190,224},
                    {"keystrokes",72,105}}) {
                var layout = defaults.moduleLayouts.get((String)spec[0]);
                int w = Math.round((int)spec[1] * layout.scale);
                int h = Math.round((int)spec[2] * layout.scale);
                int x = layout.anchor.applyX(size[0], w) + layout.offsetX;
                int y = layout.anchor.applyY(size[1], h) + layout.offsetY;
                assertTrue(x >= 0 && y >= 0 && x+w <= size[0] && y+h <= size[1], (String)spec[0]);
                for (int[] b : boxes)
                    assertFalse(x < b[0]+b[2] && x+w > b[0] && y < b[1]+b[3] && y+h > b[1]);
                boxes.add(new int[]{x,y,w,h});
            }
        }
    }
}
