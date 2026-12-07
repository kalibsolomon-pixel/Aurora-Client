package com.aurora.client.pulsar;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.config.profile.Profile;
import com.aurora.client.config.profile.ProfileManager;
import com.google.gson.Gson;
import dev.phenomena.config.Config;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.nio.file.Files;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the real config/profile schema without Minecraft or a live configuration directory. */
class PulsarSettingsIntegrationTest {
    private static final Gson GSON = new Gson();
    @TempDir Path directory;
    private AuroraConfig previous;
    private Path previousDirectory;

    @BeforeEach void isolate() throws Exception {
        previousDirectory = (Path) directoryField().get(null);
        previous = AuroraConfig.get();
        ConfigDirectory.set(directory);
        instanceField().set(null, new AuroraConfig());
    }

    @AfterEach void restore() throws Exception {
        assertTrue(AuroraConfig.flushPending(5000));
        instanceField().set(null, previous);
        directoryField().set(null, previousDirectory);
    }

    @Test void repeatedFeatureResetDoesNotShareFactoryObjects() {
        Config defaults = new AuroraConfig().pulsarSettings;
        AuroraConfig live = AuroraConfig.get();
        live.pulsarSettings.perfectReachTarget = 2.5;
        live.pulsarSettings.jumpWindowTicks = 9;
        AuroraConfig.resetByPrefix("pulsar");
        Config first = live.pulsarSettings;
        assertEquals(defaults.perfectReachTarget, first.perfectReachTarget);
        assertEquals(defaults.jumpWindowTicks, first.jumpWindowTicks);
        first.perfectReachTarget = 2.9;
        first.jumpWindowTicks = 1;
        AuroraConfig.resetByPrefix("pulsar");
        assertNotSame(first, live.pulsarSettings);
        assertEquals(defaults.perfectReachTarget, live.pulsarSettings.perfectReachTarget);
        assertEquals(defaults.jumpWindowTicks, live.pulsarSettings.jumpWindowTicks);
    }

    @Test void profileCaptureAndRepeatedApplyIsolateSettings() throws Exception {
        AuroraConfig live = AuroraConfig.get();
        live.pulsarSettings.perfectReachTolerance = .11;
        live.pulsarSettings.jumpWindowTicks = 6;
        Profile captured = capture();
        live.pulsarSettings.perfectReachTolerance = .3;
        live.pulsarSettings.jumpWindowTicks = 2;
        apply(captured);
        Config restored = live.pulsarSettings;
        assertEquals(.11, restored.perfectReachTolerance);
        assertEquals(6, restored.jumpWindowTicks);
        restored.perfectReachTolerance = .2;
        restored.jumpWindowTicks = 8;
        apply(captured);
        assertNotSame(restored, live.pulsarSettings);
        assertEquals(.11, live.pulsarSettings.perfectReachTolerance);
        assertEquals(6, live.pulsarSettings.jumpWindowTicks);
    }

    @Test void oldAndNullSettingsProfilesGetIndependentDefaults() throws Exception {
        Profile old = profile("{}");
        Config defaults = new AuroraConfig().pulsarSettings;
        apply(old);
        AuroraConfig.get().pulsarSettings.retention = 7;
        AuroraConfig.get().pulsarSettings.jumpWindowTicks = 9;
        apply(old);
        assertEquals(defaults.retention, AuroraConfig.get().pulsarSettings.retention);
        assertEquals(defaults.jumpWindowTicks, AuroraConfig.get().pulsarSettings.jumpWindowTicks);
        apply(profile("{\"pulsarSettings\":null}"));
        assertNotNull(AuroraConfig.get().pulsarSettings);
        assertEquals(defaults.perfectReachTarget, AuroraConfig.get().pulsarSettings.perfectReachTarget);
    }

    @Test void bridgeRetainsControllerConfigAndPreservesUnsavedDashboardEdits() {
        Config stable = new Config();
        AuroraConfig.get().pulsarSettings.perfectReachTarget = 4.5;
        PulsarConfigBridge.reload(stable);
        assertSame(stable, AuroraConfig.get().pulsarSettings);
        assertEquals(4.5, stable.perfectReachTarget);
        stable.perfectReachTolerance = .2;
        stable.jumpWindowTicks = 7;
        PulsarConfigBridge.reload(stable);
        assertSame(stable, AuroraConfig.get().pulsarSettings);
        assertEquals(.2, stable.perfectReachTolerance);
        assertEquals(7, stable.jumpWindowTicks);
    }

    @Test void profileReloadUpdatesTheStableConfigWithoutChangingCapturedProfile() throws Exception {
        Config stable = new Config();
        PulsarConfigBridge.reload(stable);
        stable.jumpWindowTicks = 7;
        Profile outgoing = capture();
        apply(profile("{\"pulsarSettings\":{\"perfectReachTarget\":4}}"));
        assertNotSame(stable, AuroraConfig.get().pulsarSettings);
        PulsarConfigBridge.reload(stable);
        assertSame(stable, AuroraConfig.get().pulsarSettings);
        assertEquals(4, stable.perfectReachTarget);
        stable.jumpWindowTicks = 2;
        apply(outgoing);
        PulsarConfigBridge.reload(stable);
        assertEquals(7, stable.jumpWindowTicks);
    }

