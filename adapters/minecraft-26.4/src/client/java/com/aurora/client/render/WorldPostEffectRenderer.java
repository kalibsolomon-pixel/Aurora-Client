package com.aurora.client.render;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.MotionBlurType;
import com.aurora.client.ui.util.ShaderLoad;
import com.aurora.client.util.PackTweaksMath;
import com.aurora.client.util.WorldPostFrame;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Fullscreen Blaze3D world post-processing for Visual Effects (motion blur and
 * colour saturation) on Minecraft 26.4 (OpenGL and native Vulkan).
 */
public final class WorldPostEffectRenderer {
    private WorldPostEffectRenderer() {}

    private static final int PARAM_BYTES = 16;
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("aurora", "pipeline/world_post"))
            .withVertexShader(Identifier.fromNamespaceAndPath("aurora", "core/world_post"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("aurora", "core/world_post"))
            .withVertexBinding(0, DefaultVertexFormat.POSITION)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withBindGroupLayout(BindGroupLayout.builder()
                    .withUniform("InputTexture", UniformType.COMBINED_IMAGE_SAMPLER)
                    .withUniform("HistoryTexture", UniformType.COMBINED_IMAGE_SAMPLER)
                    .withUniform("PostParams", UniformType.UNIFORM_BUFFER)
                    .build())
            .withDepthStencilState(Optional.empty())
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withCull(false)
            .build();

    private static final int RING_FRAMES = 3;
    @SuppressWarnings("unchecked")
    private static final List<AutoCloseable>[] retiredRing = new List[RING_FRAMES];
    static {
        for (int i = 0; i < RING_FRAMES; i++) retiredRing[i] = new ArrayList<>();
    }
    private static final ByteBuffer paramScratch = ByteBuffer.allocateDirect(PARAM_BYTES).order(ByteOrder.nativeOrder());
    // Separate lazy slots for blur (0/1) and optional saturation after hands (2/3).
    private static final GpuBuffer[][] uniformRing = new GpuBuffer[RING_FRAMES][4];
    private static final WorldPostFrame frame = new WorldPostFrame();
    private static int ringIndex;
    private static GpuBuffer triangle;
    private static GpuTexture texA, texB;
    private static GpuTextureView viewA, viewB;
    private static int texW, texH;
    private static boolean useAAsHistory = true;
    private static boolean historyValid = false;
    private static MotionBlurType lastBlurType;
    private static boolean lastBeforeHands;
    private static ClientLevel lastLevel;
    private static long lastFrameNanos;
    private static final com.aurora.client.util.CameraBlur cameraBlur = new com.aurora.client.util.CameraBlur();
    private static final java.util.function.Supplier<String> PASS_LABEL = () -> "Aurora world post";
    private static final boolean VULKAN_MOD = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("vulkanmod");
    private static Object cachedCopyDevice;
    private static boolean cachedNativeVulkan;
    private static boolean failed;
    private static boolean pipelineWarmed;

    public static void invalidatePipeline() {
        pipelineWarmed = false;
    }

    private static void precompileIfNeeded() {
        if (pipelineWarmed || failed || !ShaderLoad.settled()) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.visualEffectsEnabled || !PackTweaksMath.isPostEffectActive(cfg.motionBlurStrength, cfg.colorSaturation)) {
            return;
        }
        pipelineWarmed = true;
        try {
            RenderSystem.getCompiledPipelineNullable(PIPELINE, net.minecraft.client.renderer.RenderPassLayouts.COLOR_ONLY.subpass(0));
        } catch (Throwable t) {
            com.aurora.client.AuroraClient.LOGGER.warn("[PackTweaks] Could not precompile world effects. Will try on first use.", t);
        }
    }

    private static boolean isNativeVulkan() {
        var device = RenderSystem.getDevice();
        if (device != cachedCopyDevice) {
            cachedCopyDevice = device;
            cachedNativeVulkan = !VULKAN_MOD
                    && device != null
                    && "Vulkan".equals(device.getDeviceInfo().backendName());
        }
        return cachedNativeVulkan;
    }

    /**
     * Native Vulkan executes {@code copyTextureToTexture} as a direct {@code vkCmdCopyImage},
     * avoiding a second fullscreen fragment pass. On OpenGL, Blaze3D's implementation calls
     * {@code clearGlErrors()} and reattaches read/draw FBOs, which is slower than Pass 1.
     */
    private static boolean canCopyToMain(RenderTarget main) {
        if (!isNativeVulkan()) return false;
        GpuTexture dst = main.getColorTexture();
        return dst != null && !dst.isClosed()
                && texA != null && !texA.isClosed()
                && dst.getFormat() == texA.getFormat()
                && dst.getWidth(0) == texW && dst.getHeight(0) == texH
                && (dst.usage() & GpuTexture.USAGE_COPY_DST) != 0;
    }

    /** Drop world references immediately. Retire GPU resources only through the frame ring. */
    private static void clearWorld() {
        if (lastLevel == null && texA == null && texB == null) return;
        if (texA != null || texB != null) retireTextures();
        historyValid = false;
        lastFrameNanos = 0L;
        cameraBlur.reset();
        lastBlurType = null;
        lastLevel = null;
    }

    public static void applyBeforeHands() {
        apply(true);
    }

    public static void applyIfNeeded() {
        apply(false);
    }

    private static void apply(boolean beforeHands) {
        if (failed) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.visualEffectsEnabled || !PackTweaksMath.isPostEffectActive(cfg.motionBlurStrength, cfg.colorSaturation)) {
            clearWorld();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            clearWorld();
            return;
        }
        if (!ShaderLoad.settled()) return;
        RenderTarget main = NativeUi.mainTarget(mc);
        if (main == null || main.width <= 0 || main.height <= 0 || main.getColorTextureView() == null) return;

        float sat = (float) PackTweaksMath.clampSaturation(cfg.colorSaturation);
        var pass = frame.next(beforeHands, sat);
        if (pass == WorldPostFrame.Pass.SKIP) return;
        if (pass == WorldPostFrame.Pass.SATURATION_ONLY) {
            // Use the spare target so the next frame still sees the unsaturated, hand-free world.
            if (mc.level != lastLevel || texW != main.width || texH != main.height) return;
            try {
                GpuTextureView scratch = historyValid && useAAsHistory ? viewB : viewA;
                runPass(2, main.getColorTextureView(), main.getColorTextureView(), scratch, 0f, 1f);
                runPass(3, scratch, scratch, main.getColorTextureView(), 0f, sat);
            } catch (Throwable t) {
                disable(t);
            }
            return;
        }
        if (pass == WorldPostFrame.Pass.BLUR_ONLY) sat = 1f;

        long now = System.nanoTime();
        double dt = lastFrameNanos == 0L ? (1.0 / 60.0) : (now - lastFrameNanos) / 1_000_000_000.0;
        lastFrameNanos = now;

        MotionBlurType type = cfg.motionBlurType;
        if (mc.level != lastLevel || type != lastBlurType || beforeHands != lastBeforeHands
                || texW != main.width || texH != main.height) {
            lastBeforeHands = beforeHands;
            lastLevel = mc.level;
            lastBlurType = type;
            cameraBlur.reset();
            historyValid = false;
        }

        try {
            boolean blur = PackTweaksMath.clampMotionBlur(cfg.motionBlurStrength) > 0.001;
            boolean needHistory = blur && type.usesHistory();
            if (!blur) cameraBlur.reset();
            if (blur && type.usesCamera()) {
                var camera = NativeUi.mainCamera(mc);
                cameraBlur.update(camera.yRot(), camera.xRot(), camera.getFov(), dt, main.width, main.height, cfg.motionBlurStrength);
            }
            ensureResources(main.width, main.height, needHistory);

            if (!needHistory) {
                historyValid = false;
                if (sat == 1f && cameraBlur.u == 0 && cameraBlur.v == 0) return;
                // Pass 0 writes into viewA; bind main as dummy HistoryTexture (blend=0) to avoid Vulkan read/write hazard on viewA.
                runPass(0, main.getColorTextureView(), main.getColorTextureView(), viewA, 0.0f, 1.0f);
                if (sat == 1f && canCopyToMain(main)) {
                    RenderSystem.getDevice().createCommandEncoder()
                            .copyTextureToTexture(texA, main.getColorTexture(), 0, 0, 0, 0, 0, texW, texH);
                } else {
                    runPass(1, viewA, viewA, main.getColorTextureView(), 0.0f, sat);
                }
                return;
            }

            GpuTextureView histWrite = useAAsHistory ? viewB : viewA;
            // On the first frame after init/resize/world-change, bind main instead of an uninitialized Vulkan image.
            GpuTextureView histRead = historyValid ? (useAAsHistory ? viewA : viewB) : main.getColorTextureView();
            float weight = historyValid ? PackTweaksMath.motionBlurWeight(type, cfg.motionBlurStrength, dt) : 0f;
            // Frame Blend stores the raw frame and mixes only on presentation. Never sample main
            // while writing to it, even on the first frame when histRead is a dummy binding.
            boolean pair = historyValid && type == MotionBlurType.FRAME_BLEND;
            runPass(0, main.getColorTextureView(), histRead, histWrite, pair ? 0f : weight, 1f);
            runPass(1, histWrite, pair ? histRead : histWrite, main.getColorTextureView(), pair ? weight : 0f, sat);

            useAAsHistory = !useAAsHistory;
            historyValid = true;
        } catch (Throwable t) {
            disable(t);
        }
    }

    private static void disable(Throwable t) {
        failed = true;
        clearWorld();
        com.aurora.client.AuroraClient.LOGGER.warn("[PackTweaks] World post-effect shader unavailable; disabling for session", t);
    }

    private static void ensureResources(int width, int height, boolean needHistory) {
        var device = RenderSystem.getDevice();
        if (triangle == null) {
            ByteBuffer vertices = ByteBuffer.allocateDirect(36).order(ByteOrder.nativeOrder());
            vertices.putFloat(-1).putFloat(-1).putFloat(0);
            vertices.putFloat(3).putFloat(-1).putFloat(0);
            vertices.putFloat(-1).putFloat(3).putFloat(0).flip();
            triangle = device.createBuffer(() -> "Aurora world post triangle",
                    GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, vertices);
        }
        int usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_SRC;
        if (texA == null || texW != width || texH != height || texA.isClosed()) {
            retireTextures();
            texA = device.createTexture("aurora:world_post_a", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            viewA = device.createTextureView(texA);
            texW = width;
            texH = height;
            historyValid = false;
        }
        if (needHistory) {
            if (texB == null || texB.isClosed()) {
                texB = device.createTexture("aurora:world_post_b", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
                viewB = device.createTextureView(texB);
                historyValid = false;
            }
        } else if (texB != null || viewB != null) {
            List<AutoCloseable> slot = retiredRing[ringIndex];
            if (viewB != null) slot.add(viewB);
            if (texB != null) slot.add(texB);
            viewB = null;
            texB = null;
        }
    }

    private static GpuBuffer uniformFor(com.mojang.renderpearl.api.commands.CommandEncoder encoder,
                                        int slot, float blend, float saturation) {
        GpuBuffer buf = uniformRing[ringIndex][slot];
        paramScratch.clear();
        paramScratch.putFloat(blend).putFloat(saturation)
                .putFloat(slot == 0 ? cameraBlur.u : 0f).putFloat(slot == 0 ? cameraBlur.v : 0f).flip();
        if (buf == null || buf.isClosed()) {
            buf = RenderSystem.getDevice().createBuffer(() -> "Aurora world post params",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, paramScratch);
            uniformRing[ringIndex][slot] = buf;
            return buf;
        }
        encoder.writeToBuffer(buf.slice(), paramScratch);
        return buf;
    }

    private static void runPass(int slot, GpuTextureView input, GpuTextureView history, GpuTextureView output,
                                float blend, float saturation) {
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        GpuBuffer uniform = uniformFor(encoder, slot, blend, saturation);
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        try (var pass = encoder.createRenderPass(
                PASS_LABEL, net.minecraft.client.renderer.RenderPassLayouts.COLOR_ONLY, output, Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE, pass.activeSubpass()));
            pass.setVertexBuffer(0, triangle.slice());
            pass.setUniform("PostParams", uniform);
            pass.setUniform("InputTexture", input, sampler);
            pass.setUniform("HistoryTexture", history, sampler);
            pass.draw(3, 1, 0, 0);
        }
    }

    private static void retireTextures() {
        List<AutoCloseable> slot = retiredRing[ringIndex];
        if (viewA != null) slot.add(viewA);
        if (texA != null) slot.add(texA);
        if (viewB != null) slot.add(viewB);
        if (texB != null) slot.add(texB);
        viewA = null;
        texA = null;
        viewB = null;
        texB = null;
        texW = 0;
        texH = 0;
    }

    public static void beginFrame() {
        frame.beginFrame();
        ringIndex = (ringIndex + 1) % RING_FRAMES;
        List<AutoCloseable> slot = retiredRing[ringIndex];
        if (!slot.isEmpty()) {
            for (AutoCloseable r : slot) closeQuietly(r);
            slot.clear();
        }
        if (!pipelineWarmed) precompileIfNeeded();
    }

    public static void shutdown() {
        clearWorld();
        List<AutoCloseable> slot = retiredRing[ringIndex];
        for (int f = 0; f < RING_FRAMES; f++) {
            for (int s = 0; s < uniformRing[f].length; s++) {
                if (uniformRing[f][s] != null) slot.add(uniformRing[f][s]);
                uniformRing[f][s] = null;
            }
        }
        if (triangle != null) slot.add(triangle);
        triangle = null;
        for (int f = 0; f < RING_FRAMES; f++) {
            for (AutoCloseable r : retiredRing[f]) closeQuietly(r);
            retiredRing[f].clear();
        }
        pipelineWarmed = false;
        cachedCopyDevice = null;
        cachedNativeVulkan = false;
    }

    private static void closeQuietly(AutoCloseable r) {
        try { r.close(); } catch (Exception ignored) {}
    }
}
