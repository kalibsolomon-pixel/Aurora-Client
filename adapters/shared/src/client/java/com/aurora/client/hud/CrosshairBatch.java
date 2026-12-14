package com.aurora.client.hud;

import com.aurora.client.ui.util.NativeShapeRenderer;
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
        if ((color >>> 24) * maxCoverage < 128) return;
        // The caller pops the GUI pose before Minecraft consumes this element.
        var pose = new Matrix3x2f(ctx.pose()).scale((float) (1.0 / scale));
        var scissor = ctx.scissorStack.peek();
        var visible = bounds.transformMaxBounds(pose);
        if (scissor != null) visible = scissor.intersection(visible);
        if (visible != null) {
            ctx.guiRenderState.addGuiElement(new Element(this, pose, color, invert, scissor, visible));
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
            int x0 = spans[i], y0 = spans[i + 1], x1 = spans[i + 2], y1 = spans[i + 3];
            // GuiGraphicsExtractor.fill submits the larger corner first.
            out.addVertexWith2DPose(pose, x1, y1).setColor(ink);
            out.addVertexWith2DPose(pose, x1, y0).setColor(ink);
            out.addVertexWith2DPose(pose, x0, y0).setColor(ink);
            out.addVertexWith2DPose(pose, x0, y1).setColor(ink);
        }
    }
}
