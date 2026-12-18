package com.aurora.client.adapter;

import com.aurora.client.AuroraClient;
import com.aurora.client.memory.MemoryExportPlan;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.state.WindowRenderState;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Window-sized letterboxed preview target for Memory video export on Minecraft 26.4.
 *
 * <p>When the export renders at a different size or aspect ratio than the real OS
 * window (e.g. 1080×1920 vertical or 4K from a 720p window), the world is captured
 * from the export-sized main target and then drawn scaled and centered into a
 * reusable window-sized {@link MainTarget}. The GUI (export progress bar) then
 * renders onto the preview target and the swapchain presents it 1:1 on both OpenGL
 * and native Vulkan.
 */
public final class MemoryExportPreview {
    private static final Vector4f BLACK = new Vector4f(0f, 0f, 0f, 1f);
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
            return RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSize();
        } catch (RuntimeException e) {
            return 4096;
        }
    }

    /** 26.4 checks target size mismatch directly in {@code GameRenderer.render}. */
    public static void clearResizedFlag(WindowRenderState state) { }

    /** Non-null only while presenting the letterboxed preview to GUI and swapchain. */
    public static RenderTarget presentingTarget() {
        return presenting;
    }

    /** Restores normal {@code mainRenderTarget()} lookup and drains retired GPU objects. */
    public static void endPresent() {
        presenting = null;
        drainRetired();
    }

    /**
     * Copies {@code source} (export-sized) aspect-preserving into a window-sized
     * preview target and redirects GUI rendering + swapchain presentation to it
     * for the remainder of this frame.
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
            encoder.clearColorAndDepthTextures(previewTarget.getColorTexture(), BLACK,
                    previewTarget.getDepthTexture(), 0.0);

            MemoryExportPlan.PreviewRect rect = MemoryExportPlan.previewRect(source.width, source.height, realW, realH);
            ensureQuad(device, rect);
            if (projection == null) projection = new Projection();
            if (projectionBuffer == null) projectionBuffer = new ProjectionMatrixBuffer("Aurora memory preview");
            projection.setupOrtho(-1000f, 1000f, (float) realW, (float) realH, false);
            RenderSystem.setProjectionMatrix(projectionBuffer.getBuffer(projection), ProjectionType.ORTHOGRAPHIC);

            GpuBufferSlice transform = RenderSystem.getDynamicUniforms()
                    .writeTransform(IDENTITY, WHITE, ZERO, IDENTITY);
            RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
            GpuBuffer indexBuf = indices.getBuffer(6);
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);

            try (RenderPass pass = encoder.createRenderPass(
                    () -> "Aurora memory export preview", net.minecraft.client.renderer.RenderPassLayouts.COLOR_ONLY,
                    previewTarget.getColorTextureView(), Optional.empty())) {
                pass.setPipeline(RenderSystem.getCompiledPipeline(net.minecraft.client.gui.GuiPipeline.TEXTURED.pipeline(), pass.activeSubpass()));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transform);
                pass.setUniform("Sampler0", colorView, sampler);
                pass.setVertexBuffer(0, quadBuffer.slice());
                pass.setIndexBuffer(indexBuf, indices.type());
                pass.drawIndexed(6, 1, 0, 0, 0);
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
