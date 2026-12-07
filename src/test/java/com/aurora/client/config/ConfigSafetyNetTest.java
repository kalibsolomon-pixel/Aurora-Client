package com.aurora.client.config;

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

import static org.junit.jupiter.api.Assertions.*;

class ConfigSafetyNetTest {
    private static final Gson GSON = new Gson();

    @TempDir
    Path tempDir;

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
