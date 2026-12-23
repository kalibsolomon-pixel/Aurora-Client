package com.aurora.client.hud.module;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KeystrokesMotionTest {
    @Test void pressEasesOutAndSettlesExactly() {
        long leg = KeystrokesModule.PRESS_NS;
        assertEquals(0f, KeystrokesModule.pressValue(0f, true, 0, leg));
        float quarter = KeystrokesModule.pressValue(0f, true, leg / 4, leg);
        assertTrue(quarter > .5f, "ease-out covers most of the travel early: " + quarter);
        assertEquals(1f, KeystrokesModule.pressValue(0f, true, leg, leg));
        assertEquals(1f, KeystrokesModule.pressValue(0f, true, leg * 5, leg));
        assertTrue(KeystrokesModule.PRESS_NS < KeystrokesModule.RELEASE_NS, "the press lands faster than it recovers");
        assertTrue(KeystrokesModule.RELEASE_NS <= 200_000_000L, "release stays inside the recovery budget");
    }

    @Test void interruptedReleaseContinuesFromTheVisibleValue() {
        float midway = KeystrokesModule.pressValue(0f, true, KeystrokesModule.PRESS_NS / 3, KeystrokesModule.PRESS_NS);
        // Reversal starts where the cap is, never snapping to either end.
        assertEquals(midway, KeystrokesModule.pressValue(midway, false, 0, KeystrokesModule.RELEASE_NS), 1e-6);
        float later = KeystrokesModule.pressValue(midway, false, KeystrokesModule.RELEASE_NS / 4, KeystrokesModule.RELEASE_NS);
        assertTrue(later < midway && later > 0f);
        assertEquals(0f, KeystrokesModule.pressValue(midway, false, KeystrokesModule.RELEASE_NS, KeystrokesModule.RELEASE_NS));
    }

    @Test void legendsReadLikeAKeyboard() {
        assertEquals("Shift", KeystrokesModule.shortKeyName("Left Shift"));
        assertEquals("Ctrl", KeystrokesModule.shortKeyName("Left Control"));
        assertEquals("Alt", KeystrokesModule.shortKeyName("Right Alt"));
        assertEquals("Space", KeystrokesModule.shortKeyName("Space"));
        assertEquals("W", KeystrokesModule.shortKeyName(" W "));
        assertEquals("Scroll L", KeystrokesModule.shortKeyName("Scroll Lock"));
    }

    @Test void flatKeyDeviceRectMatchesShapeRasterizerAcrossScalesAndPoses() {
        float[] guiScales = {1f, 2f, 3f, 4f, 1.2931035f, 2.5f};
        float[] modScales = {0.75f, 1f, 1.35f};
        int[][] keys = {
                {24, 0, 22, 22},
                {0, 48, 34, 22},
                {0, 72, 70, 14},
                {0, 48, 70, 16}
        };
        int[] actual = new int[4];
        int[] expected = new int[4];
        for (float gui : guiScales) {
            for (float ms : modScales) {
                var pose = new org.joml.Matrix3x2f().translate(17.5f, 29.25f).scale(ms);
                float density = gui * (float) Math.hypot(pose.m00(), pose.m01());
                int padPx = Math.round(1 * density);
                for (int[] k : keys) {
                    var origin = pose.transformPosition(k[0] - 1, k[1] - 1, new org.joml.Vector2f());
                    int px = Math.round(origin.x * gui);
                    int py = Math.round(origin.y * gui);
                    int[] count = {0};
                    com.aurora.client.ui.util.ShapeRasterizer.drawRoundedRectAA(
                            (x0, y0, x1, y1, color) -> {
                                expected[0] = px + x0;
                                expected[1] = py + y0;
                                expected[2] = px + x1;
                                expected[3] = py + y1;
                                count[0]++;
                            },
                            density, 1f, 1f, k[2], k[3], 0f, 0xFF112233);
                    assertEquals(1, count[0], "r=0 flat key must rasterize to one solid span");
                    KeystrokesModule.flatKeyDeviceRect(
                            pose.m00(), pose.m01(), pose.m10(), pose.m11(), pose.m20(), pose.m21(),
                            gui, density, padPx, k[0], k[1], k[2], k[3], actual);
                    assertArrayEquals(expected, actual,
                            "mismatch for gui=" + gui + " ms=" + ms + " key=" + java.util.Arrays.toString(k));
                }
            }
        }
    }
}
