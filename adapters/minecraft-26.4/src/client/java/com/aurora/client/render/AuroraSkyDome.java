package com.aurora.client.render;

import com.aurora.client.AuroraClient;
import com.aurora.client.ui.util.ShaderLoad;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.resources.Identifier;
import org.joml.Vector4f;

/**
 * Time-sliced 3-texture sky dome cache for Aurora Sky on Minecraft 26.4 (OpenGL and Vulkan).
 *
 * <p>Bakes vertical column slices of the upcoming keyframe outside the sky render pass, then
 * binds two completed keyframes to the native sky disc pass for a cheap crossfade draw.
 * Falls back cleanly to the direct analytic shader on any GPU/pipeline failure.
 */
public final class AuroraSkyDome {
    private AuroraSkyDome() {}

    private static final int SLOTS = 3;
    private static final int RING_FRAMES = 3;
    private static final int IDLE_RETIRE_FRAMES = 120;
    private static final int BAKE_PARAM_BYTES = 64; // 4 x vec4 std140
    private static final Supplier<String> BAKE_LABEL = () -> "Aurora sky dome bake";
    private static final Optional<org.joml.Vector4fc> CLEAR_BLACK = Optional.of(new Vector4f(0f, 0f, 0f, 1f));
    private static final Identifier BAKE_SHADER = Identifier.fromNamespaceAndPath("aurora", "core/borealis_bake");

    private static final BindGroupLayout BAKE_LAYOUT = BindGroupLayout.builder()
            .withUniform("BorealisBakeParams", UniformType.UNIFORM_BUFFER)
            .build();

    private static final RenderPipeline[] BAKE_PIPELINES = {
            bakePipeline(0), bakePipeline(1), bakePipeline(2)
    };

