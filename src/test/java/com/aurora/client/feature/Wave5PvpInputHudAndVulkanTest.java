package com.aurora.client.feature;

import com.aurora.client.SourceTree;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.KeybindCatalog;
import com.aurora.client.feature.SprintToggleMemory.Step;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Behavioral and source-contract regressions for Wave 5:
 * PvP input responsiveness, Sprint toggle screen-close recovery, active-feature
 * combo gating, Vulkan/26.2 world rendering & trim parity, thread safety, and
 * HUD visual/allocation fixes.
 */
class Wave5PvpInputHudAndVulkanTest {

    @Test
    void disabledFeaturesAreOmittedFromActiveComboCatalog() {
        AuroraConfig cfg = new AuroraConfig();
        cfg.mediaControlsEnabled = false;
        cfg.memoryEnabled = false;
        cfg.pulsarEnabled = false;
        cfg.zoomEnabled = false;
        cfg.freeLookEnabled = false;

        assertFalse(KeybindCatalog.isActive("key.aurora.media_next", cfg));
        assertFalse(KeybindCatalog.isActive("key.aurora.media_prev", cfg));
        assertFalse(KeybindCatalog.isActive("key.aurora.media_play_pause", cfg));
        assertFalse(KeybindCatalog.isActive("key.aurora.memory_clip", cfg));
        assertFalse(KeybindCatalog.isActive("key.aurora.pulsar", cfg));
        assertFalse(KeybindCatalog.isActive("key.aurora.zoom", cfg));
        assertFalse(KeybindCatalog.isActive("key.aurora.free_look", cfg));

        // Global toggle/UI bindings stay active even when their feature is off.
        assertTrue(KeybindCatalog.isActive("key.aurora.hud_editor", cfg));
        assertTrue(KeybindCatalog.isActive("key.aurora.hitbox_toggle", cfg));
        assertTrue(KeybindCatalog.isActive("key.aurora.minimap_toggle", cfg));

        cfg.mediaControlsEnabled = true;
        assertTrue(KeybindCatalog.isActive("key.aurora.media_next", cfg));
    }

    @Test
    void sprintToggleRestoresMouseBoundSprintAfterClosingScreen() {
        SprintToggleMemory memory = new SprintToggleMemory();
        Object player = new Object();

        // Player turns sprint toggle ON in-world.
        assertEquals(Step.IDLE, memory.tick(player, true, false, true, false, false, false));
        assertEquals(Step.REMEMBER_ON, memory.tick(player, true, false, true, false, true, false));
        assertEquals(Step.IDLE, memory.tick(player, true, false, true, false, true, true));

        // Player opens inventory (screen releases every key).
        assertEquals(Step.IDLE, memory.tick(player, true, true, true, false, false, true));

        // Player closes inventory: a mouse-bound sprint key stays false in vanilla -> must RESTORE, not REMEMBER_OFF.
        assertEquals(Step.RESTORE, memory.tick(player, true, false, true, false, false, true));

        // Once restored, explicitly toggling sprint OFF in-world still remembers OFF.
        assertEquals(Step.IDLE, memory.tick(player, true, false, true, false, true, true));
        assertEquals(Step.REMEMBER_OFF, memory.tick(player, true, false, true, false, false, true));
    }

    @Test
    void inputResponsivenessAndDecoupledAimFixesAreWired() {
        String freeLook = SourceTree.read("feature/impl/FreeLookFeature.java");
        assertTrue(freeLook.contains("float scale = 0.15f * auroraMult;"),
                "FreeLook must not double-multiply vanilla sensitivity");
        assertTrue(freeLook.contains("public static void syncHoldState(Minecraft client)"),
                "FreeLook must support frame-rate hold synchronization");

        String zoom = SourceTree.read("feature/impl/ZoomFeature.java");
        assertTrue(zoom.contains("Math.cbrt(divisor)"),
                "Zoom sensitivity must invert vanilla's cubic curve against live FOV divisor");
        assertTrue(zoom.contains("public static void syncHoldState(Minecraft client)"),
                "Zoom must support frame-rate hold synchronization");

        String renderMixin = SourceTree.read("mixin/MinecraftClientRenderMixin.java");
        assertTrue(renderMixin.contains("self.isWindowActive()"));
        assertTrue(renderMixin.contains("self.options.smoothCamera"));
        assertTrue(renderMixin.contains("self.getFramerateLimitTracker().onInputReceived()"));
        assertTrue(renderMixin.contains("self.player.isScoping()"));
        assertTrue(renderMixin.contains("self.options.invertMouseX().get()"));
    }

