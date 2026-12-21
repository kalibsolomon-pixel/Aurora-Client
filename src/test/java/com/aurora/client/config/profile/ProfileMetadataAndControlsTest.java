package com.aurora.client.config.profile;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.util.KeyCombo;
import com.google.gson.Gson;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Profile icons, hotkeys and "Separate controls" (2026-11-12). */
class ProfileMetadataAndControlsTest {
    @TempDir static Path temporary;
    private static final Gson GSON = new Gson();

    /** A stand-in for the game's bindings. */
    static final class FakeBridge implements ControlsBridge {
        Map<String, String> live = new LinkedHashMap<>(Map.of("key.jump", "key.keyboard.space"));
        final List<Map<String, String>> applied = new ArrayList<>();
        @Override public Map<String, String> capture() { return new LinkedHashMap<>(live); }
        @Override public void apply(Map<String, String> controls) { applied.add(controls); live = new LinkedHashMap<>(controls); }
    }

    private static final FakeBridge BRIDGE = new FakeBridge();

    @BeforeAll static void isolate() {
        ConfigDirectory.set(temporary);
        ProfileManager.getInstance().load();
        ProfileManager.getInstance().setControlsBridge(BRIDGE);
    }

    @AfterAll static void detach() {
        ProfileManager.getInstance().setControlsBridge(null);
        AuroraConfig.get().profilesOwnControls = true;
        // Drain the async profile and config writers before JUnit deletes the temp directory:
        // a write still landing in profiles/ made the cleanup fail now and then (2026-11-15).
        ProfileManager.getInstance().saveCurrentBlocking();
        assertTrue(AuroraConfig.flushPending(5000), "config writes drained");
    }

    private static String unique(String prefix) {
        return prefix + "-" + System.nanoTime();
    }

    @Test void startersAreIndependentInactiveCopiesWithLocalBindingsAndPacks() {
        var manager = ProfileManager.getInstance();
        var live = AuroraConfig.get();
        var original = manager.currentProfile();
        var before = manager.captureCurrent();
        boolean ownKeys = live.profilesOwnControls, ownPacks = live.profilesOwnPacks;
        var selected = new ArrayList<List<String>>();
        var packs = List.of("file/b", "file/a");
        manager.setPackBridge(new ProfileManager.PackBridge() {
            public List<String> capture() { return packs; }
            public void select(List<String> ids) { selected.add(ids); }
        });
        try {
            live.profilesOwnControls = live.profilesOwnPacks = true;
            live.zoomKey = KeyCombo.of(42, KeyCombo.CTRL);
            live.memoryEnabled = live.pulsarEnabled = live.hitregEnabled = true;
            live.keystrokesEnabled = live.infoShowCps = live.minimapShowPlayers = true;
            var bindings = Map.of("key.jump", "key.keyboard.j");
            BRIDGE.live = bindings;
            assertTrue(manager.create("pvp"));
            String pvp = manager.createStarter(StarterProfile.PVP);
            assertEquals("PvP Copy", pvp);
            assertEquals("PvP Copy 2", manager.createStarter(StarterProfile.PVP));
            assertEquals("SMP", manager.createStarter(StarterProfile.SMP));
            assertEquals("Minimal", manager.createStarter(StarterProfile.MINIMAL));
            assertEquals(original, manager.currentProfile());
            assertTrue(live.keystrokesEnabled);
            assertTrue(selected.isEmpty());
            live.zoomKey = 7;
            BRIDGE.live = Map.of();

            assertTrue(manager.switchTo(pvp));
            assertEquals(KeyCombo.of(42, KeyCombo.CTRL), live.zoomKey);
            assertEquals(bindings, BRIDGE.live);
            assertEquals(packs, selected.getLast());
            checkStarter(live, StarterProfile.PVP);
            assertTrue(manager.switchTo("SMP"));
            checkStarter(live, StarterProfile.SMP);
            assertTrue(manager.switchTo("Minimal"));
            checkStarter(live, StarterProfile.MINIMAL);
            assertTrue(manager.switchTo("pvp"));
            assertTrue(live.keystrokesEnabled, "existing case-insensitive match must survive");
        } finally {
            manager.setPackBridge(null);
            manager.switchTo(original);
            manager.applyProfile(before);
            live.profilesOwnControls = ownKeys;
            live.profilesOwnPacks = ownPacks;
        }
    }

