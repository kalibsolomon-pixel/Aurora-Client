package com.aurora.client.util;

import com.aurora.client.ui.util.MenuScaleContext;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.joml.Matrix3x2fc;

/** Fade the scrolling layer into its surface before painting any floating controls. */
public final class ScrollFade {
    public static final int FADE_PX = 16;
    public static final int BOTTOM_FADE_PX = 8;

    private ScrollFade() {}

    public static void drawTop(GuiGraphicsExtractor g, int x, int w, int boundaryY, int fadeH,
                               double scrollPos, int surfaceArgb) {
        draw(g, x, w, boundaryY, fadeH, scrollPos, surfaceArgb, true);
    }

    public static void drawBottom(GuiGraphicsExtractor g, int x, int w, int boundaryY, int fadeH,
                                  double remaining, int surfaceArgb) {
        draw(g, x, w, boundaryY, fadeH, remaining, surfaceArgb, false);
    }

    static ScreenRectangle fadeBounds(Matrix3x2fc pose, int x, int w, int edge, int extent, boolean top) {
        return MenuScaleContext.scissorBounds(pose, x, top ? edge : edge - extent, x + w, top ? edge + extent : edge);
    }

    private static void draw(GuiGraphicsExtractor g, int x, int w, int edge, int height,
                             double distance, int surface, boolean top) {
        if (distance <= 0 || height <= 0 || w <= 0) return;
        // Grow the gradient with scroll distance. The outer edge must hide even bright glyphs
        // from the first clipped row, regardless of the window's background opacity.
        int extent = Math.min(height, (int) Math.ceil(distance));
        int clear = surface & 0x00ffffff;
        int solid = surface | 0xff000000;
        int start = top ? solid : clear;
        int end = top ? clear : solid;
        var pose = g.pose();
        if (!MenuScaleContext.usesRoundedScissor(pose)) {
            g.fillGradient(x, top ? edge : edge - extent, x + w, top ? edge + extent : edge, start, end);
            return;
        }
        // Match the scissor in GUI space. A logical gradient can otherwise leave up to a
        // whole GUI pixel of unfaded text outside it at fractional Menu size / GUI scale.
        var bounds = fadeBounds(pose, x, w, edge, extent, top);
        pose.pushMatrix();
        try {
            pose.identity();
            g.fillGradient(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), start, end);
        } finally {
            pose.popMatrix();
        }
    }
}
