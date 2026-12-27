package com.aurora.client.ui.render.blur;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.resources.Identifier;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Glass through Blaze3D's device/command API. No GL ids, context, pixel-store,
 * native shader compiler or synchronous CPU readback. The Gaussian, straight
 * alpha, single-opacity and lighting contracts match BlurPanelRenderer.
 *
 * <p>Intermediate blur targets are shared sequentially across all panels in a frame
 * without TextureManager registration; final result targets are pooled by size across
 * frames; uniforms stream into a persistent 3-frame ring buffer via writeToBuffer so
 * animating/scrolling panels never allocate GPU textures or uniform buffers per frame.
 */
final class PortableBlurRenderer {
    private PortableBlurRenderer() {}
    private static final int PARAM_FLOATS = 24;
    private static final int PARAM_BYTES = PARAM_FLOATS * 4;
    private static final int RING_FRAMES = 3;
    private static final int INITIAL_RING_SLOTS = 64 * 5 + 4;
    private static final int SCRATCH_CAP = 4;
    private static final int RESULT_POOL_CAP = 128;
    private static final long IDLE_RESULT_FRAMES = 180L;

    private static final RenderPipeline COPY = pipeline("glass_copy");
    private static final RenderPipeline BLUR = pipeline("glass_blur");
    private static final RenderPipeline COMPOSITE = pipeline("glass_composite");
    private static final RenderPipeline PATTERN = pipeline("glass_pattern");

    @SuppressWarnings("unchecked")
    private static final List<AutoCloseable>[] retiredRing = new List[RING_FRAMES];
    @SuppressWarnings("unchecked")
    private static final List<ResultTarget>[] inFlightResults = new List[RING_FRAMES];
    static {
        for (int i = 0; i < RING_FRAMES; i++) {
            retiredRing[i] = new ArrayList<>();
            inFlightResults[i] = new ArrayList<>();
        }
    }
    private static List<AutoCloseable> retired = retiredRing[0];
    private static final ScratchPool scratchHalf = new ScratchPool();
    private static final ScratchPool scratchA = new ScratchPool();
    private static final ScratchPool scratchB = new ScratchPool();
    private static final ScratchPool scratchC = new ScratchPool();
    private static final List<ResultTarget> freeResults = new ArrayList<>();
    private static List<ResultTarget> usedResults = inFlightResults[0];
    private static final List<PendingPanel> PENDING = new ArrayList<>();
    private static int pendingCount;
    private static long frameEpoch;

    private static final GpuBuffer[] uniformRing = new GpuBuffer[RING_FRAMES];
    private static final int[] ringCapacitySlots = new int[RING_FRAMES];
    private static final ByteBuffer uniformStaging = ByteBuffer.allocateDirect(PARAM_BYTES).order(ByteOrder.nativeOrder());
    private static int uniformStride;
    private static int ringIndex;
    private static int ringCursor;

    private static long sequence;
    private static GpuBuffer triangle;

    /** Precompiles one glass pipeline stage (0=copy, 1=blur, 2=composite) once after shaders settle. */
    static void warmPipeline(int index) {
        RenderPipeline p = switch (index) {
            case 0 -> COPY;
            case 1 -> BLUR;
            case 2 -> COMPOSITE;
            default -> null;
        };
        if (p == null) return;
        try {
            if (index == 0) ensureTriangle();
            RenderSystem.getCompiledPipelineNullable(p, net.minecraft.client.renderer.RenderPassLayouts.COLOR_ONLY.subpass(0));
        } catch (RuntimeException | LinkageError ignored) {}
    }

    /** True when at least one glass panel queued a deferred blur capture for this frame. */
    static boolean hasPending() { return pendingCount != 0; }