    private static void checkStarter(AuroraConfig cfg, StarterProfile starter) {
        assertTrue(cfg.saturationBarEnabled);
        assertFalse(cfg.keystrokesEnabled || cfg.cpsEnabled || cfg.infoShowCps || cfg.pingHudEnabled);
        assertFalse(cfg.toolDurabilityAlertEnabled || cfg.effectExpiryAlertEnabled);
        assertFalse(cfg.hitregEnabled || cfg.memoryEnabled || cfg.pulsarEnabled || cfg.freeLookEnabled);
        assertFalse(cfg.minimapShowCoords || cfg.minimapShowBiome || cfg.minimapShowPlayers || cfg.minimapShowEntities);
        assertTrue(cfg.moduleLayouts.get("info").enabled);
        switch (starter) {
            case PVP -> {
                assertTrue(cfg.infoEnabled && cfg.showFps && cfg.infoShowPing && cfg.hitboxEnabled
                        && cfg.crosshairEnabled && cfg.armorHudEnabled && cfg.potionHudEnabled);
                assertFalse(cfg.showCoords || cfg.armorAlertEnabled || cfg.worldMapEnabled
                        || cfg.minimapEnabled || cfg.waypointsEnabled || cfg.deathWaypointEnabled);
                assertEquals(AuroraConfig.HudBackground.SOLID, cfg.infoBgMode);
                assertEquals(AuroraConfig.HudBackground.SOLID, cfg.armorHudBgMode);
                assertEquals(AuroraConfig.HudBackground.SOLID, cfg.potionBgMode);
            }
            case SMP -> {
                assertTrue(cfg.armorHudEnabled && cfg.potionHudEnabled && cfg.armorAlertEnabled
                        && cfg.armorAlertHudEnabled && cfg.worldMapEnabled && cfg.minimapEnabled
                        && cfg.waypointsEnabled && cfg.deathWaypointEnabled);
                assertEquals(10, cfg.armorAlertThresholdPct);
                assertFalse(cfg.infoEnabled || cfg.hitboxEnabled || cfg.crosshairEnabled);
                assertEquals(AuroraConfig.HudBackground.VANILLA, cfg.armorHudBgMode);
                assertEquals(AuroraConfig.HudBackground.VANILLA, cfg.potionBgMode);
                assertTrue(cfg.moduleLayouts.get("armor").offsetY > cfg.moduleLayouts.get("minimap").offsetY + cfg.minimapSize);
            }
            case MINIMAL -> {
                assertTrue(cfg.infoEnabled && cfg.showCoords && cfg.hitboxEnabled && cfg.worldMapEnabled && cfg.deathWaypointEnabled);
                assertFalse(cfg.showFps || cfg.infoShowPing || cfg.waypointsEnabled || cfg.minimapEnabled
                        || cfg.crosshairEnabled || cfg.armorHudEnabled || cfg.potionHudEnabled || cfg.armorAlertEnabled);
                assertEquals(AuroraConfig.HudBackground.NONE, cfg.infoBgMode);
            }
        }
    }

    @Test void oldProfilesKeepTurningSwayAndDiscardIdleMotion() {
        var target = new Profile();
        PortableProfile.overlay("""
                Aurora-1:{"animHandSway":0.35,"idleSwayEnabled":true,"idleSwayCurve":"CIRCULAR","idleSwayStrength":10}
                """.strip(), target);
        assertEquals(0.35, target.fields.get("animHandSway").getAsDouble());
        assertFalse(target.fields.keySet().stream().anyMatch(key -> key.startsWith("idleSway")));
    }

    @Test void sharingNeverExportsLocationsControlsNamesOrPackFiles() {
        var manager = ProfileManager.getInstance();
        Profile source = manager.captureCurrent();
        source.name = "Private";
        source.servers = List.of("Private.example");
        source.packs = List.of("file/Private.zip");
        source.fields.put("streamerSelfAlias", GSON.toJsonTree("Private"));
        source.fields.put("zoomLevel", GSON.toJsonTree(6.5));
        String text = PortableProfile.encode(source);
        assertFalse(text.contains("Private"));
        assertFalse(text.contains("waypointsByWorld"));
        assertFalse(text.contains("hudEditorKey"));
        assertFalse(text.contains("profilesOwnPacks"));
        var target = manager.captureCurrent();
        PortableProfile.overlay(text, target);
        assertEquals(6.5, target.fields.get("zoomLevel").getAsDouble());
        String current = manager.currentProfile();
        String copy = manager.importCopy(text);
        assertNotEquals(copy, manager.importCopy(text));
        assertEquals(current, manager.currentProfile());
        assertThrows(RuntimeException.class, () -> manager.importCopy("Aurora-1:{\"moduleLayouts\":{\"info\":null}}"));
    }

