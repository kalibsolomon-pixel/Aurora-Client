package com.aurora.client.util;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CameraBlurTest {
    private final CameraBlur blur = new CameraBlur();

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
}
