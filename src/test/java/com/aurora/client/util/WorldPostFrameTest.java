package com.aurora.client.util;

import org.junit.jupiter.api.Test;

import static com.aurora.client.util.WorldPostFrame.Pass.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class WorldPostFrameTest {
    private final WorldPostFrame frame = new WorldPostFrame();

    @Test void handsStaySharpWithoutRepeatingBlurOrAdvancingHistory() {
        frame.beginFrame();
        assertEquals(BLUR_ONLY, frame.next(true, 1));
        assertEquals(SKIP, frame.next(true, 1));
        assertEquals(SKIP, frame.next(false, 1));
        frame.beginFrame();
        assertEquals(BLUR_ONLY, frame.next(true, 0));
        assertEquals(SATURATION_ONLY, frame.next(false, 0));
        assertEquals(SKIP, frame.next(false, 0));
    }

    @Test void absentHandHookUsesNormalPassEvenIfPreviousFrameMissedGui() {
        frame.beginFrame();
        assertEquals(BLUR_ONLY, frame.next(true, 1.5f));
        frame.beginFrame();
        assertEquals(COMBINED, frame.next(false, 1.5f));
        assertEquals(SKIP, frame.next(true, 1.5f));
        frame.beginFrame();
        assertEquals(COMBINED, frame.next(false, 1));
    }
}