    private static RenderPipeline bakePipeline(int quality) {
        return RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("aurora", "pipeline/borealis_bake_" + quality))
                .withVertexShader(BAKE_SHADER)
                .withFragmentShader(BAKE_SHADER)
                .withShaderDefine("AURORA_QUALITY", quality)
                .withVertexBinding(0, DefaultVertexFormat.POSITION)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withBindGroupLayout(BAKE_LAYOUT)
                .withDepthStencilState(Optional.empty())
                .withColorTargetState(ColorTargetState.DEFAULT)
                .withCull(false)
                .build();
    }

    private static final AuroraSkyDomeSchedule schedule = new AuroraSkyDomeSchedule();
    private static final GpuTexture[] textures = new GpuTexture[SLOTS];
    private static final GpuTextureView[] views = new GpuTextureView[SLOTS];
    private static final boolean[] slotInitialized = new boolean[SLOTS];
    private static int allocW, allocH;

    private static final boolean[] bakeFailed = new boolean[3];
    private static GpuBuffer sliceQuad;
    private static final GpuBuffer[][] uniformRing = new GpuBuffer[RING_FRAMES][2];
    private static final ByteBuffer paramScratch = ByteBuffer.allocateDirect(BAKE_PARAM_BYTES).order(ByteOrder.nativeOrder());
    @SuppressWarnings("unchecked")
    private static final List<AutoCloseable>[] retiredRing = new List[RING_FRAMES];
    static {
        for (int i = 0; i < RING_FRAMES; i++) retiredRing[i] = new ArrayList<>();
    }
    private static int ringIndex;
    private static int idleFrames;
    private static boolean failed;
    private static boolean readyForDraw;
    private static int drawPrevSlot, drawCurrSlot, drawWidth, drawHeight;
    private static float drawBlend;
    private static GpuSampler drawSampler;

    public static void invalidate() {
        schedule.invalidate();
        readyForDraw = false;
        failed = false;
        bakeFailed[0] = bakeFailed[1] = bakeFailed[2] = false;
    }

    public static boolean ready() { return readyForDraw; }
    public static float blend() { return drawBlend; }
    public static int width() { return drawWidth; }
    public static int height() { return drawHeight; }

    public static void prepare(AuroraSky sky) {
        readyForDraw = false;
        if (!sky.active() || sky.glow() <= 0f) {
            if (allocW != 0 && !sky.active()) {
                retireTextures();
                schedule.invalidate();
            }
            return;
        }
        idleFrames = 0;
        if (failed || !ShaderLoad.settled()
                || com.aurora.client.health.MixinHealth.failed("MinecraftClientRenderMixin")
                || AuroraSkyPipeline.isDomeDrawFailed()) {
            if (allocW != 0 && AuroraSkyPipeline.isDomeDrawFailed()) {
                retireTextures();
                schedule.invalidate();
            }
            return;
        }
        try {
            int q = sky.qualityIndex();
            CompiledRenderPipeline pipeline = resolveBakePipeline(q);
            if (pipeline == null) return;

            GpuSampler sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            if (sampler == null) return;

            int width = AuroraSkyDomeSchedule.domeWidth(q);
            if (ensureResources(width, AuroraSkyDomeSchedule.DOME_HEIGHT)) {
                schedule.invalidate();
            }

            var plan = schedule.advance(sky.phase(), sky.glow(), q, sky.paletteIndex(),
                    sky.speed(), sky.pixelRad(), sky.skyVisible());
            if (!plan.valid) return;

            if (plan.bakeCount > 0) {
                CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
                runBake(encoder, pipeline, sky, plan.width, plan.height, 0, plan.bake0);
                if (plan.bakeCount > 1) {
                    runBake(encoder, pipeline, sky, plan.width, plan.height, 1, plan.bake1);
                }
            }

            drawPrevSlot = plan.prevSlot;
            drawCurrSlot = plan.currSlot;
            drawBlend = plan.blend;
            drawWidth = plan.width;
            drawHeight = plan.height;
            drawSampler = sampler;
            readyForDraw = views[drawPrevSlot] != null && !views[drawPrevSlot].isClosed()
                    && views[drawCurrSlot] != null && !views[drawCurrSlot].isClosed();
        } catch (RuntimeException | LinkageError t) {
            failed = true;
            readyForDraw = false;
            retireTextures();
            schedule.invalidate();
            AuroraClient.LOGGER.warn("Aurora Sky dome cache unavailable, using direct shader", t);
        }
    }

    private static CompiledRenderPipeline resolveBakePipeline(int quality) {
        if (bakeFailed[quality]) return null;
        CompiledRenderPipeline compiled = RenderSystem.getCompiledPipelineNullable(
                BAKE_PIPELINES[quality], RenderPassLayouts.COLOR_ONLY.subpass(0));
        if (compiled == null) {
            bakeFailed[quality] = true;
            AuroraClient.LOGGER.warn("Aurora Sky dome bake pipeline (quality {}) unavailable, using direct shader", quality);
        }
        return compiled;
    }

    public static void bind(RenderPass pass) {
        if (!readyForDraw || drawSampler == null) return;
        pass.setUniform("SkyDomeA", views[drawPrevSlot], drawSampler);
        pass.setUniform("SkyDomeB", views[drawCurrSlot], drawSampler);
    }

    /** Returns true if any dome texture/view had to be allocated or recreated. */
    private static boolean ensureResources(int width, int height) {
        var device = RenderSystem.getDevice();
        if (sliceQuad == null || sliceQuad.isClosed()) {
            ByteBuffer verts = ByteBuffer.allocateDirect(6 * 3 * 4).order(ByteOrder.nativeOrder());
            verts.putFloat(0f).putFloat(0f).putFloat(0f);
            verts.putFloat(1f).putFloat(0f).putFloat(0f);
            verts.putFloat(1f).putFloat(1f).putFloat(0f);
            verts.putFloat(0f).putFloat(0f).putFloat(0f);
            verts.putFloat(1f).putFloat(1f).putFloat(0f);
            verts.putFloat(0f).putFloat(1f).putFloat(0f).flip();
            sliceQuad = device.createBuffer(() -> "Aurora sky dome quad",
                    GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, verts);
        }
        boolean needAlloc = allocW != width || allocH != height;
        if (!needAlloc) {
            for (int i = 0; i < SLOTS; i++) {
                if (textures[i] == null || textures[i].isClosed() || views[i] == null || views[i].isClosed()) {
                    needAlloc = true;
                    break;
                }
            }
        }
        if (needAlloc) {
            retireTextures();
            int usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING;
            for (int i = 0; i < SLOTS; i++) {
                textures[i] = device.createTexture("aurora:sky_dome_" + i, usage,
                        GpuFormat.RGBA8_UNORM, width, height, 1, 1);
                views[i] = device.createTextureView(textures[i]);
            }
            allocW = width;
            allocH = height;
            return true;
        }
        return false;
    }

    private static void runBake(CommandEncoder encoder, CompiledRenderPipeline pipeline,
                                AuroraSky sky, int width, int height, int uboSlot,
                                AuroraSkyDomeSchedule.BakeJob job) {
        float ndcX0 = (job.colStart * 2.0f) / width - 1.0f;
        float ndcX1 = (job.colEnd * 2.0f) / width - 1.0f;
        GpuBuffer ubo = uniformFor(encoder, uboSlot, job.phase, sky.glow(), job.pixelRad, sky.qualityIndex(),
                sky.lowerR(), sky.lowerG(), sky.lowerB(),
                sky.upperR(), sky.upperG(), sky.upperB(),
                width, height, ndcX0, ndcX1);
        boolean needClear = !slotInitialized[job.slot];
        Optional<org.joml.Vector4fc> clear = needClear ? CLEAR_BLACK : Optional.empty();
        try (var pass = encoder.createRenderPass(BAKE_LABEL, RenderPassLayouts.COLOR_ONLY, views[job.slot], clear)) {
            pass.setPipeline(pipeline);
            pass.setVertexBuffer(0, sliceQuad.slice());
            pass.setUniform("BorealisBakeParams", ubo);
            pass.draw(6, 1, 0, 0);
        }
        slotInitialized[job.slot] = true;
    }

    private static GpuBuffer uniformFor(CommandEncoder encoder, int slot,
                                        float phase, float glow, float pixelRad, float quality,
                                        float lr, float lg, float lb, float ur, float ug, float ub,
                                        int width, int height, float ndcX0, float ndcX1) {
        GpuBuffer buf = uniformRing[ringIndex][slot];
        paramScratch.clear();
        paramScratch.putFloat(phase).putFloat(glow).putFloat(pixelRad).putFloat(quality);
        paramScratch.putFloat(lr).putFloat(lg).putFloat(lb).putFloat(0f);
        paramScratch.putFloat(ur).putFloat(ug).putFloat(ub).putFloat(0f);
        paramScratch.putFloat(width).putFloat(height).putFloat(ndcX0).putFloat(ndcX1);
        paramScratch.flip();
        if (buf == null || buf.isClosed()) {
            buf = RenderSystem.getDevice().createBuffer(() -> "Aurora sky bake params",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, paramScratch);
            uniformRing[ringIndex][slot] = buf;
            return buf;
        }
        encoder.writeToBuffer(buf.slice(), paramScratch);
        return buf;
    }

    private static void retireTextures() {
        List<AutoCloseable> slot = retiredRing[ringIndex];
        for (int i = 0; i < SLOTS; i++) {
            if (views[i] != null) slot.add(views[i]);
            if (textures[i] != null) slot.add(textures[i]);
            views[i] = null;
            textures[i] = null;
            slotInitialized[i] = false;
        }
        allocW = 0;
        allocH = 0;
    }

    public static void beginFrame() {
        ringIndex = (ringIndex + 1) % RING_FRAMES;
        List<AutoCloseable> slot = retiredRing[ringIndex];
        if (!slot.isEmpty()) {
            for (AutoCloseable r : slot) closeQuietly(r);
            slot.clear();
        }
        if (allocW != 0 && ++idleFrames >= IDLE_RETIRE_FRAMES) {
            retireTextures();
            schedule.invalidate();
            readyForDraw = false;
            idleFrames = 0;
        }
    }

    public static void shutdown() {
        readyForDraw = false;
        schedule.invalidate();
        retireTextures();
        List<AutoCloseable> slot = retiredRing[ringIndex];
        for (int f = 0; f < RING_FRAMES; f++) {
            for (int s = 0; s < 2; s++) {
                if (uniformRing[f][s] != null) slot.add(uniformRing[f][s]);
                uniformRing[f][s] = null;
            }
        }
        if (sliceQuad != null) slot.add(sliceQuad);
        sliceQuad = null;
        for (int f = 0; f < RING_FRAMES; f++) {
            for (AutoCloseable r : retiredRing[f]) closeQuietly(r);
            retiredRing[f].clear();
        }
        bakeFailed[0] = bakeFailed[1] = bakeFailed[2] = false;
        idleFrames = 0;
        failed = false;
    }

    private static void closeQuietly(AutoCloseable r) {
        try { r.close(); } catch (Exception ignored) {}
    }
}
