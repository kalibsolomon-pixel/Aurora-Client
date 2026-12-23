package com.aurora.client.ui.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Feature-card arrange motion: brisk, continuous, no visible overshoot (owner, 2026-12-10). */
class ArrangeMotionTest {
    private static final long FRAME = 1_000_000_000L / 120;

    /** Milliseconds until a card moved {@code distance} px is within 0.5 px of its slot, and its worst overshoot. */
    private static float[] glide(Motion.SpringSpec spec, float distance) {
        ListMotion motion = new ListMotion();
        motion.reflowSpec(spec);
        float[] rect = new float[4];
        long now = 0;
        motion.reflowRect("card", 0, 0, 80, 80, now, false, rect);
        float overshoot = 0;
        for (int frame = 1; frame < 240; frame++) {
            now += FRAME;
            motion.reflowRect("card", 0, distance, 80, 80, now, false, rect);
            overshoot = Math.max(overshoot, rect[1] - distance);
            if (Math.abs(rect[1] - distance) < 0.5f) return new float[]{frame * 1000f / 120, overshoot};
        }
        return new float[]{Float.MAX_VALUE, overshoot};
    }

    @Test
    void arrangingReflowsFasterThanTheSearchGlideWithoutVisibleOvershoot() {
        float[] reflow = glide(Motion.SPRING_REFLOW, 86);
        float[] part = glide(Motion.SPRING_PART, 86);
        assertTrue(part[0] < reflow[0], "part " + part[0] + " ms vs reflow " + reflow[0] + " ms");
        assertTrue(part[0] <= 120, "a one-slot shift lands within 120 ms: " + part[0]);
        assertTrue(part[1] < 0.5f, "no visible overshoot: " + part[1] + " px");
    }

    @Test
    void aDroppedCardGlidesOnTheDropSpringThenRejoinsTheReflow() {
        ListMotion motion = new ListMotion();
        motion.reflowSpec(Motion.SPRING_PART);
        float[] rect = new float[4];
        long now = 0;
        motion.reflowRect("card", 0, 0, 80, 80, now, false, rect);
        motion.place("card", 30, 140, Motion.SPRING_DROP);
        now += FRAME;
        motion.reflowRect("card", 0, 0, 80, 80, now, false, rect);
        // Continuous: the first frame after the drop starts near where the card was let go.
        assertTrue(rect[1] > 115 && rect[1] <= 140, "starts near the drop point: " + rect[1]);
        for (int frame = 0; frame < 120; frame++) {
            now += FRAME;
            motion.reflowRect("card", 0, 0, 80, 80, now, false, rect);
        }
        assertEquals(0f, rect[1], 0.5f);
        assertEquals(0f, rect[0], 0.5f);
    }

    @Test
    void changingTheSpringMidGlideKeepsPositionContinuous() {
        ListMotion motion = new ListMotion();
        float[] rect = new float[4];
        long now = 0;
        motion.reflowRect("card", 0, 0, 80, 80, now, false, rect);
        for (int frame = 0; frame < 6; frame++) {
            now += FRAME;
            motion.reflowRect("card", 0, 100, 80, 80, now, false, rect);
        }
        float before = rect[1];
        motion.reflowSpec(Motion.SPRING_PART);
        now += FRAME;
        motion.reflowRect("card", 0, 100, 80, 80, now, false, rect);
        assertTrue(rect[1] >= before && rect[1] - before < 12, "one frame's step, no jump: " + before + " -> " + rect[1]);
    }

    @Test
    void reducedMotionSnapsTheReorder() {
        ListMotion motion = new ListMotion();
        motion.reflowSpec(Motion.SPRING_PART);
        float[] rect = new float[4];
        motion.reflowRect("card", 0, 0, 80, 80, 0, false, rect);
        motion.reflowRect("card", 0, 86, 80, 80, FRAME, true, rect);
        assertEquals(86f, rect[1], 0.001f);
    }
}
