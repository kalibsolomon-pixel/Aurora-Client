package com.aurora.client.worldmap;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MarkerLabelLayoutTest {
    @Test void hudLabelsLeaveTheReticleAndHotbarClearAndKeepTheDestinationVisible() {
        var layout = new MarkerLabelLayout();
        layout.resetHud(320, 180);
        assertTrue(layout.placeHud(160, 91, 90, 26, 320, 180, true));
        assertEquals(160, layout.centerX());
        assertTrue(layout.bottomY() <= 75);
        assertFalse(layout.place(160, 174, 48, 16, 320, 180));
        layout.resetHud(320, 180);
        layout.reserve(220, 0, 100, 180);
        assertTrue(layout.placeHud(300, 100, 80, 26, 320, 180, true));
        assertEquals(160, layout.centerX());
    }
    @Test void fixedCompassChromeExcludesLabelsWithoutMovingTheChrome() {
        MarkerLabelLayout layout = new MarkerLabelLayout();
        layout.reserve(40, 10, 20, 20);
        assertFalse(layout.place(50, 30, 12, 12, 200, 100));
        assertTrue(layout.place(50, 60, 12, 12, 200, 100));
        assertEquals(50, layout.centerX()); assertEquals(60, layout.bottomY());
        layout.reserve(120, 10, 20, 20);
        assertEquals(50, layout.centerX()); assertEquals(60, layout.bottomY());
        assertFalse(layout.place(50, 60, 12, 12, 200, 100));
    }
    @Test void exclusionsAreBoundedAndResetForTheNextFrame() {
        MarkerLabelLayout layout = new MarkerLabelLayout();
        layout.reserve(Float.NaN, 0, 10, 10);
        layout.reserve(0, 0, -10, 10);
        assertTrue(layout.place(50, 50, 10, 10, 200, 100));
        layout.reset();
        for (int i = 0; i < 1000; i++) layout.reserve(i, i, 1, 1);
        layout.reserve(400, 100, 10, 10); // overflow must not allocate/grow the obstacle set
        assertFalse(layout.place(150, 150, 10, 10, 500, 300));
        assertTrue(layout.place(400, 100, 10, 10, 500, 300));
        layout.reset(); assertTrue(layout.place(150, 80, 10, 10, 200, 100));
    }
    @Test void markerExclusionsDoNotConsumeTheBoundedLabelBudget() {
        MarkerLabelLayout layout = new MarkerLabelLayout();
        for (int i = 0; i < 128; i++) layout.reserve(i * 2, 0, 1, 1);
        for (int i = 0; i < 64; i++) assertTrue(layout.place(20 + i * 30, 100, 10, 10, 3000, 300));
        assertFalse(layout.place(2500, 100, 10, 10, 3000, 300));
    }
    @Test void nearbyBeamsCannotCoverTheCamera() {
        assertEquals(0, com.aurora.client.hud.WaypointRenderer.beamOpacity(0));
        assertEquals(0, com.aurora.client.hud.WaypointRenderer.beamOpacity(2));
        assertEquals(.5, com.aurora.client.hud.WaypointRenderer.beamOpacity(5));
        assertEquals(1, com.aurora.client.hud.WaypointRenderer.beamOpacity(8));
        assertEquals(1, com.aurora.client.hud.WaypointRenderer.beamOpacity(1000));
    }
    @Test void labelsStayInsideSmallScreensAndOverlapsAreRejected() {
        MarkerLabelLayout layout = new MarkerLabelLayout();
        assertTrue(layout.place(-500, -500, 150, 48, 240, 160));
        assertEquals(79, layout.centerX()); assertEquals(52, layout.bottomY());
        assertFalse(layout.place(0, 0, 150, 48, 240, 160));
        assertTrue(layout.place(200, 150, 80, 24, 240, 160));
        assertEquals(196, layout.centerX());
        layout.reset();
        assertTrue(layout.place(0, 0, 150, 48, 240, 160));
        assertFalse(layout.place(0, 0, 300, 48, 240, 160));
        assertFalse(layout.place(Float.NaN, 0, 10, 10, 240, 160));
    }
    @Test void threePixelClearanceBoundaryMatchesAcrossUnindexedAndIndexedLayouts() {
        for (boolean indexed : new boolean[]{false, true}) {
            var layout = new MarkerLabelLayout();
            if (indexed) {
                for (int i = 0; i < 90; i++) layout.reserve(500 + (i % 10) * 20, 300 + (i / 10) * 16, 10, 10);
                for (int i = 0; i < 10; i++) assertTrue(layout.place(50 + i * 40, 440, 20, 12, 900, 500));
            }
            layout.reserve(100, 100, 20, 20); // covers [100..120] x [100..120], expanded to (97..123) x (97..123)
            assertFalse(layout.place(123 + 10 - 0.01f, 120, 20, 20, 900, 500));
            assertFalse(layout.place(97 - 10 + 0.01f, 120, 20, 20, 900, 500));
            assertFalse(layout.place(110, 97 + 0.01f, 20, 20, 900, 500));
            assertFalse(layout.place(110, 123 + 20 - 0.01f, 20, 20, 900, 500));
            assertTrue(layout.place(123 + 10, 120, 20, 20, 900, 500));
            assertTrue(layout.place(97 - 10, 120, 20, 20, 900, 500));
            assertTrue(layout.place(110, 97, 20, 20, 900, 500));
            assertTrue(layout.place(110, 123 + 20, 20, 20, 900, 500));
            // Check exact 3px clearance against a placed label as well.
            assertTrue(layout.place(300, 200, 20, 20, 900, 500)); // [290..310] x [180..200]
            assertFalse(layout.place(313 + 10 - 0.01f, 200, 20, 20, 900, 500));
            assertTrue(layout.place(313 + 10, 200, 20, 20, 900, 500));
        }
    }
    @Test void indexedLayoutMatchesDirectChecksAcrossTransitionsTallChromeAndResizes() {
        var layout = new MarkerLabelLayout();
        var rng = new java.util.Random(42);
        var res = new java.util.ArrayList<float[]>();
        var placed = new java.util.ArrayList<float[]>();
        for (int pass = 0; pass < 40; pass++) {
            int sw = 240 + rng.nextInt(1200), sh = 180 + rng.nextInt(900);
            layout.reset();
            res.clear();
            placed.clear();
            // Mix a tall sidebar, boundary coordinates, and enough icons to cross the band-index threshold mid-frame.
            reserveBoth(layout, res, 4, 4, 16, sh - 8);
            if (pass % 5 == 0) {
                reserveBoth(layout, res, -Float.MAX_VALUE, -Float.MAX_VALUE, 100, Float.MAX_VALUE);
                reserveBoth(layout, res, Float.MAX_VALUE - 1, Float.MAX_VALUE - 1, 10, 10);
            }
            for (int step = 0; step < 150; step++) {
                if (step == 95 && pass % 2 == 0) {
                    sw = 200 + rng.nextInt(1200);
                    sh = 140 + rng.nextInt(900);
                }
                if (step < 130) {
                    float rx = (rng.nextFloat() * 1.2f - .1f) * sw, ry = (rng.nextFloat() * 1.2f - .1f) * sh;
                    reserveBoth(layout, res, rx, ry, 14, 14);
                }
                float x = (rng.nextFloat() * 1.2f - .1f) * sw, y = (rng.nextFloat() * 1.2f - .1f) * sh;
                float w = 20 + rng.nextFloat() * 90, h = 10 + rng.nextFloat() * 16;
                boolean expected = referencePlace(res, placed, x, y, w, h, sw, sh);
                boolean actual = layout.place(x, y, w, h, sw, sh);
                assertEquals(expected, actual, "pass=" + pass + " step=" + step);
                if (actual) {
                    float[] box = placed.getLast();
                    assertEquals((box[0] + box[2]) * .5f, layout.centerX(), 1e-4f);
                    assertEquals(box[3], layout.bottomY());
                }
            }
        }
    }
    private static void reserveBoth(MarkerLabelLayout layout, java.util.List<float[]> res,
            float x, float y, float w, float h) {
        layout.reserve(x, y, w, h);
        if (res.size() < WaypointQuery.MAX_MARKERS + 5 && Float.isFinite(x) && Float.isFinite(y)
                && Float.isFinite(w) && Float.isFinite(h) && w > 0 && h > 0)
            res.add(new float[]{x, y, x + w, y + h});
    }
    private static boolean referencePlace(java.util.List<float[]> res, java.util.List<float[]> placed,
            float x, float y, float w, float h, int sw, int sh) {
        if (placed.size() >= 64 || w > sw - 8 || h > sh - 12 || !Float.isFinite(x) || !Float.isFinite(y)) return false;
        float cx = (float) MapTransform.bounded(x, 4 + w / 2, sw - 4 - w / 2);
        float by = (float) MapTransform.bounded(y, h + 4, sh - 8);
        float l = cx - w / 2, t = by - h, r = cx + w / 2;
        for (float[] b : res) if (l < b[2] + 3 && r > b[0] - 3 && t < b[3] + 3 && by > b[1] - 3) return false;
        for (float[] b : placed) if (l < b[2] + 3 && r > b[0] - 3 && t < b[3] + 3 && by > b[1] - 3) return false;
        placed.add(new float[]{l, t, r, by});
        return true;
    }
}
