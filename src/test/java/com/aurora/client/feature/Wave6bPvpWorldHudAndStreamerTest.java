package com.aurora.client.feature;

import com.aurora.client.SourceTree;
import com.aurora.client.util.StreamerPrivacy;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regressions for Wave 6B:
 * - Hitboxes use interpolated head view angles, render EnderDragon sub-parts, and skip recording when hitboxEnabled is off.
 * - Streamer Mode masks chat dynamically without mutating allMessages, caches Tab/nametag components, and suppresses chat heads.
 * - Memory replays isolate LocalTime/LocalWeather/Crosshair and share the unified WorldGeometryBuffers pass.
 * - AlertManager resets startMs on queue promotion; Lava/Underwater clarity scale skyEnd and cloudEnd.
 * - Scoreboard, ToggleSprint/Sneak, Armor, ArmorAlert, Waypoints, Keystrokes, TotemPop, Memory HUDs, HeldItemTweaks,
 *   HandMotionMixin, ShieldStatus, EntityOcclusion, GlintColor, Pipeline KEEP caches, and WorldPostEffectRenderer fixes.
 */
class Wave6bPvpWorldHudAndStreamerTest {

    @Test
    void streamerSessionGenerationAdvancesOnReset() {
        int before = StreamerPrivacy.sessionGeneration();
        StreamerPrivacy.resetSession();
        assertTrue(StreamerPrivacy.sessionGeneration() > before);
    }

    @Test
    void hitboxesUseViewAnglesSubEntitiesAndConfigGate() {
        String hitbox = SourceTree.read("hud/HitboxRenderer.java");
        assertTrue(hitbox.contains("e.getViewYRot(tickDelta)"), "look vector must use interpolated head yaw");
        assertTrue(hitbox.contains("e.getViewXRot(tickDelta)"), "look vector must use interpolated view pitch");
        assertTrue(hitbox.contains("dragon.getSubEntities()"), "EnderDragon sub-part hitboxes must render");

        String visible = SourceTree.read("hud/HitboxVisibleEntities.java");
        assertTrue(visible.contains("if (!cfg.hitboxEnabled)"), "target-only hitbox must skip visible-entity recording");
    }

    @Test
    void streamerModeMasksChatDynamicallyAndCachesTabLookups() {
        String chatMixin = SourceTree.read("mixin/StreamerChatMixin.java");
        assertFalse(chatMixin.contains("@ModifyVariable"), "incoming chat must not be destructively mutated");
        assertFalse(chatMixin.contains("aurora$rewrapping"), "addMessageToDisplayQueue must mask both new and refreshed lines");
        assertTrue(chatMixin.contains("if (!StreamerMode.isActive()) return message;"));

        String tabMixin = SourceTree.read("mixin/StreamerTabNameMixin.java");
        assertTrue(tabMixin.contains("StreamerMode.redactOwnTabName(orig)"));
        assertTrue(tabMixin.contains("StreamerMode.cachedOpponentComponent(id)"));

        String suite = SourceTree.read("chat/ChatSuite.java");
        assertTrue(suite.contains("StreamerMode.hideOwnSkin()"));
    }

    @Test
    void memoryReplayIsolationAndUnifiedWorldOverlayAreWired() throws IOException {
        for (String line : List.of("26.1", "26.2", "26.3", "26.4")) {
            String localTime = Files.readString(Path.of("adapters/minecraft-" + line
                    + "/src/client/java/com/aurora/client/mixin/LocalTimeMixin.java")).replace("\r\n", "\n");
            assertTrue(localTime.contains("MemoryViewer.watching()"), line + ": LocalTimeMixin must yield to MemoryViewer");
        }
        String weather = SourceTree.read("mixin/LocalWeatherMixin.java");
        assertTrue(weather.contains("MemoryViewer.watching()"));

        String crosshair = SourceTree.read("hud/CrosshairRenderer.java");
        assertTrue(crosshair.contains("MemoryExport.interfaceExport()"));

        String viewer = SourceTree.read("memory/MemoryViewer.java");
        assertFalse(viewer.contains("NativeUi.registerWorldOverlay(MemoryPathPreview::render)"),
                "MemoryPathPreview must share AuroraClient's unified world overlay callback");

        String client = SourceTree.read("AuroraClient.java");
        assertTrue(client.contains("MemoryPathPreview.render(ctx)"));
        assertTrue(client.contains("invalidateTickCache()"));
    }

