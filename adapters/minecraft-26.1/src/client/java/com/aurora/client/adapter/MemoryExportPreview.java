package com.aurora.client.adapter;

import com.aurora.client.AuroraClient;
import com.aurora.client.memory.MemoryExportPlan;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.WindowRenderState;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/**
 * Window-sized letterboxed preview target for Memory video export on Minecraft 26.1.2.
 */
public final class MemoryExportPreview {
    private static final int BLACK_ARGB = 0xFF000000;
    private static final Vector4f WHITE = new Vector4f(1f, 1f, 1f, 1f);
    private static final Vector3f ZERO = new Vector3f(0f, 0f, 0f);
    private static final Matrix4f IDENTITY = new Matrix4f();

    private static MainTarget previewTarget;
    private static RenderTarget presenting;
    private static Projection projection;
    private static ProjectionMatrixBuffer projectionBuffer;
    private static GpuBuffer quadBuffer;
    private static int quadX, quadY, quadW, quadH;
    private static final List<AutoCloseable> retired = new ArrayList<>();

    private MemoryExportPreview() {}

    /** Maximum 2D texture dimension supported by the active GPU device. */
    public static int maxTextureSize() {
        try {
            return RenderSystem.getDevice().getMaxTextureSize();
        } catch (RuntimeException e) {
            return 4096;
        }
    }

    /** Clears 26.1.2's {@code WindowRenderState.isResized} once target size is synced. */
    public static void clearResizedFlag(WindowRenderState state) {
        if (state != null) state.isResized = false;
    }

    /** Non-null only while presenting the letterboxed preview to GUI and screen blit. */
    public static RenderTarget presentingTarget() {
        return presenting;
    }

    /** Restores normal {@code getMainRenderTarget()} lookup and drains retired GPU objects. */
    public static void endPresent() {
        presenting = null;
        drainRetired();
    }

    /**
     * Copies {@code source} (export-sized) aspect-preserving into a window-sized
     * preview target and redirects GUI rendering + screen blit to it for the
     * remainder of this frame.
     */
    public static void beginPreview(Minecraft mc, RenderTarget source, WindowRenderState windowState) {
        presenting = null;
        if (mc == null || source == null || windowState == null) return;
        int realW = mc.getWindow().getWidth();
        int realH = mc.getWindow().getHeight();
        if (realW <= 0 || realH <= 0) return;
        if (source.width == realW && source.height == realH) return;
        GpuTextureView colorView = source.getColorTextureView();
        if (colorView == null) return;

        try {
            if (previewTarget == null) {
                previewTarget = new MainTarget(realW, realH);
            } else if (previewTarget.width != realW || previewTarget.height != realH) {
                previewTarget.resize(realW, realH);
            }
            GpuDevice device = RenderSystem.getDevice();
            CommandEncoder encoder = device.createCommandEncoder();
            encoder.clearColorAndDepthTextures(previewTarget.getColorTexture(), BLACK_ARGB,
                    previewTarget.getDepthTexture(), 1.0);

            MemoryExportPlan.PreviewRect rect = MemoryExportPlan.previewRect(source.width, source.height, realW, realH);
            ensureQuad(device, rect);
            if (projection == null) projection = new Projection();
            if (projectionBuffer == null) projectionBuffer = new ProjectionMatrixBuffer("Aurora memory preview");
            projection.setupOrtho(-1000f, 1000f, (float) realW, (float) realH, false);
            RenderSystem.setProjectionMatrix(projectionBuffer.getBuffer(projection), ProjectionType.ORTHOGRAPHIC);

            GpuBufferSlice transform = RenderSystem.getDynamicUniforms()
                    .writeTransform(IDENTITY, WHITE, ZERO, IDENTITY);
            RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
            GpuBuffer indexBuf = indices.getBuffer(6);
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);

            try (RenderPass pass = encoder.createRenderPass(
                    () -> "Aurora memory export preview",
                    previewTarget.getColorTextureView(), OptionalInt.empty())) {
                pass.setPipeline(RenderPipelines.GUI_TEXTURED);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transform);
                pass.bindTexture("Sampler0", colorView, sampler);
                pass.setVertexBuffer(0, quadBuffer);
                pass.setIndexBuffer(indexBuf, indices.type());
                pass.drawIndexed(0, 0, 6, 1);
            }

            windowState.width = realW;
            windowState.height = realH;
            presenting = previewTarget;
        } catch (RuntimeException e) {
            presenting = null;
            AuroraClient.LOGGER.warn("Memory could not render its export preview", e);
        }
    }

    /** Releases all preview GPU resources (safe to call on frame boundary or shutdown). */
    public static void release() {
        presenting = null;
        drainRetired();
        if (previewTarget != null) {
            previewTarget.destroyBuffers();
            previewTarget = null;
        }
        if (quadBuffer != null) {
            quadBuffer.close();
            quadBuffer = null;
        }
        if (projectionBuffer != null) {
            projectionBuffer.close();
            projectionBuffer = null;
        }
        projection = null;
        quadX = quadY = quadW = quadH = 0;
    }

    private static void ensureQuad(GpuDevice device, MemoryExportPlan.PreviewRect r) {
        if (quadBuffer != null && !quadBuffer.isClosed()
                && quadX == r.x() && quadY == r.y() && quadW == r.width() && quadH == r.height()) {
            return;
        }
        if (quadBuffer != null) {
            retired.add(quadBuffer);
            quadBuffer = null;
        }
        float x0 = r.x();
        float y0 = r.y();
        float x1 = r.x() + r.width();
        float y1 = r.y() + r.height();
        ByteBuffer data = ByteBuffer.allocateDirect(4 * 24).order(ByteOrder.nativeOrder());
        putVertex(data, x0, y0, 0f, 0f);
        putVertex(data, x1, y0, 1f, 0f);
        putVertex(data, x1, y1, 1f, 1f);
        putVertex(data, x0, y1, 0f, 1f);
        data.flip();
        quadBuffer = device.createBuffer(() -> "Aurora memory export preview quad",
                GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, data);
        quadX = r.x();
        quadY = r.y();
        quadW = r.width();
        quadH = r.height();
    }

    private static void putVertex(ByteBuffer buf, float x, float y, float u, float v) {
        buf.putFloat(x).putFloat(y).putFloat(0f).putFloat(u).putFloat(v).putInt(0xFFFFFFFF);
    }

    private static void drainRetired() {
        if (retired.isEmpty()) return;
        for (AutoCloseable res : retired) {
            try { res.close(); } catch (Exception ignored) { }
        }
        retired.clear();
    }
}
