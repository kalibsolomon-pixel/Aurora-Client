package com.aurora.client.ui.util;

import com.aurora.client.SourceTree;
import com.aurora.client.util.SmoothScroll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Behavioral and source-contract coverage for Aurora's unified motion tokens,
 * analytic damped springs, window/page/list motion, and rubber-band scrolling
 * (design language §9).
 */
class MotionAndSpringsTest {

    private static final long MS = 1_000_000L;

    @Test
    void motionTokensMatchDesignLanguageContract() {
        assertEquals(140L, Motion.MICRO_MS);
        assertEquals(90L, Motion.PRESS_MS);
        assertEquals(180L, Motion.RECOVERY_MS);
        assertEquals(180L, Motion.WINDOW_OPEN_MS);
        assertEquals(120L, Motion.WINDOW_CLOSE_MS);
        assertEquals(0.96f, Motion.WINDOW_SCALE_FROM, 1e-6f);
        assertEquals(120L, Motion.OVERLAY_OPEN_MS);
        assertEquals(90L, Motion.OVERLAY_CLOSE_MS);
        assertEquals(160L, Motion.PAGE_MS);
        assertEquals(8f, Motion.PAGE_SLIDE_PX, 1e-6f);
        assertEquals(160L, Motion.EXPAND_MS);
        assertEquals(20L, Motion.STAGGER_STEP_MS);
        assertEquals(8, Motion.STAGGER_MAX_ITEMS);
        assertEquals(180L, Motion.STAGGER_ITEM_MS);
        assertEquals(18f, Motion.OVERSCROLL_MAX_PX, 1e-6f);
    }

    @Test
    void dampedSpringIsFrameRateIndependentAcross60_120_240_360Hz() {
        // 0.15 s is an exact integer frame count at 60 (9), 120 (18), 240 (36), and 360 (54) Hz.
        float at60 = simulateSpring(Motion.SPRING_TOGGLE, 60, 0.15);
        float at120 = simulateSpring(Motion.SPRING_TOGGLE, 120, 0.15);
        float at240 = simulateSpring(Motion.SPRING_TOGGLE, 240, 0.15);
        float at360 = simulateSpring(Motion.SPRING_TOGGLE, 360, 0.15);

        assertTrue(at60 > 0.7f && at60 < 1.1f, "toggle spring should make clear progress by 150 ms: " + at60);
        assertEquals(at60, at120, 1e-4f, "60 Hz vs 120 Hz trajectory must match");
        assertEquals(at60, at240, 1e-4f, "60 Hz vs 240 Hz trajectory must match");
        assertEquals(at60, at360, 1e-4f, "60 Hz vs 360 Hz trajectory must match");
    }

    @Test
    void dampedSpringSettlesExactlyAndHonoursReducedMotion() {
        DampedSpring spring = new DampedSpring(Motion.SPRING_TOGGLE, 0f);
        spring.update(0f, 0L, false);
        long t = 0L;
        for (int i = 1; i <= 120; i++) {
            t += 10L * MS;
            spring.update(1f, t, false);
        }
        assertTrue(spring.isSettled(), "spring should settle cleanly within 1.2 s");
        assertEquals(1f, spring.value(), 0f);
        assertEquals(0f, spring.velocity(), 0f);

        DampedSpring reduced = new DampedSpring(Motion.SPRING_TOGGLE, 0f);
        assertEquals(1f, reduced.update(1f, 100L * MS, true), 0f);
        assertTrue(reduced.isSettled());
        assertEquals(0f, reduced.velocity(), 0f);
    }

    @Test
    void criticallyDampedOverscrollSpringReturnsWithoutReboundBounce() {
        DampedSpring os = new DampedSpring(Motion.SPRING_OVERSCROLL, 0f);
        os.update(0f, 0L, false);
        os.displace(14f, 0L);
        long t = 0L;
        for (int i = 0; i < 120; i++) {
            t += 8L * MS;
            float v = os.update(0f, t, false);
            assertTrue(v >= -0.05f, "overscroll spring must not bounce past 0: " + v);
        }
        assertTrue(os.isSettled());
        assertEquals(0f, os.value(), 0f);
    }

    @Test
    void windowMotionOpensIn180msClosesIn120msAndFiresCallbackOnce() {
        WindowMotion wm = new WindowMotion();
        wm.beginOpen(0L);
        assertEquals(0f, wm.progress(0L, false), 1e-5f);
        float mid = wm.progress(90L * MS, false);
        assertTrue(mid > 0.5f && mid < 1f, "ease-out open should pass midpoint by 90 ms: " + mid);
        assertEquals(1f, wm.progress(180L * MS, false), 0f);
        assertEquals(1f, WindowMotion.scale(1f), 0f);
        assertEquals(0.96f, WindowMotion.scale(0f), 1e-6f);

        AtomicInteger closed = new AtomicInteger();
        wm.beginClose(200L * MS, false, closed::incrementAndGet);
        // Repeated Escape during close must not double-fire or restart.
        wm.beginClose(210L * MS, false, closed::incrementAndGet);
        assertTrue(wm.isClosing());
        assertEquals(0, closed.get());
        float midClose = wm.progress(260L * MS, false);
        assertTrue(midClose > 0f && midClose < 1f);
        assertEquals(0, closed.get());
        assertEquals(0f, wm.progress(320L * MS, false), 0f);
        assertEquals(1, closed.get(), "close callback must fire exactly once at completion");
        wm.progress(400L * MS, false);
        assertEquals(1, closed.get());
    }