    @Test void profileValidationBoundsValues() throws Exception {
        apply(profile("{\"pulsarSettings\":{\"perfectReachTarget\":100,\"retention\":-1,"
                + "\"jumpWindowTicks\":40,\"correlationMillis\":1}}"));
        Config settings = AuroraConfig.get().pulsarSettings;
        assertEquals(10, settings.perfectReachTarget);
        assertEquals(1, settings.retention);
        assertEquals(10, settings.jumpWindowTicks);
        assertEquals(50, settings.correlationMillis);
    }

    /** Settings written before the measurement-only simplification still load unchanged. */
    @Test void retiredSettingsInOlderSchemasAreIgnored() throws Exception {
        apply(profile("{\"pulsarSettings\":{\"schemaVersion\":1,\"display\":\"BOTH\",\"hudOverlay\":true,"
                + "\"perfectReachTarget\":2.8,\"sound\":false,\"perHitChat\":true,\"chatSummary\":true,"
                + "\"timingToleranceTicks\":2,\"comboSeconds\":4,\"soundChannel\":\"MASTER\","
                + "\"density\":\"COMPACT\",\"feedback\":[{\"color\":1,\"sound\":\"x\"}],"
                + "\"analytics\":{\"x\":7},\"alert\":null,\"volume\":.5}}"));
        Config settings = AuroraConfig.get().pulsarSettings;
        assertEquals(Config.SCHEMA, settings.schemaVersion);
        assertEquals(2.8, settings.perfectReachTarget);
        apply(profile("{\"pulsarSettings\":{\"schemaVersion\":2,\"chatSummary\":true,"
                + "\"exchangeInactivitySeconds\":5,\"maxStorageMb\":9,\"jumpWindowTicks\":3}}"));
        assertEquals(Config.SCHEMA, AuroraConfig.get().pulsarSettings.schemaVersion);
        assertEquals(3, AuroraConfig.get().pulsarSettings.jumpWindowTicks);
    }

    @Test void unsupportedProfileSchemaFallsBackWithoutChangingItsRecoverableInput() throws Exception {
        Profile invalid = profile("{\"pulsarSettings\":{\"schemaVersion\":999},\"pulsarEnabled\":false}");
        assertDoesNotThrow(() -> apply(invalid));
        assertEquals(Config.SCHEMA, AuroraConfig.get().pulsarSettings.schemaVersion);
        assertEquals(999, invalid.fields.get("pulsarSettings").getAsJsonObject().get("schemaVersion").getAsInt());
        Config stable = new Config();
        Config unsupported = new Config();
        unsupported.schemaVersion = 999;
        AuroraConfig.get().pulsarSettings = unsupported;
        assertDoesNotThrow(() -> PulsarConfigBridge.reload(stable));
        assertSame(stable, AuroraConfig.get().pulsarSettings);
        assertEquals(Config.SCHEMA, stable.schemaVersion);
    }

    @Test void unsupportedDiskSchemaPreservesInputAndUnrelatedPreferences() throws Exception {
        String input = "{\"pulsarSettings\":{\"schemaVersion\":999},\"pulsarEnabled\":false,\"zoomLevel\":7}";
        Files.writeString(directory.resolve("aurora.json"), input);
        AuroraConfig.load();
        assertEquals(Config.SCHEMA, AuroraConfig.get().pulsarSettings.schemaVersion);
        assertEquals(7, AuroraConfig.get().zoomLevel);
        try (var files = Files.list(directory)) {
            Path backup = files.filter(path -> path.getFileName().toString().startsWith("aurora.json.pulsar-invalid-"))
                    .findFirst().orElseThrow();
            assertEquals(input, Files.readString(backup));
        }
    }

    private static Profile profile(String fields) {
        return GSON.fromJson("{\"name\":\"pulsar-test\",\"keybindVersion\":1,\"fields\":" + fields + "}", Profile.class);
    }

    private static Profile capture() throws Exception {
        Method method = ProfileManager.class.getDeclaredMethod("captureCurrent");
        method.setAccessible(true);
        return (Profile) method.invoke(ProfileManager.getInstance());
    }

    private static void apply(Profile profile) throws Exception {
        Method method = ProfileManager.class.getDeclaredMethod("applyProfile", Profile.class);
        method.setAccessible(true);
        try {
            method.invoke(ProfileManager.getInstance(), profile);
        } catch (InvocationTargetException exception) {
            if (exception.getCause() instanceof Exception cause) throw cause;
            throw exception;
        }
    }

    private static Field instanceField() throws Exception {
        Field field = AuroraConfig.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        return field;
    }

    private static Field directoryField() throws Exception {
        Field field = ConfigDirectory.class.getDeclaredField("directory");
        field.setAccessible(true);
        return field;
    }
}