    /** Runs the queued passes; called after the world/panorama, before GUI rendering. */
    static void runPending() {
        try {
            if (pendingCount == 0) return;
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            for (int i = 0; i < pendingCount; i++) {
                PendingPanel p = PENDING.get(i);
                ScratchTarget half = scratchHalf.acquire(p.halfW, p.halfH);
                ScratchTarget a = scratchA.acquire(p.quarterW, p.quarterH);
                ScratchTarget b = scratchB.acquire(p.quarterW, p.quarterH);
                ScratchTarget c = scratchC.acquire(p.quarterW, p.quarterH);
                pass(encoder, COPY, p.sourceView, half.view, p.copyIn);
                pass(encoder, COPY, half.view, a.view, p.copyDown);
                pass(encoder, BLUR, a.view, b.view, p.blurX);
                pass(encoder, BLUR, b.view, c.view, p.blurY);
                pass(encoder, COMPOSITE, c.view, p.result.getTextureView(), p.composite);
                p.sourceView = null;
                p.result = null;
            }
        } finally {
            for (int i = 0; i < pendingCount; i++) {
                PendingPanel p = PENDING.get(i);
                p.sourceView = null;
                p.result = null;
            }
            pendingCount = 0;
        }
    }

    private static RenderPipeline pipeline(String name) {
        return RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("aurora", "pipeline/" + name))
                .withVertexShader(Identifier.fromNamespaceAndPath("aurora", "core/glass"))
                .withFragmentShader(Identifier.fromNamespaceAndPath("aurora", "core/" + name))
                .withVertexBinding(0, DefaultVertexFormat.POSITION)
                .withPrimitiveTopology(com.mojang.renderpearl.api.pipeline.PrimitiveTopology.TRIANGLES)
                .withBindGroupLayout(com.mojang.renderpearl.api.pipeline.BindGroupLayout.builder()
                        .withUniform("InputTexture", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("GlassParams", UniformType.UNIFORM_BUFFER).build())
                // No depth state means no depth test or write (as vanilla's GUI pipelines); no blend.
                .withDepthStencilState(Optional.empty())
                .withColorTargetState(ColorTargetState.DEFAULT)
                .withCull(false).build();
    }

    /** Retained slot handle for BlurPanelRenderer; textures/uniforms are pooled centrally. */
    static final class Output {}

    private static final class PendingPanel {
        final float[] copyIn = new float[PARAM_FLOATS];
        final float[] copyDown = new float[PARAM_FLOATS];
        final float[] blurX = new float[PARAM_FLOATS];
        final float[] blurY = new float[PARAM_FLOATS];
        final float[] composite = new float[PARAM_FLOATS];
        GpuTextureView sourceView;
        ResultTarget result;
        int halfW, halfH, quarterW, quarterH;
    }

    private static final class ScratchTarget {
        final int width, height;
        final GpuTexture texture;
        final GpuTextureView view;

        ScratchTarget(int width, int height) {
            this.width = width;
            this.height = height;
            var device = RenderSystem.getDevice();
            String label = "aurora:glass_scratch/" + (++sequence);
            texture = device.createTexture(label, GpuTexture.USAGE_RENDER_ATTACHMENT
                    | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_SRC,
                    GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            view = device.createTextureView(texture);
        }

        void release() {
            view.close();
            texture.close();
        }
    }

    private static final class ScratchPool {
        private final LinkedHashMap<Long, ScratchTarget> entries = new LinkedHashMap<>(8, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, ScratchTarget> eldest) {
                if (size() <= SCRATCH_CAP) return false;
                ScratchTarget old = eldest.getValue();
                retired.add(old::release);
                return true;
            }
        };

        ScratchTarget acquire(int width, int height) {
            long key = ((long) width << 32) | (height & 0xFFFFFFFFL);
            ScratchTarget existing = entries.get(key);
            if (existing != null && !existing.texture.isClosed()) return existing;
            if (existing != null) {
                entries.remove(key);
                retired.add(existing::release);
            }
            ScratchTarget fresh = new ScratchTarget(width, height);
            entries.put(key, fresh);
            return fresh;
        }

        void closeAll() {
            for (ScratchTarget t : entries.values()) t.release();
            entries.clear();
        }
    }

    private static final class ResultTarget {
        final TextureResources resources;
        GpuTextureView getTextureView() { return resources.textureView(); }
        GpuTexture getTexture() { return resources.texture(); }
        final Identifier id;
        final int width, height;
        long lastUsedEpoch;

