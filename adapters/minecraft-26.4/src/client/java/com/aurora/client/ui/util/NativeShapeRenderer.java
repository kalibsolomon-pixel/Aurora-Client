package com.aurora.client.ui.util;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

/** Experimental single-quad shapes submitted to Minecraft's deferred GUI renderer. */
public final class NativeShapeRenderer {
    private NativeShapeRenderer() {}
    private static final java.util.concurrent.atomic.AtomicLong QUADS = new java.util.concurrent.atomic.AtomicLong();
    public static long quadsSubmitted() { return QUADS.get(); }
    private static final boolean ENABLED = !Boolean.getBoolean("aurora.shapes.cpu");
    private static final class PipelineHolder {
        static final RenderPipeline PIPELINE = com.aurora.client.adapter.NativePipeline.copy(GuiPipeline.DEFAULT.pipeline())
            .withLocation(Identifier.fromNamespaceAndPath("aurora", "pipeline/ui_shape"))
            .withVertexShader(Identifier.fromNamespaceAndPath("aurora", "core/ui_shape"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("aurora", "core/ui_shape"))
            .withVertexBinding(0, DefaultVertexFormat.ENTITY)
            .build();
        static final GuiPipeline GUI = GuiPipeline.of(() -> PIPELINE);
    }

    private static boolean shaderUnavailable;
    /** Set once the pipeline compiled: some devices (VulkanMod) recompile on every precompile call. */
    private static boolean shaderReady;

    public static void invalidatePipeline() {
        shaderReady = false;
        shaderUnavailable = false;
    }

    /** Precompiles the UI shape pipeline once after shaders settle so first menu open never stalls. */
    public static void warmPipeline() {
        if (ENABLED && !shaderReady && !shaderUnavailable) pipelineAvailable();
    }
    private static boolean pipelineAvailable() {
        if (shaderReady) return true;
        // A failed compile can be retried on every lookup by the backend.
        // Disable it for this session to avoid repeated compilation and logs.
        if (shaderUnavailable) return false;
        // Not a failure before the Shader Loader has applied: Aurora's shader is not visible to the compile yet.
        if (!ShaderLoad.settled()) return false;
        boolean available;
        try {
            var compiled = RenderSystem.getCompiledPipelineNullable(PipelineHolder.PIPELINE, net.minecraft.client.renderer.RenderPassLayouts.COLOR_ONLY.subpass(0));
            available = compiled != null && !compiled.isClosed();
        } catch (RuntimeException | LinkageError failure) {
            shaderUnavailable = true;
            com.aurora.client.AuroraClient.LOGGER.warn("UI shape shader failed; using CPU rasterization for this session", failure);
            return false;
        }
        if (!available) {
            shaderUnavailable = true;
            com.aurora.client.AuroraClient.LOGGER.warn("UI shape shader unavailable; using CPU rasterization for this session");
        }
        shaderReady = available;
        return available;
    }

    public static boolean draw(GuiGraphicsExtractor g, float scale, float x, float y, float w, float h,
                               float radius, float thickness, int color, boolean squircle) {
        return draw(g, scale, x, y, w, h, radius, thickness, color, color, false, squircle);
    }

    /**
     * A filled rounded rect whose color runs linearly from {@code from} to
     * {@code to} — left to right when {@code horizontal}, else top to
     * bottom. Still one quad: the stops ride the vertex colors and the GPU
     * interpolates them across the shape.
     */
    public static boolean drawGradient(GuiGraphicsExtractor g, float scale, float x, float y, float w, float h,
                                       float radius, int from, int to, boolean horizontal) {
        return draw(g, scale, x, y, w, h, radius, 0, from, to, horizontal, false);
    }

    private static boolean draw(GuiGraphicsExtractor g, float scale, float x, float y, float w, float h,
                                float radius, float thickness, int color, int color2, boolean horizontal,
                                boolean squircle) {
        if (!ENABLED || w <= 0 || h <= 0 || radius <= 0 || scale <= 0) return false;
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(w) || !Float.isFinite(h)
                || !Float.isFinite(radius) || !Float.isFinite(thickness)) return false;
        float pw = w * scale, ph = h * scale;
        float pr = Math.min(radius * scale, Math.min(pw, ph) / 2f);
        float pt = thickness > 0 ? Math.max(1f, thickness * scale) : 0f;
        // Signed-short attributes carry size at 1/8 pixel and radius/stroke at
        // 1/16 pixel; out-of-range cases retain the CPU rasterizer.
        if (pw > 4095f || ph > 4095f || pr > 2047f || pt > 2047f || pr < 1f / 16f
                || (thickness > 0 && pt * 2 >= Math.min(pw, ph))) return false;
        int iw = Math.round(pw * 8), ih = Math.round(ph * 8);
        int ir = Math.round(pr * 16) * (squircle ? -1 : 1), it = Math.round(pt * 16);
        var pose = g.pose();
        float m00 = pose.m00(), m01 = pose.m01(), m10 = pose.m10(), m11 = pose.m11(), m20 = pose.m20(), m21 = pose.m21();
        float pad = ShapeShaderGeometry.padding(scale, m00, m01, m10, m11);
        if (pad <= 0 || !pipelineAvailable()) return false;
        ScreenRectangle scissor = g.scissorStack.peek();
        int bx = (int) Math.floor(x - pad), by = (int) Math.floor(y - pad);
        int br = (int) Math.ceil(x + w + pad), bb = (int) Math.ceil(y + h + pad);
        ScreenRectangle bounds = transformedBounds(m00, m01, m10, m11, m20, m21, bx, by, br, bb, scissor);
        if (bounds != null) {
            g.guiRenderState.addGuiElement(new Shape(m00, m01, m10, m11, m20, m21, x, y, w, h, pad,
                    pw, ph, iw, ih, ir, it, color, color2, horizontal, scissor, bounds));
            QUADS.incrementAndGet();
        }
        return true;
    }

