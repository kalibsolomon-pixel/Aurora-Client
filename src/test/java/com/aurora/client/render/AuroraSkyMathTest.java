package com.aurora.client.render;

import com.aurora.client.util.PackTweaksMath;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AuroraSkyMathTest {
    @Test void nightUsesUnmodifiedStarLightAndPreservesDaytime() {
        assertEquals(0, AuroraSkyMath.fade(true, 0));
        assertEquals(0.5f, AuroraSkyMath.fade(true, 0.25f));
        assertEquals(1, AuroraSkyMath.fade(true, 0.5f));
        assertEquals(1, AuroraSkyMath.fade(false, 0));
        assertEquals(0, PackTweaksMath.starBrightness(0, 0, 3, true));
        assertEquals(0.35f, PackTweaksMath.starBrightness(0.25f, 0.5f, 1, true));
        assertEquals(0, PackTweaksMath.starBrightness(0.5f, 1, 2, false));
    }

    @Test void motionFreezesInPlaceAndResumesWithoutCatchingUp() {
        var clock = new AuroraSkyMath();
        long t = 1L << 34;
        assertEquals(0, clock.advance(t, 0, 1));
        float phase = clock.advance(t, 0.5f, 1);
        assertEquals(0.0015f, phase, 1e-6f);
        assertEquals(phase, clock.advance(t + 1, 0, 0));
        assertEquals(phase, clock.advance(t + 500, 0, 1));
        assertEquals(phase + 0.006f, clock.advance(t + 501, 0, 2), 1e-6f);
        assertEquals(1, AuroraSkyMath.clamp(Double.NaN));
        assertEquals(2, AuroraSkyMath.clamp(20));
        assertEquals(0, AuroraSkyMath.clamp(-1));
    }
}
