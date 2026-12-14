package com.aurora.client.ui.util;

import com.aurora.client.util.AuroraAnim;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class TitleGradientTest {
    @Test void everyDitheredPixelMatchesTheIndependentSample() {
        var random = new Random(173);
        for (int width : new int[] {1, 2, 3, 30, 31, 32, 33, 34, 65, 127, 428, 749, 1920}) {
            for (int height : new int[] {1, 9, 117}) {
                check(width, height, 0xff000000, 0xffffffff);
                check(width, height, 0xffffffff, 0xff000000);
                check(width, height, 0xff16171d, 0xff5c6bc0);
                check(width, height, random.nextInt() | 0xff000000, random.nextInt());
            }
        }
    }

    private static void check(int w, int h, int base, int accent) {
        var gradient = new TitleGradient(w, h, base, accent);
        int[] row = new int[w], expected = new int[w];
        int top = AuroraAnim.lerpArgb(base, 0xffffffff, 0.04f);
        int bottom = AuroraAnim.lerpArgb(base, 0xff000000, 0.55f);
        float radius = Math.max(w, h) * 0.85f;
        for (int y = 0; y < h; y++) {
            float t = y / (float) Math.max(1, h - 1);
            int ramp = AuroraAnim.lerpArgb(top, bottom, t * t * (3 - 2 * t));
            for (int x = 0; x < w; x++) {
                float dx = (x - w / 2f) / radius, dy = (y + h * 0.25f) / radius;
                float glow = Math.max(0f, 1f - (dx * dx + dy * dy));
                int color = AuroraAnim.lerpArgb(ramp, accent | 0xff000000, 0.10f * glow * glow);
                int noise = ((x * 7 + y * 13 + (x * y & 7)) & 3) - 1;
                int r = Math.clamp((color >> 16 & 255) + noise, 0, 255);
                int g = Math.clamp((color >> 8 & 255) + noise, 0, 255);
                int b = Math.clamp((color & 255) + noise, 0, 255);
                expected[x] = 0xff000000 | r << 16 | g << 8 | b;
            }
            gradient.writeRow(row, y);
            assertArrayEquals(expected, row, w + "x" + h + " row " + y);
        }
    }
}
