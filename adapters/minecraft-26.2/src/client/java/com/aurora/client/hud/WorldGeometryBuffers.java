package com.aurora.client.hud;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalDouble;

/** Immediate world overlays through 26.2's staged vertex and prepared render APIs. */
public final class WorldGeometryBuffers implements AutoCloseable {
    private static WorldGeometryBuffers instance;
    /**
     * Frames whose overlays are staged in rotation (2026-12-09). A {@link StagedVertexBuffer} pool hands
     * back a buffer only once the GPU has passed the frame that used it, and destroys its spare buffers
     * every frame, so with one instance a GPU running a frame behind finds nothing recycled and the
     * next draw creates a fresh buffer; creating and mapping it waits for the GPU (20-40 ms bursts with
     * Block Overlay on 26.3 OpenGL). Each instance here is recycled only at the head of the frame after
     * its own use, so its buffers have {@value #FRAMES} frames to come back before it draws again.
     */
    private static final int FRAMES = 3;
    private final StagedVertexBuffer[] ring = new StagedVertexBuffer[FRAMES];
    // The rotation normally returns the same backing buffer. A resize or a
    // still-busy buffer changes its identity, invalidating only this slot.
    private final GpuBufferSlice[] fullSlices = new GpuBufferSlice[FRAMES];
    private int slot;
    /** Whether {@link #ring}[{@link #slot}] staged anything this frame. */
    private boolean drew;
    private StagedVertexBuffer vertices;
    /**
     * This frame's batches in first-use order, in reused slots: a frame uses one to three
     * render types, so a scan beats a map that re-allocates its entries every frame.
     * {@code prepare()} still runs once per type per frame; it captures the current
     * model-view, scissor and textures.
     */
    private RenderType[] types = new RenderType[4];
    private PreparedRenderType[] prepared = new PreparedRenderType[4];
    private StagedVertexBuffer.Draw[] draws = new StagedVertexBuffer.Draw[4];
    private int used;
    private int depth;

    private WorldGeometryBuffers() {
        for (int i = 0; i < FRAMES; i++) ring[i] = new StagedVertexBuffer(() -> "Aurora world overlays", 65536);
        vertices = ring[0];
    }

    public static WorldGeometryBuffers begin(com.aurora.client.adapter.NativeWorld ctx) {
        if (instance == null) instance = new WorldGeometryBuffers();
        instance.depth++;
        return instance;
    }

    VertexConsumer getBuffer(RenderType type) {
        for (int i = 0; i < used; i++) {
            if (types[i] == type) return vertices.getVertexBuilder(draws[i]);
        }
        if (used == types.length) {
            types = Arrays.copyOf(types, used * 2);
            prepared = Arrays.copyOf(prepared, used * 2);
            draws = Arrays.copyOf(draws, used * 2);
        }
        PreparedRenderType ready = type.prepare();
        StagedVertexBuffer.Draw draw = vertices.appendDraw(type.format(), type.primitiveTopology(),
                type.sortOnUpload() ? RenderSystem.getProjectionType().vertexSorting() : null);
        types[used] = type;
        prepared[used] = ready;
        draws[used++] = draw;
        return vertices.getVertexBuilder(draw);
    }

    @Override public void close() {
        if (depth > 0 && --depth > 0) return;
        if (used == 0) return;
        drew = true;
        try {
            vertices.upload();
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            int i = 0;
            while (i < used) {
                var info = vertices.getExecuteInfo(draws[i]);
                if (info == null) { i++; continue; }
                PreparedRenderType first = prepared[i];
                RenderTarget rt = first.outputTarget().getRenderTarget();
                GpuTextureView color = RenderSystem.outputColorTextureOverride != null
                        ? RenderSystem.outputColorTextureOverride : rt.getColorTextureView();
                GpuTextureView depthTex = rt.useDepth
                        ? (RenderSystem.outputDepthTextureOverride != null
                                ? RenderSystem.outputDepthTextureOverride : rt.getDepthTextureView())
                        : null;
                boolean hasScissor = first.scissorState().enabled();
                try (RenderPass pass = encoder.createRenderPass(
                        () -> "Aurora world overlays", color, Optional.empty(), depthTex, OptionalDouble.empty())) {
                    RenderSystem.bindDefaultUniforms(pass);
                    if (hasScissor) {
                        var sc = first.scissorState();
                        pass.enableScissor(sc.x(), sc.y(), sc.width(), sc.height());
                    }
                    int j = i;
                    while (j < used) {
                        PreparedRenderType p = prepared[j];
                        if (j > i) {
                            if (hasScissor || p.scissorState().enabled()) break;
                            RenderTarget nextRt = p.outputTarget().getRenderTarget();
                            GpuTextureView nextColor = RenderSystem.outputColorTextureOverride != null
                                    ? RenderSystem.outputColorTextureOverride : nextRt.getColorTextureView();
                            GpuTextureView nextDepth = nextRt.useDepth
                                    ? (RenderSystem.outputDepthTextureOverride != null
                                            ? RenderSystem.outputDepthTextureOverride : nextRt.getDepthTextureView())
                                    : null;
                            if (nextColor != color || nextDepth != depthTex) break;
                        }
                        var drawInfo = (j == i) ? info : vertices.getExecuteInfo(draws[j]);
                        if (drawInfo != null) {
                            pass.setPipeline(p.pipeline());
                            pass.setUniform("DynamicTransforms", p.dynamicTransforms());
                            var buffer = drawInfo.vertexBuffer();
                            GpuBufferSlice slice = fullSlices[slot];
                            if (slice == null || slice.buffer() != buffer) {
                                fullSlices[slot] = slice = buffer.slice();
                            }
                            pass.setVertexBuffer(0, slice);
                            var textures = p.textures();
                            for (int k = 0; k < textures.size(); k++) {
                                PreparedRenderType.Texture tex = textures.get(k);
                                pass.bindTexture(tex.name(), tex.textureView(), tex.sampler());
                            }
                            pass.setIndexBuffer(drawInfo.indexBuffer(), drawInfo.indexType());
                            pass.drawIndexed(drawInfo.indexCount(), 1, drawInfo.firstIndex(), drawInfo.baseVertex(), 0);
                        }
                        j++;
                    }
                    i = j;
                }
            }
        } finally {
            vertices.endDraw();
            // Drop this frame's references; the slots themselves are kept.
            Arrays.fill(types, 0, used, null);
            Arrays.fill(prepared, 0, used, null);
            Arrays.fill(draws, 0, used, null);
            used = 0;
        }
    }

    /**
     * From the frame-head hook inside Aurora's timing bracket: recycles the instance the last frame
     * drew with and moves on to the next. An instance with nothing staged is left alone, so its
     * recycled buffers are not destroyed as spares.
     */
    public static boolean hasFrameEndWork() {
        WorldGeometryBuffers self = instance;
        return self != null && self.drew;
    }

    public static void frameEnd() {
        WorldGeometryBuffers self = instance;
        if (self == null || !self.drew) return;
        self.vertices.endFrame();
        self.drew = false;
        self.slot = (self.slot + 1) % FRAMES;
        self.vertices = self.ring[self.slot];
    }

    public static void shutdown() {
        if (instance != null) for (StagedVertexBuffer buffer : instance.ring) buffer.close();
        instance = null;
    }
}
