package com.aurora.client.ui.util;

import com.aurora.client.config.AuroraConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TransitionSpeedTest {
    @Test void controlsAndWindowRespectInstantAndReducedMotion() {
        var cfg = AuroraConfig.get();
        var previous = cfg.transitionSpeed;
        boolean reduced = cfg.reducedMotion;
        try {
            cfg.reducedMotion = false;
            cfg.transitionSpeed = AuroraConfig.TransitionSpeed.RELAXED;
            var t = new TimedTransition(100, CubicBezier.EASE, 0);
            t.update(1, 0);
            assertTrue(t.isAnimating(110_000_000));
            assertFalse(t.isAnimating(150_000_000));
            cfg.transitionSpeed = AuroraConfig.TransitionSpeed.INSTANT;
            var window = new WindowMotion();
            window.beginOpen(0);
            assertEquals(1f, window.progress(0, false));
            assertEquals(0f, t.update(0, 160_000_000));
            cfg.transitionSpeed = AuroraConfig.TransitionSpeed.NORMAL;
            cfg.reducedMotion = true;
            var page = new PageTransition();
            page.trigger(1, 0);
            assertEquals(0f, page.offsetX(0, false));
        } finally {
            cfg.transitionSpeed = previous;
            cfg.reducedMotion = reduced;
        }
    }
}
