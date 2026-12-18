package com.aurora.client.util;

import com.aurora.client.config.AuroraConfig;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AnimationCurvesTest {
    @Test void asymmetricSwingsAreMonotoneAndKeepVanillaEndpoints() {
        var cfg = AuroraConfig.get();
        var original = cfg.swingAnimationCurve;
        boolean enabled = cfg.smoothAnimationsEnabled;
        try {
            cfg.smoothAnimationsEnabled = true;
            for (var curve : new AuroraConfig.AnimationCurve[]{AuroraConfig.AnimationCurve.QUICK_STRIKE,
                    AuroraConfig.AnimationCurve.HEAVY_STRIKE}) {
                cfg.swingAnimationCurve = curve;
                float previous = AnimationCurves.applySwing(0);
                assertEquals(0, previous);
                for (int i = 1; i <= 1000; i++) {
                    float next = AnimationCurves.applySwing(i / 1000f);
                    assertTrue(next >= previous && next <= 1);
                    previous = next;
                }
                assertEquals(1, previous);
                assertEquals(curve == AuroraConfig.AnimationCurve.QUICK_STRIKE, AnimationCurves.applySwing(.5f) > .5f);
            }
            cfg.smoothAnimationsEnabled = false;
            assertEquals(.35f, AnimationCurves.applySwing(.35f));
        } finally {
            cfg.swingAnimationCurve = original;
            cfg.smoothAnimationsEnabled = enabled;
        }
    }
}
