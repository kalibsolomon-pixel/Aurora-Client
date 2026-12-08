package com.aurora.client.screenshot;

import java.util.List;

/** Pixel geometry and opaque masking shared by the screenshot editor and PNG exporter. */
public final class ScreenshotRedaction {
    public static final int MASK_ARGB = 0xFF000000;

    private ScreenshotRedaction() {}

    /** Half-open image coordinates. */
    public record Rect(int left, int top, int right, int bottom) {
        public boolean contains(double x, double y) {
            return x >= left && x < right && y >= top && y < bottom;
        }

        public boolean empty() { return left >= right || top >= bottom; }

        public Rect clamp(int width, int height) {
            return new Rect(bound(left, 0, width), bound(top, 0, height),
                    bound(right, 0, width), bound(bottom, 0, height));
        }

        public Rect adjust(int dx, int dy, boolean resize, int width, int height) {
            if (resize) {
                return new Rect(left, top, bound(right + dx, left + 1, width), bound(bottom + dy, top + 1, height));
            }
            int x = bound(left + dx, 0, width - (right - left));
            int y = bound(top + dy, 0, height - (bottom - top));
            return new Rect(x, y, x + right - left, y + bottom - top);
        }
    }

    /** Rounds outwards so every pixel touched by the drag is covered. */
    public static Rect fromDrag(double x0, double y0, double x1, double y1, int width, int height) {
        return new Rect((int) Math.floor(Math.min(x0, x1)), (int) Math.floor(Math.min(y0, y1)),
                (int) Math.ceil(Math.max(x0, x1)), (int) Math.ceil(Math.max(y0, y1))).clamp(width, height);
    }

    @FunctionalInterface
    public interface PixelWriter { void setPixel(int x, int y, int argb); }

    public static void apply(int width, int height, List<Rect> masks, PixelWriter pixels) {
        for (Rect mask : masks) {
            Rect rect = mask.clamp(width, height);
            if (rect.empty()) continue;
            for (int y = rect.top(); y < rect.bottom(); y++) {
                for (int x = rect.left(); x < rect.right(); x++) pixels.setPixel(x, y, MASK_ARGB);
            }
        }
    }

    private static int bound(int value, int min, int max) { return Math.clamp(value, min, max); }
}
