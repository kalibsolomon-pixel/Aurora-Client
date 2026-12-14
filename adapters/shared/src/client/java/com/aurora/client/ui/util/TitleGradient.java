package com.aurora.client.ui.util;

import com.aurora.client.util.AuroraAnim;

/** The title backdrop's vertical ramp and radial accent glow, sampled in texture pixels. */
final class TitleGradient implements UiLayerCache.ArgbRow {
    private final int top, bottom, accent;
    private final float cx, cy, radius, lastRow;

    TitleGradient(int width, int height, int base, int accent) {
        top = AuroraAnim.lerpArgb(base, 0xFFFFFFFF, 0.04f);
        bottom = AuroraAnim.lerpArgb(base, 0xFF000000, 0.55f);
        this.accent = accent | 0xFF000000;
        cx = width / 2f;
        cy = -height * 0.25f;
        radius = Math.max(width, height) * 0.85f;
        lastRow = Math.max(1, height - 1);
    }

    @Override public void fill(int[] row, int y, int height) { writeRow(row, y); }

    void writeRow(int[] row, int y) {
        float t = y / lastRow;
        int base = AuroraAnim.lerpArgb(top, bottom, t * t * (3 - 2 * t));
        float dy = (y - cy) / radius;
        // Each channel approaches the accent monotonically up to the centre.
        // Equal endpoints mean every sample in this block rounds to the same RGB.
        float dy2 = dy * dy;
        row[0] = dither(sample(base, dy2, 0), 0, y);
        int half = row.length / 2;
        for (int first = 1; first <= half; first += 16) {
            int last = Math.min(half, first + 15);
            int left = sample(base, dy2, first), right = sample(base, dy2, last);
            for (int x = first; x <= last; x++) {
                int color = left == right ? left : sample(base, dy2, x);
                // The centre is width/2. Dither is screen-relative even for mirrored pixels.
                row[x] = dither(color, x, y);
                int mirror = row.length - x;
                row[mirror] = dither(color, mirror, y);
            }
        }
    }

    private int sample(int base, float dy2, int x) {
        float dx = (x - cx) / radius;
        float glow = Math.max(0f, 1f - (dx * dx + dy2));
        return AuroraAnim.lerpArgb(base, accent, 0.10f * glow * glow);
    }

    private static int dither(int color, int x, int y) {
        int n = ((x * 7 + y * 13 + (x * y & 7)) & 3) - 1;
        int red = color >> 16 & 255, green = color >> 8 & 255, blue = color & 255;
        // Noise ranges from -1 to +2. Away from the endpoints there is no carry between channels.
        if (red > 0 && red < 254 && green > 0 && green < 254 && blue > 0 && blue < 254)
            return color + n * 0x010101;
        int r = Math.clamp(red + n, 0, 255);
        int g = Math.clamp(green + n, 0, 255);
        int b = Math.clamp(blue + n, 0, 255);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }
}
