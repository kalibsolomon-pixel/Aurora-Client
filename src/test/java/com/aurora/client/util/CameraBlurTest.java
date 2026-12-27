package com.aurora.client.util;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CameraBlurTest {
    private final CameraBlur blur = new CameraBlur();

    @Test void switchingWorldsOrDisablingEffectsClearsBothVelocityAxes() {
        for (boolean switchWorld : new boolean[]{true, false}) {
            blur.reset();
            blur.update(0, 0, 70, .001, 1920, 1080, .3);
            blur.update(2, 1, 70, .001, 1920, 1080, .3);
            assertTrue(blur.u > 0 && blur.v < 0);
            if (switchWorld) blur.reset();
            else blur.update(4, 2, 70, .001, 1920, 1080, 0);
            assertEquals(0f, blur.u);
            assertEquals(0f, blur.v);
            for (int i = 0; i < 3; i++) {
                blur.update(4, 2, 70, .001, 1920, 1080, .3);
                assertEquals(0f, blur.u);
                assertEquals(0f, blur.v);
            }
        }
    }

    @Test void noBlurAtRestAcrossCutsOrAfterReset() {
        for (float yaw : new float[]{5, 5, 90}) {
            blur.update(yaw, 0, 70, 1./60, 1920, 1080, .8);
            assertEquals(0, blur.u);
        }
        blur.update(95, 0, 70, .3, 1920, 1080, .8);
        assertEquals(0, blur.u);
        blur.reset();
        blur.update(98, 0, 70, .01, 1920, 1080, .8);
        assertEquals(0, blur.u);
    }

    @Test void wrappedYawAndEquivalentVelocitiesMatchAcrossFrameRates() {
        blur.update(179, 0, 70, .01, 1920, 1080, .6);
        blur.update(-179, 2, 70, 1./60, 1920, 1080, .6);
        float u = blur.u;
        assertTrue(u > 0);
        assertEquals(u * 1920, -blur.v * 1080, .001);
        blur.update(-178, 3, 70, 1./120, 1920, 1080, .6);
        assertEquals(u, blur.u, 1e-6);
    }

    @Test void highFrameRateSteadyTurnStaysSmoothAcrossMousePollingGaps() {
        // 3,000 FPS with a 1,000 Hz mouse (one report every 3 frames) at 180 deg/s yaw:
        // must never strobe on/off to zero or spike 3x on report frames.
        double dt = 1.0 / 3000.0;
        float yaw = 0f;
        blur.update(yaw, 0f, 90f, dt, 2560, 1440, 0.15);
        float minU = Float.MAX_VALUE;
        float maxU = 0f;
        for (int frame = 1; frame <= 150; frame++) {
            if (frame % 3 == 0) yaw += 0.18f; // 180 deg/s at 1000 Hz
            blur.update(yaw, 0f, 90f, dt, 2560, 1440, 0.15);
            if (frame >= 90) {
                minU = Math.min(minU, blur.u);
                maxU = Math.max(maxU, blur.u);
            }
        }
        assertTrue(minU > 0f, "Steady turn at 3000 FPS / 1000 Hz must not drop to zero between mouse reports");
        assertTrue(maxU / minU < 1.25f, "Blur amplitude should vary smoothly (< 1.25x), got " + (maxU / minU));

        // Stopping motion clears lingering blur cleanly within ~12 ms.
        for (int frame = 0; frame < 40; frame++) {
            blur.update(yaw, 0f, 90f, dt, 2560, 1440, 0.15);
        }
        assertEquals(0f, blur.u);
        assertEquals(0f, blur.v);
    }

    @Test void largeCutClearsSmoothedVelocityImmediately() {
        double dt = 1.0 / 1000.0;
        float yaw = 0f;
        for (int i = 0; i < 30; i++) {
            yaw += 0.3f;
            blur.update(yaw, 0f, 70f, dt, 1920, 1080, 0.3);
        }
        assertTrue(blur.u > 0f);
        // Teleport/cut > 30 degrees must clear smoothed velocity with no smear tail on the next stationary frame.
        yaw += 45f;
        blur.update(yaw, 0f, 70f, dt, 1920, 1080, 0.3);
        assertEquals(0f, blur.u);
        blur.update(yaw, 0f, 70f, dt, 1920, 1080, 0.3);
        assertEquals(0f, blur.u);
    }
}
