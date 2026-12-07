package com.aurora.client.health;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.config.profile.ProfileManager;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class CrashAttributionAndQuarantineTest {

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(ProfileManager.getInstance().flushPending(5000));
        assertTrue(CrashQuarantine.flushPending(5000));
        ConfigDirectory.set(tempDir);
        MixinHealth.resetForTests();
        CrashQuarantine.resetForTests();
        FeatureHealth.resetForTests();
    }

    @AfterEach
    void tearDown() throws Exception {
        MixinHealth.resetForTests();
        CrashQuarantine.resetForTests();
        FeatureHealth.resetForTests();
        Path resetDir = tempDir.resolve("_reset");
        Files.createDirectories(resetDir);
        ConfigDirectory.set(resetDir);
        AuroraConfig.load();
        ProfileManager.getInstance().load();
        assertTrue(AuroraConfig.flushPending(5000));
        assertTrue(ProfileManager.getInstance().flushPending(5000));
        assertTrue(CrashQuarantine.flushPending(5000));
    }

    private static Throwable syntheticCrash(Throwable root, StackTraceElement... frames) {
        root.setStackTrace(frames);
        return root;
    }

    @Test
    void unrelatedVanillaCrashIsNotAttributedAndWritesNoState() {
        Throwable crash = syntheticCrash(
                new NullPointerException("boom"),
                new StackTraceElement("net.minecraft.client.Minecraft", "tick", "Minecraft.java", 100),
                new StackTraceElement("net.minecraft.client.main.Main", "main", "Main.java", 42)
        );
        CrashAttribution.Result result = CrashAttribution.analyze(crash);
        assertFalse(result.involved());
        assertFalse(result.pinned());

        CrashQuarantine.recordCrash(result, tempDir.resolve("crash-reports/crash-1.txt"));
        assertFalse(Files.exists(CrashQuarantine.statePath()));
        assertNull(CrashQuarantine.pendingNotice());
        assertFalse(CrashQuarantine.anyQuarantined());
    }

    @Test
    void registeredMixinHandlerPinsSingleFeatureWithPlainEnglishReason() {
        MixinHealth.noteHandler("net.minecraft.client.player.LocalPlayer",
                "handler$zba000$aurora$attack", "hitreg.AttackMixin");
        Throwable crash = syntheticCrash(
                new NullPointerException("target was null"),
                new StackTraceElement("net.minecraft.client.player.LocalPlayer",
                        "handler$zba000$aurora$attack", "LocalPlayer.java", 812),
                new StackTraceElement("net.minecraft.client.Minecraft", "startAttack", "Minecraft.java", 1420)
        );

        CrashAttribution.Result result = CrashAttribution.analyze(crash);
        assertTrue(result.involved());
        assertTrue(result.pinned());
        assertEquals("better_hitreg", result.pinnedFeatureId());
        assertEquals("Better Hitreg", result.pinnedFeatureName());
        assertEquals("NullPointerException", result.exceptionName());
        assertEquals("the hit-timing hook", result.hookReason());

        Path reportFile = tempDir.resolve("crash-reports/crash-hitreg.txt");
        CrashQuarantine.recordCrash(result, reportFile);

        CrashQuarantine.SuspectRecord notice = CrashQuarantine.pendingNotice();
        assertNotNull(notice);
        assertEquals("Better Hitreg caused your last crash (NullPointerException in the hit-timing hook). It has been turned off.",
                CrashAttribution.noticeMessage(notice));
        assertEquals(reportFile.toAbsolutePath().toString(), notice.crashReportPath());

        String section = CrashAttribution.formatCrashSection(result, "3.10.0");
        assertTrue(section.contains("-- Aurora --"));
        assertTrue(section.contains("Better Hitreg (better_hitreg)"));
        assertTrue(section.contains("NullPointerException in the hit-timing hook"));
    }

    @Test
    void featureBehindSharedWrapperPinsToThatFeature() {
        Throwable crash = syntheticCrash(
                new IllegalStateException("bad chat state"),
                new StackTraceElement("com.aurora.client.chat.ChatSuite", "formatLine", "ChatSuite.java", 88),
                new StackTraceElement("com.aurora.client.diagnostics.Timed", "lambda$hud$0", "Timed.java", 24),
                new StackTraceElement("net.minecraft.client.gui.Gui", "render", "Gui.java", 300)
        );

        CrashAttribution.Result result = CrashAttribution.analyze(crash);
        assertTrue(result.involved());
        assertTrue(result.pinned());
        assertEquals("chat", result.pinnedFeatureId());
        assertEquals("Chat", result.pinnedFeatureName());
        assertEquals("the chat renderer", result.hookReason());
    }

    @Test
    void multiFeatureAndSharedCodeCrashesQuarantineNothing() {
        // Shared mixin serving both ping and tab_list.
        MixinHealth.noteHandler("net.minecraft.client.gui.components.PlayerTabOverlay",
                "handler$zz001$aurora$render", "PlayerListHudMixin");
        Throwable multiMixin = syntheticCrash(
                new ArrayIndexOutOfBoundsException("2"),
                new StackTraceElement("net.minecraft.client.gui.components.PlayerTabOverlay",
                        "handler$zz001$aurora$render", "PlayerTabOverlay.java", 200)
        );
        CrashAttribution.Result r1 = CrashAttribution.analyze(multiMixin);
        assertTrue(r1.involved());
        assertFalse(r1.pinned(), "multi-feature mixin must never blame one feature");

        CrashQuarantine.recordCrash(r1, tempDir.resolve("crash-reports/crash-multi.txt"));
        assertFalse(CrashQuarantine.anyQuarantined());
        assertNotNull(CrashQuarantine.pendingNotice());
        assertFalse(CrashQuarantine.pendingNotice().isPinned());
        assertEquals("Aurora was involved in your last crash.",
                CrashAttribution.noticeMessage(CrashQuarantine.pendingNotice()));

        // Shared UI/render code only.
        CrashQuarantine.resetForTests();
        Throwable sharedOnly = syntheticCrash(
                new NullPointerException("ui"),
                new StackTraceElement("com.aurora.client.ui.util.RenderUtil", "drawRoundedRectAA", "RenderUtil.java", 50),
                new StackTraceElement("com.aurora.client.screen.AuroraScreen", "extractRenderState", "AuroraScreen.java", 400)
        );
        CrashAttribution.Result r2 = CrashAttribution.analyze(sharedOnly);
        assertTrue(r2.involved());
        assertFalse(r2.pinned(), "shared UI/render code must never blame a feature");

        CrashQuarantine.recordCrash(r2, null);
        assertFalse(CrashQuarantine.anyQuarantined());
        assertNotNull(CrashQuarantine.pendingNotice());
    }

    @Test
    void quarantinePersistsOutsideProfilesSurvivesProfileSwitchesAndRestoresOnUnquarantine() throws Exception {
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();

        // Player enables Better Hitreg in both default and PvP profiles.
        AuroraConfig.get().hitregEnabled = true;
        assertTrue(AuroraConfig.saveBlocking());
        pm.saveCurrentBlocking();
        assertTrue(pm.create("PvP"));
        assertTrue(pm.flushPending(5000));

        // Crash attributed to Better Hitreg.
        MixinHealth.noteHandler("net.minecraft.client.player.LocalPlayer",
                "handler$zba000$aurora$attack", "hitreg.AttackMixin");
        Throwable crash = syntheticCrash(
                new NullPointerException("hitreg"),
                new StackTraceElement("net.minecraft.client.player.LocalPlayer",
                        "handler$zba000$aurora$attack", "LocalPlayer.java", 100)
        );
        CrashQuarantine.recordCrash(CrashAttribution.analyze(crash), tempDir.resolve("crash-reports/crash-hitreg.txt"));
        assertTrue(Files.exists(CrashQuarantine.statePath()), "crash state must be written synchronously");

        // Next launch: reload config, quarantine, and profile manager.
        CrashQuarantine.resetForTests();
        FeatureHealth.resetForTests();
        AuroraConfig.load();
        CrashQuarantine.load();
        FeatureHealth.enforce(AuroraConfig.get());
        pm.load();

        assertTrue(CrashQuarantine.isQuarantined("better_hitreg"));
        assertFalse(AuroraConfig.get().hitregEnabled, "quarantined feature must be held off in live config");
        assertEquals("Turned off after a crash", FeatureHealth.headlineFor("better_hitreg"));
        assertTrue(FeatureHealth.noteFor("better_hitreg").contains("NullPointerException in the hit-timing hook"));

        // Saved aurora.json and profiles still preserve the player's own preference (true).
        assertTrue(AuroraConfig.saveBlocking());
        var savedJson = JsonParser.parseString(Files.readString(tempDir.resolve("aurora.json"))).getAsJsonObject();
        assertTrue(savedJson.get("hitregEnabled").getAsBoolean(), "quarantine must not overwrite player's aurora.json");
        pm.saveCurrentBlocking();
        var savedProfile = JsonParser.parseString(Files.readString(tempDir.resolve("profiles/default.json"))).getAsJsonObject();
        assertTrue(savedProfile.getAsJsonObject("fields").get("hitregEnabled").getAsBoolean(),
                "quarantine must not overwrite profile preference");

        // Switching profiles must NOT re-enable the quarantined feature (Q20).
        assertTrue(pm.switchTo("PvP"));
        assertFalse(AuroraConfig.get().hitregEnabled, "switching profiles must keep quarantined feature off");

        // Dismissing the title-screen notice keeps the feature quarantined.
        CrashQuarantine.dismissNotice();
        assertTrue(CrashQuarantine.flushPending(5000));
        assertNull(CrashQuarantine.pendingNotice());
        assertTrue(CrashQuarantine.isQuarantined("better_hitreg"));
        assertFalse(AuroraConfig.get().hitregEnabled);

        // Turning it back on lifts quarantine and restores the player's saved setting immediately.
        assertTrue(CrashQuarantine.unquarantine("better_hitreg", AuroraConfig.get()));
        assertTrue(CrashQuarantine.flushPending(5000));
        assertFalse(CrashQuarantine.isQuarantined("better_hitreg"));
        assertTrue(AuroraConfig.get().hitregEnabled, "player's original preference is restored on unquarantine");
        assertNull(FeatureHealth.headlineFor("better_hitreg"));
        assertFalse(Files.exists(CrashQuarantine.statePath()), "empty crash state file is cleaned up");
    }
}