        ResultTarget(int width, int height) {
            this.width = width;
            this.height = height;
            id = Identifier.fromNamespaceAndPath("aurora", "portable_glass/" + (++sequence));
            var device = RenderSystem.getDevice();
            var texture = device.createTexture(id.toString(), GpuTexture.USAGE_RENDER_ATTACHMENT
                    | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_SRC,
                    GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            var textureView = device.createTextureView(texture);
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            resources = new TextureResources(texture, textureView, sampler);
            Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(resources));
        }

        void release() {
            Minecraft.getInstance().getTextureManager().release(id);
            resources.close();
        }
    }

    private static ResultTarget acquireResult(int width, int height) {
        for (int i = freeResults.size() - 1; i >= 0; i--) {
            ResultTarget candidate = freeResults.get(i);
            if (candidate.width == width && candidate.height == height) {
                int last = freeResults.size() - 1;
                if (i != last) freeResults.set(i, freeResults.get(last));
                freeResults.remove(last);
                if (!candidate.getTexture().isClosed()) {
                    candidate.lastUsedEpoch = frameEpoch;
                    usedResults.add(candidate);
                    return candidate;
                }
                retired.add(candidate::release);
            }
        }
        if (freeResults.size() + usedResults.size() >= RESULT_POOL_CAP && !freeResults.isEmpty()) {
            int oldestIdx = 0;
            long oldestEpoch = freeResults.get(0).lastUsedEpoch;
            for (int i = 1; i < freeResults.size(); i++) {
                long ep = freeResults.get(i).lastUsedEpoch;
                if (ep < oldestEpoch) { oldestEpoch = ep; oldestIdx = i; }
            }
            ResultTarget victim = freeResults.remove(oldestIdx);
            retired.add(victim::release);
        }
        ResultTarget fresh = new ResultTarget(width, height);
        fresh.lastUsedEpoch = frameEpoch;
        usedResults.add(fresh);
        return fresh;
    }

    private static float nextBend, nextBand;

    /** The next {@link #render} call's refractive edge (device px); consumed by that call. */
    static void refraction(float bend, float band) {
        nextBend = bend;
        nextBand = band;
    }

