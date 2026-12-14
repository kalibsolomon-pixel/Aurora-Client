package com.aurora.client.ui.util;

import com.aurora.client.port.DrawSurface;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.nio.IntBuffer;

/** Cached coverage of one rounded border. Never retains the target pixels. */
final class LayerOutline implements DrawSurface {
    private final int width, height;
    private final IntArrayList spans;
    private float scale, side, radius, thickness;
    private int alpha = -1;

    LayerOutline(int width, int height) {
        this.width = width;
        this.height = height;
        // Two arcs per row, each with up to two antialiased ends and a solid middle.
        spans = new IntArrayList(height * 12);
    }

    void draw(IntBuffer pixels, float scale, float side, float radius, float thickness, int color) {
        // Coverage rounds with the original alpha. RGB can change without rebuilding.
        if (this.scale != scale || this.side != side || this.radius != radius
                || this.thickness != thickness || alpha != color >>> 24) {
            spans.clear();
            ShapeRasterizer.drawRoundedOutlineAA(this, scale, 0, 0, side, side, radius, thickness, color);
            this.scale = scale;
            this.side = side;
            this.radius = radius;
            this.thickness = thickness;
            alpha = color >>> 24;
        }
        int red = color >> 16 & 255, green = color >> 8 & 255, blue = color & 255;
        int rgb = blue << 16 | green << 8 | red;
        int[] data = spans.elements();
        for (int i = 0, n = spans.size(); i < n; i += 2) {
            int start = data[i], end = start + (data[i + 1] & 0xffffff);
            int a = data[i + 1] >>> 24, ink = a << 24 | rgb;
            if (a == 255) {
                for (int p = start; p < end; p++) pixels.put(p, ink);
            } else {
                for (int p = start; p < end; p++) {
                    pixels.put(p, UiLayerCache.over(pixels.get(p), ink, a, 255 - a, red * a, green * a, blue * a));
                }
            }
        }
    }

    @Override public void rect(int x1, int y1, int x2, int y2, int color) {
        int left = Math.max(0, x1), right = Math.min(width, x2);
        if (left >= right || color >>> 24 == 0) return;
        // Offset followed by alpha and a 24-bit length. The minimap is at most 2048 pixels wide.
        for (int y = Math.max(0, y1); y < Math.min(height, y2); y++) {
            spans.add(y * width + left);
            spans.add((color & 0xff000000) | (right - left));
        }
    }
}
