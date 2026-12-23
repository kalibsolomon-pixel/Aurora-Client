package com.aurora.client.ui.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OverlayMotionTest {
    private static final long MS = 1_000_000;

    @Test
    void restIsUnscaledAtExactPixelsAndClosingFinishesInThirtyMillis() {
        var motion = new OverlayMotion();
        motion.setOpen(true, 0);
        assertTrue(motion.progress(20 * MS, false) > .5f);
        float rest = motion.progress(40 * MS, false);
        assertEquals(1f, rest);
        assertEquals(1f, OverlayMotion.scale(rest));
        assertEquals(37, OverlayMotion.unscale(37, 14, rest));
        motion.setOpen(false, 150 * MS);
        assertTrue(motion.progress(165 * MS, false) < .5f);
        assertEquals(0f, motion.progress(180 * MS, false));
    }

    @Test
    void reversalContinuesFromCurrentProgressAndReducedMotionSnaps() {
        var motion = new OverlayMotion();
        motion.setOpen(true, 0);
        assertEquals(1f, motion.progress(0, true));
        float opening = motion.progress(15 * MS, false);
        motion.setOpen(false, 15 * MS);
        assertEquals(opening, motion.progress(15 * MS, false));
        assertEquals(0f, motion.progress(15 * MS, true));
        motion.reset();
        assertEquals(0f, motion.progress(16 * MS, false));
    }
}