    /** Transforms {@code [bx, by, br, bb]} by the 2D pose and intersects with {@code scissor} in primitives (0 intermediate objects). */
    public static ScreenRectangle transformedBounds(float m00, float m01, float m10, float m11, float m20, float m21,
                                                    int bx, int by, int br, int bb, ScreenRectangle scissor) {
        float minX, maxX, minY, maxY;
        if (m01 == 0f && m10 == 0f) {
            float x0 = m00 * bx + m20;
            float x1 = m00 * br + m20;
            float y0 = m11 * by + m21;
            float y1 = m11 * bb + m21;
            minX = Math.min(x0, x1);
            maxX = Math.max(x0, x1);
            minY = Math.min(y0, y1);
            maxY = Math.max(y0, y1);
        } else {
            float tlX = m00 * bx + m10 * by + m20;
            float tlY = m01 * bx + m11 * by + m21;
            float trX = m00 * br + m10 * by + m20;
            float trY = m01 * br + m11 * by + m21;
            float blX = m00 * bx + m10 * bb + m20;
            float blY = m01 * bx + m11 * bb + m21;
            float brX = m00 * br + m10 * bb + m20;
            float brY = m01 * br + m11 * bb + m21;
            minX = Math.min(Math.min(tlX, blX), Math.min(trX, brX));
            maxX = Math.max(Math.max(tlX, blX), Math.max(trX, brX));
            minY = Math.min(Math.min(tlY, blY), Math.min(trY, brY));
            maxY = Math.max(Math.max(tlY, blY), Math.max(trY, brY));
        }
        int left = Mth.floor(minX);
        int top = Mth.floor(minY);
        int width = Mth.ceil(maxX - minX);
        int height = Mth.ceil(maxY - minY);
        if (scissor != null) {
            int il = Math.max(left, scissor.left());
            int it = Math.max(top, scissor.top());
            int ir = Math.min(left + width, scissor.right());
            int ib = Math.min(top + height, scissor.bottom());
            if (il >= ir || it >= ib) return null;
            return new ScreenRectangle(il, it, ir - il, ib - it);
        }
        return new ScreenRectangle(left, top, width, height);
    }

    /** The RenderPipeline type moved packages in 26.3. Keep that signature in the adapter. */
    public interface ColoredQuads extends GuiElementRenderState {
        boolean invert();
        @Override default GuiPipeline pipeline() { return invert() ? GuiPipeline.INVERT : GuiPipeline.DEFAULT; }
        @Override default TextureSetup textureSetup() { return TextureSetup.noTexture(); }
    }

    public static TextureSetup sceneTexture(Identifier id) {
        var texture = net.minecraft.client.Minecraft.getInstance().getTextureManager().getTexture(id);
        return TextureSetup.singleTexture(texture.textureView(), texture.sampler());
    }

    public interface TexturedQuads extends GuiElementRenderState {
        @Override default GuiPipeline pipeline() { return com.aurora.client.adapter.NativePipelines.GUI_TEXTURED; }
    }

    private record Shape(float m00, float m01, float m10, float m11, float m20, float m21,
                         float x, float y, float w, float h, float pad,
                         float pw, float ph, int iw, int ih, int ir, int it, int color, int color2,
                         boolean horizontal, ScreenRectangle scissorArea, ScreenRectangle bounds)
            implements GuiElementRenderState {
        @Override public GuiPipeline pipeline() { return PipelineHolder.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public void buildVertices(VertexConsumer out) {
            float physicalPad = pad * (pw / w);
            // Gradient stops: left/right edges when horizontal, else top/bottom.
            int topLeft = color, bottomLeft = horizontal ? color : color2;
            int bottomRight = color2, topRight = horizontal ? color2 : color;
            vertex(out, x - pad, y - pad, -physicalPad, -physicalPad, topLeft);
            vertex(out, x - pad, y + h + pad, -physicalPad, ph + physicalPad, bottomLeft);
            vertex(out, x + w + pad, y + h + pad, pw + physicalPad, ph + physicalPad, bottomRight);
            vertex(out, x + w + pad, y - pad, pw + physicalPad, -physicalPad, topRight);
        }
        private void vertex(VertexConsumer out, float vx, float vy, float u, float v, int argb) {
            out.addVertex(m00 * vx + m10 * vy + m20, m01 * vx + m11 * vy + m21, 0f).setColor(argb).setUv(u, v)
                    .setUv1(iw, ih).setUv2(ir, it).setNormal(0, 0, 1);
        }
    }
}