    @Test void packSelectionFollowsProfilesOnlyWhenRequested() {
        var manager = ProfileManager.getInstance();
        var selected = new ArrayList<List<String>>();
        manager.setPackBridge(new ProfileManager.PackBridge() {
            public List<String> capture() { return List.of("file/a", "file/b"); }
            public void select(List<String> ids) { selected.add(ids); }
        });
        try {
            Profile saved = manager.captureCurrent();
            AuroraConfig.get().profilesOwnPacks = false;
            manager.applyProfile(saved);
            assertNull(selected.getLast());
            AuroraConfig.get().profilesOwnPacks = true;
            manager.applyProfile(saved);
            assertEquals(List.of("file/a", "file/b"), selected.getLast());
            saved.packs = List.of();
            manager.applyProfile(saved);
            assertEquals(List.of(), selected.getLast());
            saved.packs = null;
            manager.applyProfile(saved);
            assertNull(selected.getLast());
        } finally {
            manager.setPackBridge(null);
            AuroraConfig.get().profilesOwnPacks = false;
        }
    }

    @Test void iconAndHotkeySurviveEverySaveAndSwitch() throws Exception {
        var manager = ProfileManager.getInstance();
        String name = unique("meta");
        assertTrue(manager.create(name));
        assertTrue(manager.setIcon(name, "swords"));
        assertTrue(manager.setHotkey(name, 30));
        assertTrue(manager.switchTo(name));
        AuroraConfig.get().zoomLevel = 7.5;
        manager.saveCurrentBlocking();
        Profile disk = GSON.fromJson(Files.readString(temporary.resolve("profiles/" + name + ".json")), Profile.class);
        assertEquals("swords", disk.icon, "a settings save keeps the icon");
        assertEquals(30, disk.hotkey, "a settings save keeps the hotkey");
        assertEquals("swords", manager.icon(name));
        assertEquals(30, manager.hotkey(name));
        assertTrue(manager.switchTo("default"));
        assertEquals("swords", manager.icon(name), "switching away keeps it too");
    }

    @Test void combosAreTheirOwnBindingsAndSurviveSaves() throws Exception {
        // Owner request 2026-11-12: Ctrl / Shift / Alt + a key, one int (KeyCombo).
        var manager = ProfileManager.getInstance();
        String plain = unique("plain"), combo = unique("combo");
        int ctrlShiftP = KeyCombo.of(19, KeyCombo.CTRL | KeyCombo.SHIFT);
        assertTrue(manager.create(plain));
        assertTrue(manager.create(combo));
        assertTrue(manager.setHotkey(plain, 19));
        assertTrue(manager.setHotkey(combo, ctrlShiftP));
        assertEquals(19, manager.hotkey(plain), "P and Ctrl + Shift + P sit on different profiles");
        assertEquals(ctrlShiftP, manager.hotkey(combo));
        assertTrue(manager.switchTo(combo));
        manager.saveCurrentBlocking();
        Profile disk = GSON.fromJson(Files.readString(temporary.resolve("profiles/" + combo + ".json")), Profile.class);
        assertEquals(ctrlShiftP, disk.hotkey, "a settings save keeps the combo");
        assertTrue(manager.setHotkey(plain, ctrlShiftP));
        assertEquals(-1, manager.hotkey(combo), "the same combo moves, as a plain key does");
        assertTrue(manager.switchTo("default"));
        Profile old = GSON.fromJson("{\"name\":\"old\",\"hotkey\":30}", Profile.class);
        assertEquals(30, KeyCombo.key(old.hotkey));
        assertEquals(0, KeyCombo.modifiers(old.hotkey), "files from before combos read as plain keys");
    }

    @Test void oneKeyBelongsToOneProfileAndDuplicatesStartWithout() {
        var manager = ProfileManager.getInstance();
        String a = unique("a"), b = unique("b");
        assertTrue(manager.create(a));
        assertTrue(manager.create(b));
        assertTrue(manager.setHotkey(a, 44));
        assertTrue(manager.setHotkey(b, 44));
        assertEquals(-1, manager.hotkey(a), "binding the key elsewhere takes it away");
        assertEquals(44, manager.hotkey(b));
        String copy = unique("copy");
        assertTrue(manager.duplicate(b, copy));
        assertEquals(-1, manager.hotkey(copy), "a duplicate does not share the key");
        assertEquals(44, manager.hotkeys().get(b));
        assertTrue(manager.setHotkey(b, -1));
        assertFalse(manager.hotkeys().containsKey(b));
    }

