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
        assertEquals(47L, Motion.MICRO_MS);
        assertEquals(30L, Motion.PRESS_MS);
        assertEquals(60L, Motion.RECOVERY_MS);
        assertEquals(50L, Motion.WINDOW_OPEN_MS);
        assertEquals(33L, Motion.WINDOW_CLOSE_MS);
        assertEquals(0.96f, Motion.WINDOW_SCALE_FROM, 1e-6f);
        assertEquals(40L, Motion.OVERLAY_OPEN_MS);
        assertEquals(30L, Motion.OVERLAY_CLOSE_MS);
        assertEquals(53L, Motion.PAGE_MS);
        assertEquals(8f, Motion.PAGE_SLIDE_PX, 1e-6f);
        assertEquals(53L, Motion.EXPAND_MS);
        assertEquals(7L, Motion.STAGGER_STEP_MS);
        assertEquals(8, Motion.STAGGER_MAX_ITEMS);
        assertEquals(60L, Motion.STAGGER_ITEM_MS);
        assertEquals(18f, Motion.OVERSCROLL_MAX_PX, 1e-6f);
    }

    @Test
    void dampedSpringIsFrameRateIndependentAcross60_120_240_360Hz() {
        // 0.05 s is an exact integer frame count at 60 (3), 120 (6), 240 (12), and 360 (18) Hz.
        float at60 = simulateSpring(Motion.SPRING_TOGGLE, 60, 0.05);
        float at120 = simulateSpring(Motion.SPRING_TOGGLE, 120, 0.05);
        float at240 = simulateSpring(Motion.SPRING_TOGGLE, 240, 0.05);
        float at360 = simulateSpring(Motion.SPRING_TOGGLE, 360, 0.05);

        assertTrue(at60 > 0.7f && at60 < 1.1f, "toggle spring should make clear progress by 50 ms: " + at60);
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

    /** Samples {@code wm} every 10 ms (a 100 fps render loop) from {@code fromMs} through {@code toMs}. */
    private static float frames(WindowMotion wm, long fromMs, long toMs) {
        float p = 0f;
        for (long t = fromMs; t <= toMs; t += 10L) p = wm.progress(t * MS, false);
        return p;
    }

    private static float linearFrames(WindowMotion wm, long fromMs, long toMs) {
        float u = 0f;
        for (long t = fromMs; t <= toMs; t += 10L) u = wm.linearProgress(t * MS, false);
        return u;
    }

    @Test
    void windowMotionOpensIn50msClosesIn33msAndFiresCallbackOnce() {
        WindowMotion wm = new WindowMotion();
        wm.beginOpen(0L);
        assertEquals(0f, wm.progress(0L, false), 1e-5f);
        float mid = frames(wm, 10L, 20L);
        assertTrue(mid > 0.5f && mid < 1f, "ease-out open should pass midpoint by 20 ms: " + mid);
        assertEquals(1f, frames(wm, 30L, 50L), 0f);
        assertEquals(1f, WindowMotion.scale(1f), 0f);
        assertEquals(0.96f, WindowMotion.scale(0f), 1e-6f);

        AtomicInteger closed = new AtomicInteger();
        wm.beginClose(200L * MS, false, closed::incrementAndGet);
        // Repeated Escape during close must not double-fire or restart.
        wm.beginClose(210L * MS, false, closed::incrementAndGet);
        assertTrue(wm.isClosing());
        assertEquals(0, closed.get());
        float midClose = frames(wm, 200L, 210L);
        assertTrue(midClose > 0f && midClose < 1f);
        assertEquals(0, closed.get());
        assertEquals(0f, frames(wm, 220L, 240L), 0f);
        assertEquals(1, closed.get(), "close callback must fire exactly once at completion");
        wm.progress(400L * MS, false);
        assertEquals(1, closed.get());
    }

    @Test
    void windowMotionStartsOnTheFirstFrameAndRidesOutHitches() {
        // A slow init(): the first frame arrives 150 ms after beginOpen and still shows the start.
        WindowMotion wm = new WindowMotion(Motion.GENIE_OPEN_MS, Motion.GENIE_CLOSE_MS);
        wm.beginOpen(0L);
        assertEquals(0f, wm.linearProgress(150L * MS, false), 0f, "the clock starts on the first drawn frame");

        // A 120 ms hitch frame advances the motion by one capped step, not by the whole stall.
        float before = wm.linearProgress(166L * MS, false);
        float after = wm.linearProgress(286L * MS, false);
        float cap = (float) WindowMotion.MAX_FRAME_STEP_NS / (Motion.GENIE_OPEN_MS * MS);
        assertEquals(before + cap, after, 1e-4f, "a hitch delays the motion instead of jumping it");
        assertEquals(1f, linearFrames(wm, 296L, 600L), 0f);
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
        float midDx = pt.offsetX(25L * MS, false);
        float endDx = pt.offsetX(Motion.PAGE_MS * MS, false);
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

        // At 4 ms: item 0 has started; item 1 (starts at 7 ms) is still at 0; item 8+ is immediately settled (1f).
        float p0 = lm.staggerProgress(0, 4L * MS, false);
        float p1 = lm.staggerProgress(1, 4L * MS, false);
        float p8 = lm.staggerProgress(8, 4L * MS, false);
        assertTrue(p0 > 0f && p0 < 1f);
        assertEquals(0f, p1, 0f);
        assertEquals(1f, p8, 0f);
        assertEquals(0f, lm.staggerOffsetY(8, 4L * MS, false), 0f);
        assertEquals(0f, lm.staggerOffsetY(0, 4L * MS, true), 0f);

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
    void listMotionReflowRectMorphsAllFourAxesWithScrollRebaseAndOffscreenClamp() {
        ListMotion lm = new ListMotion();
        float[] rect = new float[4];

        // First sight snaps to Grid tile rect.
        lm.reflowRect("crosshair", 140f, 300f, 110f, 70f, 0L, false, rect);
        assertEquals(140f, rect[0], 0f);
        assertEquals(300f, rect[1], 0f);
        assertEquals(110f, rect[2], 0f);
        assertEquals(70f, rect[3], 0f);

        // Scroll anchor rebase shifts unscrolled Y cleanly before switching to List row.
        lm.shiftY(-200f);
        lm.reflowRect("crosshair", 20f, 100f, 480f, 36f, 16L * MS, false, rect);
        assertTrue(rect[0] < 140f && rect[0] > 20f, "x glides smoothly toward list left: " + rect[0]);
        assertEquals(100f, rect[1], 0.01f, "scroll-rebased card stays visually anchored on Y");
        assertTrue(rect[2] > 110f && rect[2] < 480f, "width morphs smoothly instead of snapping: " + rect[2]);
        assertTrue(rect[3] < 70f && rect[3] > 36f, "height morphs smoothly instead of snapping: " + rect[3]);

        // Critically damped reflow should settle cleanly with no width overshoot past 480.
        long t = 16L * MS;
        for (int i = 0; i < 60; i++) {
            t += 16L * MS;
            lm.reflowRect("crosshair", 20f, 100f, 480f, 36f, t, false, rect);
            assertTrue(rect[2] <= 480.5f, "critically damped reflow must not overshoot width: " + rect[2]);
        }
        assertEquals(480f, rect[2], 0.2f);
        assertEquals(36f, rect[3], 0.2f);

        // Far offscreen card clamped to viewport edge before entering.
        lm.reflowRect("far-card", 20f, 1200f, 480f, 36f, t, false, rect);
        lm.clampOffscreenOrigin("far-card", 120f, 36f, 80f, 400f);
        lm.reflowRect("far-card", 20f, 120f, 480f, 36f, t + 16L * MS, false, rect);
        assertTrue(rect[1] <= 440f, "entering offscreen card should start near viewport edge, not y=1200: " + rect[1]);
    }

    @Test
    void genieTransitionFunnelsGridCardsAndUnfurlsListRows() {
        GenieTransition.Rect target = new GenieTransition.Rect(160f, 40f, 520f, 380f);
        GenieTransition.Rect gridCard = new GenieTransition.Rect(220f, 180f, 110f, 70f);
        GenieTransition.Rect listRow = new GenieTransition.Rect(180f, 260f, 460f, 36f);
        GenieTransition.Pose pose = new GenieTransition.Pose();

        // Grid maximize: u=0 sits on anchor card, u=1 sits on exact target window.
        GenieTransition.evaluate(true, 0f, gridCard, target, pose);
        assertEquals(gridCard.x(), pose.x, 1e-3f);
        assertEquals(gridCard.y(), pose.y, 1e-3f);
        assertEquals(gridCard.w(), pose.w, 1e-3f);
        assertEquals(gridCard.h(), pose.h, 1e-3f);
        assertEquals(0f, pose.frameAlpha, 1e-5f);

        // Mid-maximize on Grid: vertical expansion leads horizontal unfold.
        GenieTransition.evaluate(true, 0.35f, gridCard, target, pose);
        float openWidthFrac = (pose.w - gridCard.w()) / (target.w() - gridCard.w());
        float openHeightFrac = (pose.h - gridCard.h()) / (target.h() - gridCard.h());
        assertTrue(openHeightFrac > openWidthFrac,
                "maximize should rise vertically ahead of width unfold: h=" + openHeightFrac + " w=" + openWidthFrac);

        // Mid-minimize on Grid (macOS Genie): horizontal funnel leads vertical tuck.
        GenieTransition.evaluate(false, 0.55f, gridCard, target, pose);
        float closeWidthRemaining = (pose.w - gridCard.w()) / (target.w() - gridCard.w());
        float closeHeightRemaining = (pose.h - gridCard.h()) / (target.h() - gridCard.h());
        assertTrue(closeWidthRemaining < closeHeightRemaining,
                "minimize should funnel width inward ahead of vertical collapse: w=" + closeWidthRemaining + " h=" + closeHeightRemaining);

        // List row maximize: width aligns ahead of vertical unfurl.
        GenieTransition.evaluate(true, 0.35f, listRow, target, pose);
        float listWFrac = (pose.w - listRow.w()) / (target.w() - listRow.w());
        float listHFrac = (pose.h - listRow.h()) / (target.h() - listRow.h());
        assertTrue(listWFrac > listHFrac, "list maximize should align width quickly while unfurling height");

        // Settled pose and parent recede bounds.
        GenieTransition.evaluate(true, 1f, gridCard, target, pose);
        assertEquals(target.x(), pose.x, 0f);
        assertEquals(target.w(), pose.w, 0f);
        assertEquals(1f, pose.frameAlpha, 0f);
        assertEquals(1f, GenieTransition.parentRecedeScale(0f), 1e-6f);
        assertTrue(GenieTransition.parentRecedeScale(1f) < 1f && GenieTransition.parentRecedeScale(1f) > 0.95f);

        // Custom-duration WindowMotion linear progress + mid-open interruption.
        WindowMotion genieMotion = new WindowMotion(Motion.GENIE_OPEN_MS, Motion.GENIE_CLOSE_MS);
        genieMotion.beginOpen(0L);
        long half = Motion.GENIE_OPEN_MS / 2;
        genieMotion.linearProgress(0L, false);
        float expectedMid = half / (float) Motion.GENIE_OPEN_MS;
        assertEquals(expectedMid, genieMotion.linearProgress(half * MS, false), 1e-4f);
        AtomicInteger closed = new AtomicInteger();
        genieMotion.beginClose(half * MS, false, closed::incrementAndGet);
        assertEquals(expectedMid, genieMotion.linearProgress(half * MS, false), 1e-4f, "interrupting mid-open reverses without jump");
        assertEquals(0f, linearFrames(genieMotion, half + 10L, 400L), 1e-4f);
        assertEquals(1, closed.get());
    }

    @Test
    void genieTransitionLeavesAndSettlesWithoutJumps() {
        GenieTransition.Rect target = new GenieTransition.Rect(160f, 40f, 520f, 380f);
        GenieTransition.Rect gridCard = new GenieTransition.Rect(220f, 180f, 110f, 70f);
        GenieTransition.Pose pose = new GenieTransition.Pose();
        float frame = (1000f / 180f) / Motion.GENIE_OPEN_MS;

        // First 60 fps frame of a maximize: the window has only begun to leave the card.
        GenieTransition.evaluate(true, frame, gridCard, target, pose);
        float firstH = (pose.h - gridCard.h()) / (target.h() - gridCard.h());
        float firstW = (pose.w - gridCard.w()) / (target.w() - gridCard.w());
        assertTrue(firstH < 0.10f && firstW < 0.10f, "first frame jumps: h=" + firstH + " w=" + firstW);

        // Last frame before settling: the width (the trailing axis) is still visibly moving, not
        // stalled, and lands within a few px of rest.
        GenieTransition.evaluate(true, 1f - frame, gridCard, target, pose);
        float gapW = target.w() - pose.w;
        assertTrue(gapW > 0.5f && gapW < 8f, "last-frame gap to the settled window: " + gapW);
        // The motion is spread over the transition, not packed into its first frames.
        GenieTransition.evaluate(true, 0.25f, gridCard, target, pose);
        float quarterH = (pose.h - gridCard.h()) / (target.h() - gridCard.h());
        assertTrue(quarterH > 0.15f && quarterH < 0.75f, "a quarter in: " + quarterH);

        // Minimize leaves the settled window gently and lands in the slot without a jump.
        GenieTransition.evaluate(false, 1f - frame, gridCard, target, pose);
        float closeFirstW = (target.w() - pose.w) / (target.w() - gridCard.w());
        assertTrue(closeFirstW < 0.05f, "minimize first frame width change: " + closeFirstW);
        GenieTransition.evaluate(false, frame, gridCard, target, pose);
        float lastH = (pose.h - gridCard.h()) / (target.h() - gridCard.h());
        assertTrue(lastH < 0.05f, "minimize last frame remaining height: " + lastH);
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