    static boolean render(GuiGraphicsExtractor graphics, Output output, RenderTarget main,
                          int x, int y, int rx, int ry, int rw, int rh,
                          int width, int height, float scale, float radius, float corner,
                          BlurPanelRenderer.Lighting lighting, boolean unified,
                          BlurPanelRenderer.CaptureSource capture) {
        RenderSystem.assertOnRenderThread();
        ensureTriangle();
        int halfW = Math.max(4, Math.round(rw * .5f));
        int halfH = Math.max(4, Math.round(rh * .5f));
        int quarterW = Math.max(4, Math.round(rw * .25f));
        int quarterH = Math.max(4, Math.round(rh * .25f));
        ResultTarget result = acquireResult(width, height);

        PendingPanel p;
        if (pendingCount < PENDING.size()) {
            p = PENDING.get(pendingCount);
        } else {
            p = new PendingPanel();
            PENDING.add(p);
        }
        pendingCount++;
        p.sourceView = capture != null ? capture.textureView() : main.getColorTextureView();
        p.result = result;
        p.halfW = halfW;
        p.halfH = halfH;
        p.quarterW = quarterW;
        p.quarterH = quarterH;

        // Native OpenGL and Vulkan attachments store bottom-up (V=1 at screen top, V=0 at bottom)
        // while GuiGraphicsExtractor.blit samples V=0 at quad top and V=1 at quad bottom.
        zero(p.copyIn);
        rect(p.copyIn, rx / (float) main.width, 1f - (ry + rh) / (float) main.height,
                (rx + rw) / (float) main.width, 1f - ry / (float) main.height);
        p.copyIn[4] = com.aurora.client.ui.util.BoxDownsample.halfTexel(rw, halfW, main.width);
        p.copyIn[5] = com.aurora.client.ui.util.BoxDownsample.halfTexel(rh, halfH, main.height);

        zero(p.copyDown);
        rect(p.copyDown, 0, 0, 1, 1);
        p.copyDown[4] = com.aurora.client.ui.util.BoxDownsample.halfTexel(halfW, quarterW, halfW);
        p.copyDown[5] = com.aurora.client.ui.util.BoxDownsample.halfTexel(halfH, quarterH, halfH);

        float sigma = Math.max(.65f, radius * .25f / 2f);
        zero(p.blurX);
        p.blurX[4] = 1f / quarterW;
        p.blurX[6] = sigma;

        zero(p.blurY);
        p.blurY[5] = 1f / quarterH;
        p.blurY[6] = sigma;

        float[] params = p.composite;
        zero(params);
        rect(params, (x - rx) / (float) rw, 1f - (y - ry) / (float) rh,
                (x + width - rx) / (float) rw, 1f - (y + height - ry) / (float) rh);
        params[8] = width * .5f;
        params[9] = height * .5f;
        params[10] = Math.max(0, Math.min(corner * scale, Math.min(width, height) * .5f - 1));
        params[11] = Math.max(3, 2 * scale);
        params[12] = lighting == null ? 0 : lighting.edgeStrength;
        params[13] = lighting == null ? 0 : lighting.gradStrength;
        params[14] = lighting != null && lighting.depressed ? 1 : 0;
        params[15] = (float) com.aurora.client.theme.ThemeManager.current().backgroundOpacity();
        params[16] = unified ? 1.35f : 1;
        params[17] = unified ? .92f : 1;
        // Refractive edge (Filter.zw): largest bend and frame band in device px, set per panel.
        params[18] = nextBend;
        params[19] = nextBand;
        nextBend = 0; nextBand = 0;
        params[20] = BlurPanelRenderer.LIGHT_DIR_X;
        params[21] = BlurPanelRenderer.LIGHT_DIR_Y;

        graphics.pose().pushMatrix();
        graphics.pose().scale(1f / scale, 1f / scale);
        graphics.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, result.id,
                x, y, 0f, 0f,
                width, height,
                width, height, width, height, -1);
        graphics.pose().popMatrix();
        return true;
    }

    private static void ensureTriangle() {
        if (triangle != null) return;
        ByteBuffer vertices = ByteBuffer.allocateDirect(36).order(ByteOrder.nativeOrder());
        vertices.putFloat(-1).putFloat(-1).putFloat(0);
        vertices.putFloat(3).putFloat(-1).putFloat(0);
        vertices.putFloat(-1).putFloat(3).putFloat(0).flip();
        triangle = RenderSystem.getDevice().createBuffer(() -> "Aurora glass triangle",
                GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, vertices);
    }

    private static GpuBufferSlice writeUniform(CommandEncoder encoder, float[] params) {
        var device = RenderSystem.getDevice();
        if (uniformStride == 0) {
            int align = Math.max(16, device.getDeviceInfo().limits().minUniformOffsetAlignment());
            uniformStride = ((PARAM_BYTES + align - 1) / align) * align;
        }
        GpuBuffer ring = uniformRing[ringIndex];
        int needed = ringCursor + 1;
        if (ring == null || ring.isClosed() || ringCapacitySlots[ringIndex] < needed) {
            if (ring != null && !ring.isClosed()) retired.add(ring);
            int cap = Math.max(INITIAL_RING_SLOTS, ringCapacitySlots[ringIndex] * 2);
            while (cap < needed) cap *= 2;
            ring = device.createBuffer(() -> "Aurora glass uniforms",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) cap * uniformStride);
            uniformRing[ringIndex] = ring;
            ringCapacitySlots[ringIndex] = cap;
        }
        uniformStaging.clear();
        for (int i = 0; i < PARAM_FLOATS; i++) uniformStaging.putFloat(params[i]);
        uniformStaging.flip();
        GpuBufferSlice slice = ring.slice((long) ringCursor * uniformStride, PARAM_BYTES);
        ringCursor++;
        encoder.writeToBuffer(slice, uniformStaging);
        return slice;
    }

    static final class SyntheticBackdrop implements AutoCloseable {
        private ScratchTarget target;

        BlurPanelRenderer.CaptureSource render(int width, int height, float scale,
                                               boolean stripes, float slide, float detail) {
            ensureTriangle();
            float[] params = new float[PARAM_FLOATS];
            params[4] = slide; params[5] = detail;
            params[8] = width; params[9] = height;
            params[10] = scale; params[11] = stripes ? 1 : 0;
            if (target == null || target.width != width || target.height != height || target.texture.isClosed()) {
                if (target != null) retired.add(target::release);
                target = new ScratchTarget(width, height);
            }
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            pass(encoder, PATTERN, com.aurora.client.adapter.NativeUi.mainTarget(Minecraft.getInstance()).getColorTextureView(),
                    target.view, params);
            return new BlurPanelRenderer.CaptureSource(target.view, width, height);
        }

        @Override public void close() {
            if (target != null) {
                retired.add(target::release);
                target = null;
            }
        }
    }

    private static void zero(float[] params) {
        java.util.Arrays.fill(params, 0f);
    }

    private static void rect(float[] params, float x0, float y0, float x1, float y1) {
        params[0] = x0; params[1] = y0; params[2] = x1; params[3] = y1;
    }

    private static void pass(CommandEncoder encoder, RenderPipeline pipeline,
                             GpuTextureView input, GpuTextureView targetView, float[] params) {
        GpuBufferSlice uniform = writeUniform(encoder, params);
        try (var pass = encoder.createRenderPass(() -> "Aurora glass", net.minecraft.client.renderer.RenderPassLayouts.COLOR_ONLY, targetView, Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            pass.setVertexBuffer(0, triangle.slice());
            pass.setUniform("GlassParams", uniform);
            pass.setUniform("InputTexture", input, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.draw(3, 1, 0, 0);
        }
    }

    static void beginFrame() {
        for (int i = 0; i < pendingCount; i++) {
            PendingPanel p = PENDING.get(i);
            p.sourceView = null;
            p.result = null;
        }
        pendingCount = 0; // a frame extracted but never rendered
        frameEpoch++;
        ringIndex = (ringIndex + 1) % RING_FRAMES;
        ringCursor = 0;
        // Results used RING_FRAMES ago are safe to recycle across concurrent Vulkan frames.
        usedResults = inFlightResults[ringIndex];
        if (!usedResults.isEmpty()) {
            freeResults.addAll(usedResults);
            usedResults.clear();
        }
        // Drain resources retired RING_FRAMES ago before queuing new idle evictions into this slot.
        retired = retiredRing[ringIndex];
        if (!retired.isEmpty()) {
            for (int i = 0, n = retired.size(); i < n; i++) close(retired.get(i));
            retired.clear();
        }
        for (int i = freeResults.size() - 1; i >= 0; i--) {
            ResultTarget t = freeResults.get(i);
            if (frameEpoch - t.lastUsedEpoch > IDLE_RESULT_FRAMES) {
                int last = freeResults.size() - 1;
                if (i != last) freeResults.set(i, freeResults.get(last));
                freeResults.remove(last);
                retired.add(t::release);
            }
        }
    }

    static void shutdown() {
        for (int i = 0; i < RING_FRAMES; i++) beginFrame();
        scratchHalf.closeAll();
        scratchA.closeAll();
        scratchB.closeAll();
        scratchC.closeAll();
        for (ResultTarget t : freeResults) t.release();
        freeResults.clear();
        for (int i = 0; i < RING_FRAMES; i++) {
            for (ResultTarget t : inFlightResults[i]) t.release();
            inFlightResults[i].clear();
            for (AutoCloseable r : retiredRing[i]) close(r);
            retiredRing[i].clear();
        }
        for (int i = 0; i < RING_FRAMES; i++) {
            if (uniformRing[i] != null) uniformRing[i].close();
            uniformRing[i] = null;
            ringCapacitySlots[i] = 0;
        }
        uniformStride = 0;
        ringCursor = 0;
        PENDING.clear();
        if (triangle != null) triangle.close();
        triangle = null;
    }

    private static void close(AutoCloseable resource) {
        try { resource.close(); }
        catch (Exception error) { throw new IllegalStateException("Cannot retire glass resource", error); }
    }
}
