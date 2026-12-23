package com.aurora.client.hud;

import com.aurora.client.ui.util.NativeShapeRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.joml.Matrix3x2f;

/** One immutable raster per shape. Disjoint spans can share one GUI layer and scissor. */
final class CrosshairBatch {
    private final int[] spans; // left, top, right, bottom, coverage
    private final ScreenRectangle bounds;
    private final int maxCoverage;

    // Single-slot immutable Element cache: steady-state gameplay frames reuse the exact same Element (0 B/frame).
    private float lastM00, lastM01, lastM10, lastM11, lastM20, lastM21;
    private float lastOffsetX, lastOffsetY, lastZoom;
    private double lastScale = Double.NaN;
    private int lastColor;
    private boolean lastInvert;
    private ScreenRectangle lastScissor;
    private Element lastElement;

    CrosshairBatch(List<CrosshairRaster.Run> runs) {
        spans = new int[runs.size() * 5];
        int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE;
        int right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
        int peak = 0, i = 0;
        for (var run : runs) {
            int x1 = run.x() + run.width(), y1 = run.y() + run.height();
            left = Math.min(left, run.x());
            top = Math.min(top, run.y());
            right = Math.max(right, x1);
            bottom = Math.max(bottom, y1);
            peak = Math.max(peak, run.alpha());
            spans[i++] = run.x();
            spans[i++] = run.y();
            spans[i++] = x1;
            spans[i++] = y1;
            spans[i++] = run.alpha();
        }
        maxCoverage = peak;
        bounds = runs.isEmpty() ? null : new ScreenRectangle(left, top, right - left, bottom - top);
    }

    void draw(GuiGraphicsExtractor ctx, double scale, int color, boolean invert) {
        drawAt(ctx, 0f, 0f, 1f, scale, color, invert);
    }

    /** Submits with an inline (offsetX, offsetY, zoom) transform so callers skip pose push/pop on cache hits. */
    void drawAt(GuiGraphicsExtractor ctx, float offsetX, float offsetY, float zoom,
                double scale, int color, boolean invert) {
        if ((color >>> 24) * maxCoverage < 128 || bounds == null) return;
        var src = ctx.pose();
        float m00 = src.m00(), m01 = src.m01(), m10 = src.m10(), m11 = src.m11(), m20 = src.m20(), m21 = src.m21();
        var scissor = ctx.scissorStack.peek();
        Element cached = lastElement;
        if (cached != null && lastScale == scale && lastColor == color && lastInvert == invert
                && lastOffsetX == offsetX && lastOffsetY == offsetY && lastZoom == zoom
                && lastM00 == m00 && lastM01 == m01 && lastM10 == m10 && lastM11 == m11
                && lastM20 == m20 && lastM21 == m21 && java.util.Objects.equals(lastScissor, scissor)) {
            ctx.guiRenderState.addGuiElement(cached);
            return;
        }
        // The caller pops the GUI pose before Minecraft consumes this element.
        var pose = new Matrix3x2f(src);
        if (offsetX != 0f || offsetY != 0f) pose.translate(offsetX, offsetY);
        float s = (float) (zoom / scale);
        if (s != 1f) pose.scale(s, s);
        var visible = bounds.transformMaxBounds(pose);
        if (scissor != null) visible = scissor.intersection(visible);
        if (visible != null) {
            Element element = new Element(this, pose, color, invert, scissor, visible);
            lastM00 = m00; lastM01 = m01; lastM10 = m10; lastM11 = m11; lastM20 = m20; lastM21 = m21;
            lastOffsetX = offsetX; lastOffsetY = offsetY; lastZoom = zoom;
            lastScale = scale; lastColor = color; lastInvert = invert; lastScissor = scissor;
            lastElement = element;
            ctx.guiRenderState.addGuiElement(element);
        }
    }

    private record Element(CrosshairBatch raster, Matrix3x2f pose, int color, boolean invert,
                           ScreenRectangle scissorArea, ScreenRectangle bounds) implements NativeShapeRenderer.ColoredQuads {
        @Override public void buildVertices(VertexConsumer out) {
            raster.emit(out, pose, color, invert);
        }
    }

    void emit(VertexConsumer out, Matrix3x2f pose, int color, boolean invert) {
        for (int i = 0; i < spans.length; i += 5) {
            int alpha = ((color >>> 24) * spans[i + 4] + 127) / 255;
            if (alpha == 0) continue;
            int ink = (alpha << 24) | (color & 0x00ffffff);
            if (invert) ink = CrosshairRenderer.invertInk(ink);
            RenderUtil.emitQuad(out, pose, spans[i], spans[i + 1], spans[i + 2], spans[i + 3], ink);
        }
    }
}