    @Test
    void vulkanWorldPostEffectAndSdfShadersAreHazardFreeAcrossAllLines() throws IOException {
        for (String line : List.of("26.1", "26.2", "26.3", "26.4")) {
            Path adapter = Path.of("adapters/minecraft-" + line + "/src/client");

            String post = Files.readString(adapter.resolve("java/com/aurora/client/render/WorldPostEffectRenderer.java"))
                    .replace("\r\n", "\n");
            assertTrue(post.contains("runPass(0, main.getColorTextureView(), main.getColorTextureView(), viewA, 0.0f, 1.0f);"),
                    line + ": Pass 0 must not bind viewA as both HistoryTexture and output attachment");
            assertTrue(post.contains("uniformRing = new GpuBuffer[RING_FRAMES][4]"),
                    line + ": blur and post-hand saturation need separate persistent uniform slots");
            assertTrue(post.contains("scratch = historyValid && useAAsHistory ? viewB : viewA"),
                    line + ": post-hand saturation must preserve the active history");

            String sdfVsh = Files.readString(adapter.resolve("resources/assets/aurora/shaders/core/sdf_lines.vsh"))
                    .replace("\r\n", "\n");
            assertTrue(sdfVsh.contains("deltaLen > 1e-4"),
                    line + ": sdf_lines.vsh must guard zero-length screen delta against NaN");

            String sdfTypes = Files.readString(adapter.resolve("java/com/aurora/client/hud/SdfLineRenderTypes.java"))
                    .replace("\r\n", "\n");
            assertTrue(sdfTypes.contains("ShaderLoad.settled()"), line + ": gate SDF pipeline compile on ShaderLoad.settled()");
            assertTrue(sdfTypes.contains("public static void invalidate()"), line + ": invalidate SDF readiness on shader reload");

            String smoothFog = Files.readString(adapter.resolve("java/com/aurora/client/render/SmoothFogPipelines.java"))
                    .replace("\r\n", "\n");
            assertTrue(smoothFog.contains("GradientDitherPipelines.select(pipeline)"),
                    line + ": precompile combined Smoothed(Dithered) pipelines on shader reload");
        }
    }

    @Test
    void hitColorDecalTrimsAndWorldOverlayBatchingExistOn261And262() throws IOException {
        for (String line : List.of("26.1", "26.2")) {
            String trims = Files.readString(Path.of("adapters/minecraft-" + line
                    + "/src/client/java/com/aurora/client/util/HitColorTrimRenderTypes.java")).replace("\r\n", "\n");
            assertFalse(trims.contains("RenderPipelines.ARMOR_DECAL_CUTOUT_NO_CULL"),
                    line + ": must not use vanilla ARMOR_DECAL_CUTOUT_NO_CULL which defines NO_OVERLAY");
            assertTrue(trims.contains("DECAL_PIPELINE"), line + ": dedicated overlay-aware decal pipeline");
        }

        String wgb262 = Files.readString(Path.of(
                "adapters/minecraft-26.2/src/client/java/com/aurora/client/hud/WorldGeometryBuffers.java")).replace("\r\n", "\n");
        assertTrue(wgb262.contains("if (depth > 0 && --depth > 0) return;"));
        assertTrue(wgb262.contains("createRenderPass("), "26.2 must batch compatible draws into one RenderPass");

        String fbCache = Files.readString(Path.of(
                "adapters/minecraft-26.2/src/client/java/com/aurora/client/mixin/FrameBufferCacheMixin.java"));
        assertTrue(fbCache.contains("this.aurora$hit"));
        String vaoCache = Files.readString(Path.of(
                "adapters/minecraft-26.2/src/client/java/com/aurora/client/mixin/VertexArrayCacheSeparateMixin.java"));
        assertTrue(vaoCache.contains("if (!AuroraConfig.get().perfGlDispatch) return;"));
    }

    @Test
    void threadSafetyAndHudVisualFixesAreInPlace() {
        String joinMixin = SourceTree.read("mixin/ClientPlayNetworkHandlerWorldJoinMixin.java");
        assertTrue(joinMixin.contains("if (!net.minecraft.client.Minecraft.getInstance().isSameThread()) return;"));

        String healthMixin = SourceTree.read("mixin/PlayerHealthLabelMixin.java");
        assertTrue(healthMixin.contains("FULL_BRIGHT = 0xF000F0"));
        assertTrue(healthMixin.contains("FULL_BRIGHT,\n                state.distanceToCameraSq"));

        String tabMixin = SourceTree.read("mixin/PlayerListHudMixin.java");
        assertTrue(tabMixin.contains("aurora$highlightSelfBehindRow"));

        String armorAlertHud = SourceTree.read("hud/module/ArmorAlertHudModule.java");
        assertTrue(armorAlertHud.contains("cfg.armorAlertEnabled || cfg.toolDurabilityAlertEnabled"));

        String listenerMixin = SourceTree.read("mixin/SoundEngineListenerMixin.java");
        assertFalse(listenerMixin.contains("new ListenerTransform("),
                "SoundEngineListenerMixin must not allocate ListenerTransform per frame");

        String scheduler = SourceTree.read("hitreg/util/Scheduler.java");
        assertTrue(scheduler.contains("setDaemon(true)"));

        String packetProc = SourceTree.read("hitreg/util/PacketProcessor.java");
        assertTrue(packetProc.contains("volatile long dealtDamageTimestamp"));
    }
}