    @Test void profilesControlLogoDisplayButCannotUndoAnOptOut() {
        var manager = ProfileManager.getInstance();
        var live = AuroraConfig.get();
        boolean share = live.shareAuroraLogo;
        boolean show = live.nametagAuroraLogo;
        boolean enabled = live.nametagsEnabled;
        try {
            live.shareAuroraLogo = false;
            live.nametagsEnabled = false;
            var profile = GSON.fromJson("""
                    {"name":"logos","fields":{"shareAuroraLogo":true,"nametagAuroraLogo":false}}
                    """, Profile.class);
            manager.applyProfile(profile);
            assertFalse(live.shareAuroraLogo);
            assertFalse(live.nametagAuroraLogo);
            assertTrue(live.nametagsEnabled, "Older profiles retain their individual decorations");
            live.nametagsEnabled = false;
            var saved = manager.captureCurrent();
            live.nametagsEnabled = true;
            manager.applyProfile(saved);
            assertFalse(live.nametagsEnabled);
            assertFalse(manager.captureCurrent().fields.containsKey("shareAuroraLogo"));
            profile.fields.clear();
            manager.applyProfile(profile);
            assertTrue(live.nametagAuroraLogo);
            assertFalse(live.shareAuroraLogo);
        } finally {
            live.shareAuroraLogo = share;
            live.nametagAuroraLogo = show;
            live.nametagsEnabled = enabled;
        }
    }

    @Test void onlyExplicitLocalBooleansEnableAutomaticChecks() {
        var old = GSON.fromJson(com.aurora.client.config.ResourcePackMigrator.migrateConfig("""
                {"resourcepackAutoUpdate":"true"}
                """), AuroraConfig.class);
        assertTrue(old.resourcepackRestore);
        assertFalse(old.resourcepackAutoUpdate);
        var explicit = GSON.fromJson(com.aurora.client.config.ResourcePackMigrator.migrateConfig("""
                {"resourcepackAutoUpdate":true,"resourcepackRestore":false}
                """), AuroraConfig.class);
        assertFalse(explicit.resourcepackRestore);
        assertTrue(explicit.resourcepackAutoUpdate);
    }

    @Test void importedProfilesCannotAuthorizeModrinthUpdates() {
        var manager = ProfileManager.getInstance();
        var live = AuroraConfig.get();
        var profile = GSON.fromJson("""
                {"name":"packs","fields":{"resourcepackAutoUpdate":true}}
                """, Profile.class);
        boolean before = live.resourcepackAutoUpdate;
        try {
            live.resourcepackAutoUpdate = false;
            manager.applyProfile(profile);
            assertFalse(live.resourcepackAutoUpdate);
            live.resourcepackAutoUpdate = true;
            assertFalse(manager.captureCurrent().fields.containsKey("resourcepackAutoUpdate"));
        } finally {
            live.resourcepackAutoUpdate = before;
        }
    }

    @Test void separateControlsDecidesWhetherBindingsFollowTheProfile() {
        var manager = ProfileManager.getInstance();
        var live = AuroraConfig.get();
        Profile p = GSON.fromJson("{\"name\":\"keys\",\"keybindVersion\":1,\"fields\":{\"zoomKey\":7,\"keybindVersion\":1}}", Profile.class);
        p.controls = new LinkedHashMap<>(Map.of("key.jump", "key.keyboard.j"));

        live.profilesOwnControls = false;
        live.zoomKey = 9;
        BRIDGE.applied.clear();
        manager.applyProfile(p);
        assertEquals(9, live.zoomKey, "off: Aurora's bindings stay global");
        assertTrue(BRIDGE.applied.isEmpty(), "off: the game's bindings are left alone");

        live.profilesOwnControls = true;
        manager.applyProfile(p);
        assertEquals(7, live.zoomKey, "on: the profile's Aurora binding applies");
        assertEquals(List.of(Map.of("key.jump", "key.keyboard.j")), BRIDGE.applied, "on: the game's bindings apply");
    }

    @Test void capturesIncludeTheGamesBindingsWhateverTheToggle() {
        var manager = ProfileManager.getInstance();
        AuroraConfig.get().profilesOwnControls = false;
        BRIDGE.live = new LinkedHashMap<>(Map.of("key.sneak", "key.keyboard.left.shift"));
        assertEquals(Map.of("key.sneak", "key.keyboard.left.shift"), manager.captureCurrent().controls,
                "captured even when off, so turning it on later finds them");
        AuroraConfig.get().profilesOwnControls = true;
    }

    @Test void oldProfilesLoadAndLeaveTheGamesBindingsAlone() {
        Profile old = GSON.fromJson("{\"name\":\"old\",\"createdAtMs\":1,\"fields\":{}}", Profile.class);
        assertEquals("", old.icon);
        assertEquals(-1, old.hotkey);
        assertNull(old.controls);
        BRIDGE.applied.clear();
        ProfileManager.getInstance().applyProfile(old);
        assertTrue(BRIDGE.applied.isEmpty(), "no captured controls, nothing applied");
    }

    @Test void theToggleIsGlobal() {
        assertFalse(ProfileFieldSet.isProfileScoped("profilesOwnControls"));
        assertTrue(new AuroraConfig().profilesOwnControls, "on by default: today's behaviour");
    }
}
