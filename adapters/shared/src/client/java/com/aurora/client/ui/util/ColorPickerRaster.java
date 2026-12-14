package com.aurora.client.ui.util;

import com.aurora.client.util.ColorEntryHelper;

import java.util.Arrays;

/** Both color pickers sample the centers of the actual device pixels in the cache. */
public final class ColorPickerRaster {
    private ColorPickerRaster() {}

    public static void pad(UiLayerCache cache, float hue) {
        cache.writeArgbRows((row, y, height) -> {
            float lightness = 1f - (y + .5f) / height;
            for (int x = 0; x < row.length; x++) {
                row[x] = ColorEntryHelper.hslaToArgb(hue, (x + .5f) / row.length, lightness, 1f);
            }
        });
    }

    public static void hue(UiLayerCache cache) {
        cache.writeArgbRows((row, y, height) ->
                Arrays.fill(row, ColorEntryHelper.hslaToArgb((y + .5f) / height, 1f, .5f, 1f)));
    }

    public static void alpha(UiLayerCache cache, float hue, float saturation, float lightness, int cell) {
        if (cell < 1) throw new IllegalArgumentException("Positive checker size required");
        cache.writeArgbRows((row, y, height) -> {
            int src = ColorEntryHelper.hslaToArgb(hue, saturation, lightness, 1f - (y + .5f) / height);
            int dark = overGray(src, 85);
            int light = overGray(src, 170);
            boolean useDark = (y / cell & 1) == 0;
            for (int x = 0; x < row.length; x += cell) {
                Arrays.fill(row, x, Math.min(x + cell, row.length), useDark ? dark : light);
                useDark = !useDark;
            }
        });
    }

    private static int overGray(int src, int gray) {
        int alpha = src >>> 24;
        int bg = gray * (255 - alpha);
        int r = ((src >>> 16 & 255) * alpha + bg) / 255;
        int g = ((src >>> 8 & 255) * alpha + bg) / 255;
        int b = ((src & 255) * alpha + bg) / 255;
        return 0xff000000 | r << 16 | g << 8 | b;
    }
}
