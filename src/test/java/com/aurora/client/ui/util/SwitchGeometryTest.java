package com.aurora.client.ui.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SwitchGeometryTest {
    @Test void verticalSliderGripsMatchHorizontalCapsules() {
        for (int quarter = 4; quarter <= 20; quarter++) {
            float scale = quarter / 4f;
            int w = Math.round(3 * scale);
            int h = Math.round(4 * scale) + 2 * Math.round(5 * scale);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                assertEquals(SwitchGeometry.mask(h, w, y, x), SwitchGeometry.mask(w, h, x, y));
            }
            assertEquals(-1, SwitchGeometry.mask(w, h, 0, h / 2));
        }
    }

    @Test void concentricAtBothStopsIncludingOddHeightsAndSpringOvershoot() {
        for (int quarter = 4; quarter <= 20; quarter++) {
            float scale = quarter / 4f;
            int width = Math.round(28 * scale);
            int height = Math.round(14 * scale);
            for (boolean focus : new boolean[]{false, true}) {
                int gap = SwitchGeometry.inset(height, focus);
                int diameter = height - 2 * gap;
                assertTrue(gap >= 2 && diameter > 0);
                for (float progress : new float[]{-.04f, 0, .25f, .5f, .9f, 1, 1.04f}) {
                    int left = gap + SwitchGeometry.travel(width, height, progress);
                    int right = width - left - diameter;
                    assertTrue(left >= gap && right >= gap);
                    if (progress <= 0) assertEquals(height, 2 * left + diameter);
                    if (progress >= 1) assertEquals(height, 2 * right + diameter);
                }
            }
        }
    }

    @Test void maskAndDiskAreMirrorSymmetricWithMatchingEndCaps() {
        for (int h : new int[]{10, 14, 15, 21, 25, 28, 39, 42, 56}) {
            int w = 2 * h;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int argb = SwitchGeometry.mask(w, h, x, y);
                assertEquals(argb, SwitchGeometry.mask(w, h, x, h - 1 - y));
                assertEquals(argb, SwitchGeometry.mask(w, h, w - 1 - x, y));
                if (x < h / 2) assertEquals(argb, SwitchGeometry.mask(h, h, x, y));
            }
            assertEquals(0, SwitchGeometry.mask(w, h, 0, 0) >>> 24);
            assertEquals(255, SwitchGeometry.mask(w, h, h, 0) >>> 24);
        }
    }
}
