package com.aurora.client.ui.util;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.joml.Matrix3x2f;

/** Rasterize one moving map triangle directly into the deferred GUI vertex buffer. */
record TriangleBatch(Matrix3x2f pose, float ax, float ay, float bx, float by, float cx, float cy,
                     int color, ScreenRectangle scissorArea, ScreenRectangle bounds)
        implements NativeShapeRenderer.ColoredQuads {
    static boolean submit(GuiGraphicsExtractor g, float scale, float ax, float ay, float bx, float by,
                          float cx, float cy, int color) {
        if (color >>> 24 == 0) return false;
        ax *= scale; ay *= scale;
        bx *= scale; by *= scale;
        cx *= scale; cy *= scale;
        int left = (int) Math.floor(Math.min(ax, Math.min(bx, cx)));
        int top = (int) Math.floor(Math.min(ay, Math.min(by, cy)));
        int right = (int) Math.ceil(Math.max(ax, Math.max(bx, cx)));
        int bottom = (int) Math.ceil(Math.max(ay, Math.max(by, cy)));
        if (right <= left || bottom <= top) return false;
        var pose = new Matrix3x2f(g.pose()).scale(1 / scale);
        var scissor = g.scissorStack.peek();
        var visible = new ScreenRectangle(left, top, right - left, bottom - top).transformMaxBounds(pose);
        if (scissor != null) visible = scissor.intersection(visible);
        if (visible == null) return false;
        g.guiRenderState.addGuiElement(new TriangleBatch(pose, ax, ay, bx, by, cx, cy, color, scissor, visible));
        return true;
    }

    @Override public boolean invert() { return false; }

    @Override public void buildVertices(VertexConsumer out) {
        ShapeRasterizer.drawTriangleAA((x0, y0, x1, y1, ink) ->
                RenderUtil.emitQuad(out, pose, x0, y0, x1, y1, ink),
                1, ax, ay, bx, by, cx, cy, color);
    }
}