    @Test
    void windowMotionSnapsUnderReducedMotion() {
        WindowMotion wm = new WindowMotion();
        wm.beginOpen(0L);
        assertEquals(1f, wm.progress(0L, true), 0f);
        AtomicInteger closed = new AtomicInteger();
        wm.beginClose(10L * MS, true, closed::incrementAndGet);
        assertEquals(1, closed.get(), "reduced motion must close immediately");
    }

    @Test
    void pageTransitionSlidesDirectionallyAndHonoursReducedMotion() {
        PageTransition pt = new PageTransition();
        assertEquals(0f, pt.offsetX(0L, false), 0f);

        pt.trigger(+1, 0L);
        float startDx = pt.offsetX(0L, false);
        float midDx = pt.offsetX(80L * MS, false);
        float endDx = pt.offsetX(160L * MS, false);
        assertEquals(8f, startDx, 1e-5f);
        assertTrue(midDx > 0f && midDx < 8f);
        assertEquals(0f, endDx, 0f);

        pt.trigger(-1, 200L * MS);
        assertEquals(-8f, pt.offsetX(200L * MS, false), 1e-5f);
        assertEquals(0f, pt.offsetX(210L * MS, true), 0f);
    }

    @Test
    void listMotionCapsStaggerAtEightItemsAndGlidesReflow() {
        ListMotion lm = new ListMotion();
        lm.beginStagger(0L);

        // At 10 ms: item 0 has started; item 1 (starts at 20 ms) is still at 0; item 8+ is immediately settled (1f).
        float p0 = lm.staggerProgress(0, 10L * MS, false);
        float p1 = lm.staggerProgress(1, 10L * MS, false);
        float p8 = lm.staggerProgress(8, 10L * MS, false);
        assertTrue(p0 > 0f && p0 < 1f);
        assertEquals(0f, p1, 0f);
        assertEquals(1f, p8, 0f);
        assertEquals(0f, lm.staggerOffsetY(8, 10L * MS, false), 0f);
        assertEquals(0f, lm.staggerOffsetY(0, 10L * MS, true), 0f);

        // Reflow: first sight snaps; subsequent target move glides smoothly.
        float[] delta = new float[2];
        lm.reflowDelta("card-a", 10f, 20f, 0L, false, delta);
        assertEquals(0f, delta[0], 0f);
        assertEquals(0f, delta[1], 0f);

        lm.reflowDelta("card-a", 110f, 20f, 16L * MS, false, delta);
        assertTrue(delta[0] < 0f && delta[0] > -100f, "card should glide from old X toward new X: " + delta[0]);
        assertEquals(0f, delta[1], 1e-4f);

        // Reduced motion snaps reflow delta to zero immediately.
        lm.reflowDelta("card-a", 110f, 20f, 32L * MS, true, delta);
        assertEquals(0f, delta[0], 0f);
        assertEquals(0f, delta[1], 0f);

        // Retaining keys drops stale entries.
        lm.reflowDelta("card-b", 50f, 50f, 32L * MS, false, delta);
        assertEquals(2, lm.trackedCount());
        lm.retainReflowKeys(Set.of("card-a"));
        assertEquals(1, lm.trackedCount());
    }

    @Test
    void smoothScrollRubberBandStretchesBoundedlyAndSnapsOnReducedMotion() {
        SmoothScroll scroll = new SmoothScroll(60.0).boundedMotion().rubberBand();
        scroll.advance(200);
        // Wheel up while already at top (0): current stays clamped at 0, overscroll stretches negative.
        scroll.wheel(1.0, 30.0, 200.0);
        assertEquals(0.0, scroll.current(), 0.0);
        assertTrue(scroll.overscrollOffset() < 0f, "wheeling past top should stretch overscroll negative");
        assertTrue(Math.abs(scroll.overscrollOffset()) <= Motion.OVERSCROLL_MAX_PX);

        // Repeated wheels stay capped within OVERSCROLL_MAX_PX.
        for (int i = 0; i < 20; i++) scroll.wheel(1.0, 30.0, 200.0);
        assertTrue(Math.abs(scroll.overscrollOffset()) <= Motion.OVERSCROLL_MAX_PX + 1e-4f);

        // Reduced motion clears overscroll immediately.
        scroll.reducedMotion(true);
        assertEquals(0f, scroll.overscrollOffset(), 0f);
        scroll.wheel(1.0, 30.0, 200.0);
        assertEquals(0f, scroll.overscrollOffset(), 0f);
    }

    @Test
    void noLegacy120msHoverTimedTransitionsRemainInSharedUi() throws IOException {
        Path shared = SourceTree.resolve("adapters/shared/src/client/java");
        try (Stream<Path> walk = Files.walk(shared)) {
            for (Path p : walk.filter(f -> f.toString().endsWith(".java")).toList()) {
                String src = Files.readString(p);
                assertFalse(src.contains("new TimedTransition(120,"),
                        "120 ms TimedTransition literal must use Motion.MICRO_MS in " + p.getFileName());
                assertFalse(src.contains("new com.aurora.client.ui.util.TimedTransition(120,"),
                        "120 ms TimedTransition literal must use Motion.MICRO_MS in " + p.getFileName());
                assertFalse(src.contains("TimedTransition(\n            120,"),
                        "120 ms TimedTransition literal must use Motion.MICRO_MS in " + p.getFileName());
            }
        }
    }

    private static float simulateSpring(Motion.SpringSpec spec, int hz, double totalSeconds) {
        DampedSpring s = new DampedSpring(spec, 0f);
        long now = 0L;
        s.update(0f, now, false);
        int frames = (int) Math.round(hz * totalSeconds);
        long stepNs = Math.round(1_000_000_000.0 / hz);
        for (int i = 0; i < frames; i++) {
            now += stepNs;
            s.update(1f, now, false);
        }
        return s.value();
    }
}