    @Test
    void alertPromotionClarityHandsAndHudFixesAreWired() throws IOException {
        String alert = SourceTree.read("hud/AlertManager.java");
        assertTrue(alert.contains("next.startMs = System.currentTimeMillis();"));

        String lava = SourceTree.read("mixin/LavaClarityMixin.java");
        assertTrue(lava.contains("data.skyEnd") && lava.contains("data.cloudEnd"));

        String water = SourceTree.read("mixin/UnderwaterClarityMixin.java");
        assertTrue(water.contains("data.skyEnd") && water.contains("data.cloudEnd"));

        String scoreboard = SourceTree.read("hud/module/ScoreboardModule.java");
        assertTrue(scoreboard.contains("HudTextPainter.draw("));
        assertTrue(scoreboard.contains("renderedStyleKey"));
        assertTrue(scoreboard.contains("int displayRows = rows > 0 ? rows : SAMPLE_NAMES.length;"));

        String held = SourceTree.read("feature/impl/HeldItemTweaks.java");
        assertTrue(held.contains("HumanoidArm arm = (mainArm != null)"));

        for (String line : List.of("26.1", "26.2", "26.3", "26.4")) {
            String handMotion = Files.readString(Path.of("adapters/minecraft-" + line
                    + "/src/client/java/com/aurora/client/mixin/HandMotionMixin.java")).replace("\r\n", "\n");
            assertTrue(handMotion.contains("AnimationCurves.applySwing(attack)"), line + ": block-hit swing must use curve");
        }

        String toggle = SourceTree.read("hud/module/ToggleSprintSneakModule.java");
        assertFalse(toggle.contains("new CachedValue"), "ToggleSprintSneakModule must use exact state-keyed width");
        assertTrue(toggle.contains("public boolean showsNothing()"));

        String individual = SourceTree.read("hud/module/ToggleIndividualModule.java");
        assertFalse(individual.contains("new CachedValue"));

        String shield = SourceTree.read("feature/impl/ShieldStatusFeature.java");
        assertTrue(shield.contains("private static ItemStack shieldProbe;"));

        String armorAlert = SourceTree.read("hud/module/ArmorAlertHudModule.java");
        assertTrue(armorAlert.contains("public boolean showsNothing()"));

        String armor = SourceTree.read("hud/module/ArmorModule.java");
        assertTrue(armor.contains("public boolean showsNothing()"));
        assertTrue(armor.contains("widthForSlot("));

        String wpRenderer = SourceTree.read("hud/WaypointRenderer.java");
        assertTrue(wpRenderer.contains("Objects.equals(w.id, destination)"));
        assertTrue(wpRenderer.contains("mc.debugEntries.isOverlayVisible()"));

        String wpFeature = SourceTree.read("feature/impl/WaypointFeature.java");
        assertTrue(wpFeature.contains("if (p == null || client.level == null || scope == null)"));

        String keystrokes = SourceTree.read("hud/module/KeystrokesModule.java");
        assertTrue(keystrokes.contains("drawKey(ctx, font, x + side + GAP, cy, WIDTH - side - GAP, CELL, SLOT_SPRINT"));
        assertTrue(keystrokes.contains("extraKeysFingerprint("));

        String occlusion = SourceTree.read("performance/EntityOcclusion.java");
        assertTrue(occlusion.contains("linkerLevel = null;"));

        String glint = SourceTree.read("util/GlintColor.java");
        assertTrue(glint.contains("if (enabled == 0 && lastEnabled == 0)"));
    }

    @Test
    void pipelinesCacheKeepAndWorldPostUsesThreeFrameRetirementOnEveryLine() throws IOException {
        for (String line : List.of("26.1", "26.2", "26.3", "26.4")) {
            Path adapter = Path.of("adapters/minecraft-" + line + "/src/client/java/com/aurora/client/render");
            String dither = Files.readString(adapter.resolve("GradientDitherPipelines.java")).replace("\r\n", "\n");
            assertTrue(dither.contains("if (twin == KEEP) {\n            lastIn = pipeline;\n            lastOut = pipeline;\n        }"), line);

            String fog = Files.readString(adapter.resolve("SmoothFogPipelines.java")).replace("\r\n", "\n");
            assertTrue(fog.contains("if (twin == KEEP) {\n            lastIn = pipeline;\n            lastOut = pipeline;\n        }"), line);

            String post = Files.readString(adapter.resolve("WorldPostEffectRenderer.java")).replace("\r\n", "\n");
            assertTrue(post.contains("retiredRing = new List[RING_FRAMES]"), line + ": 3-frame retirement ring");
            assertTrue(post.contains("historyValid ? (useAAsHistory ? viewA : viewB) : main.getColorTextureView()"),
                    line + ": avoid reading uninitialized history target on frame 1");
        }
    }
}
