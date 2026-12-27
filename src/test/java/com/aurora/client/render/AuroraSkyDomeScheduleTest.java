package com.aurora.client.render;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AuroraSkyDomeScheduleTest {

    @Test
    void coldStartBakesTwoKeysThenSlicesThirdSlotWithoutEverBakingSampledSlots() {
        var sched = new AuroraSkyDomeSchedule();
        float dPhase = 0.001f; // ~60 fps at speed 1.0 (0.06 rad/s)
        float phase = 0f;

        var first = sched.advance(phase, 1.0f, 1, 0, 1.0f, 0.0013f, true);
        assertTrue(first.valid);
        assertEquals(4096, first.width);
        assertEquals(AuroraSkyDomeSchedule.DOME_HEIGHT, first.height);
        assertEquals(2, first.bakeCount);
        assertEquals(0, first.prevSlot);
        assertEquals(1, first.currSlot);
        assertEquals(0f, first.blend, 1e-6f);
        assertTrue(first.bake0.clearTarget && first.bake1.clearTarget);
        assertEquals(0, first.bake0.colStart);
        assertEquals(4096, first.bake0.colEnd);

        int zeroBakeFrames = 0;
        int swaps = 0;
        int prevCurr = first.currSlot;
        for (int f = 1; f <= 120; f++) {
            phase = AuroraSkyDomeSchedule.wrapPhase(phase + dPhase);
            var plan = sched.advance(phase, 1.0f, 1, 0, 1.0f, 0.0013f, true);
            assertTrue(plan.valid);
            assertTrue(plan.blend >= 0f && plan.blend <= 1f);
            assertNotEquals(plan.prevSlot, plan.currSlot);
            if (plan.bakeCount == 0) {
                zeroBakeFrames++;
            } else if (plan.currSlot == prevCurr) {
                assertEquals(1, plan.bakeCount);
                assertNotEquals(plan.bake0.slot, plan.prevSlot);
                assertNotEquals(plan.bake0.slot, plan.currSlot);
                assertTrue(plan.bake0.colEnd > plan.bake0.colStart);
            } else {
                swaps++;
                prevCurr = plan.currSlot;
            }
        }
        assertTrue(swaps >= 5, "Should advance through multiple keyframes smoothly");
        assertTrue(zeroBakeFrames > 0, "Should finish slices ahead of swap and skip baking on idle frames");
    }

    @Test
    void phaseWrapAcrossTwoPiStaysContinuousWithoutColdResync() {
        var sched = new AuroraSkyDomeSchedule();
        float phase = AuroraSkyDomeSchedule.TWO_PI - 0.010f;
        sched.advance(phase, 1.0f, 1, 0, 1.0f, 0.0013f, true);

        for (int f = 0; f < 40; f++) {
            phase = AuroraSkyDomeSchedule.wrapPhase(phase + 0.001f);
            var plan = sched.advance(phase, 1.0f, 1, 0, 1.0f, 0.0013f, true);
            assertTrue(plan.valid);
            assertTrue(plan.bakeCount <= 1, "Wrap across 2*pi should not trigger 2-key cold resync at step " + f);
            assertTrue(plan.blend >= 0f && plan.blend <= 1f);
        }
    }

    @Test
    void hiddenSkyNeverBakesEvenAcrossLongIntervalsThenResyncsOnce() {
        var sched = new AuroraSkyDomeSchedule();
        // Cold start while hidden produces zero bakes and invalid plan
        var coldHidden = sched.advance(0.1f, 1.0f, 2, 0, 1.0f, 0.0013f, false);
        assertFalse(coldHidden.valid);
        assertEquals(0, coldHidden.bakeCount);

        // Become visible: cold start
        var init = sched.advance(0.1f, 1.0f, 2, 0, 1.0f, 0.0013f, true);
        assertTrue(init.valid);
        assertEquals(2, init.bakeCount);

        // Look down for 10 seconds (600 frames at 60 fps, advancing 0.60 rad) -> ZERO bakes!
        float phase = 0.1f;
        for (int f = 0; f < 600; f++) {
            phase = AuroraSkyDomeSchedule.wrapPhase(phase + 0.001f);
            var hidden = sched.advance(phase, 1.0f, 2, 0, 1.0f, 0.0013f, false);
            assertTrue(hidden.valid);
            assertEquals(0, hidden.bakeCount, "Hidden sky must emit 0 bakes at frame " + f);
            assertTrue(hidden.blend >= 0f && hidden.blend <= 1f);
        }

        // Look back up: single clean resync
        phase = AuroraSkyDomeSchedule.wrapPhase(phase + 0.001f);
        var resumed = sched.advance(phase, 1.0f, 2, 0, 1.0f, 0.0013f, true);
        assertTrue(resumed.valid);
        assertEquals(2, resumed.bakeCount);
        assertEquals(0f, resumed.blend, 1e-6f);
    }

    @Test
    void unfreezeAndGlowDragResumeWithoutStallOrJump() {
        var sched = new AuroraSkyDomeSchedule();
        // Frozen at phase 1.5
        var first = sched.advance(1.5f, 1.0f, 1, 0, 0.0f, 0.0013f, true);
        assertTrue(first.valid);
        assertEquals(1, first.bakeCount);
        assertEquals(first.prevSlot, first.currSlot);

        for (int f = 0; f < 20; f++) {
            var idle = sched.advance(1.5f, 1.0f, 1, 0, 0.0f, 0.0013f, true);
            assertEquals(0, idle.bakeCount);
        }

        // Unfreeze speed 0 -> 1.0: frame 1 must start crossfading immediately (no 12-frame stall!)
        float phase = 1.501f;
        var resume = sched.advance(phase, 1.0f, 1, 0, 1.0f, 0.0013f, true);
        assertTrue(resume.valid);
        assertNotEquals(resume.prevSlot, resume.currSlot);
        assertTrue(resume.blend > 0f && resume.blend < 0.25f, "Blend should advance smoothly on frame 1: " + resume.blend);
        float prevBlend = resume.blend;
        for (int f = 0; f < 10; f++) {
            phase += 0.001f;
            var step = sched.advance(phase, 1.0f, 1, 0, 1.0f, 0.0013f, true);
            assertTrue(step.blend >= prevBlend, "Blend should advance monotonically");
            assertTrue(step.blend - prevBlend < 0.15f, "Blend should never jump");
            prevBlend = step.blend;
        }

        // Glow drag uses 1 single-key bake per frame, then resumes smoothly when drag stops
        var drag1 = sched.advance(phase + 0.001f, 1.15f, 1, 0, 1.0f, 0.0013f, true);
        assertEquals(1, drag1.bakeCount);
        assertEquals(drag1.prevSlot, drag1.currSlot);
        var settled = sched.advance(phase + 0.002f, 1.15f, 1, 0, 1.0f, 0.0013f, true);
        assertNotEquals(settled.prevSlot, settled.currSlot);
        assertTrue(settled.blend > 0f && settled.blend < 0.25f);
    }

    @Test
    void perKeyPixelRadStaysFrozenAcrossSlicesAndZeroGlowSkipsBake() {
        var sched = new AuroraSkyDomeSchedule();
        var zeroGlow = sched.advance(0.5f, 0.0f, 1, 0, 1.0f, 0.0013f, true);
        assertFalse(zeroGlow.valid);
        assertEquals(0, zeroGlow.bakeCount);

        sched.advance(0.5f, 1.0f, 1, 0, 1.0f, 0.00130f, true);
        float expectedRad = Float.NaN;
        for (int f = 1; f <= 10; f++) {
            // Slight (<15%) drift in live pixelRad mid-keyframe must not alter baked slice pixelRad
            float liveRad = 0.00130f * (1.0f + 0.01f * f);
            var plan = sched.advance(0.5f + f * 0.001f, 1.0f, 1, 0, 1.0f, liveRad, true);
            if (plan.bakeCount > 0) {
                if (Float.isNaN(expectedRad)) expectedRad = plan.bake0.pixelRad;
                assertEquals(expectedRad, plan.bake0.pixelRad, 1e-7f,
                        "Every slice of a keyframe must use the same frozen pixelRad");
            }
        }
        assertFalse(Float.isNaN(expectedRad));
    }

    @Test
    void frozenWhileHiddenResyncsSingleKeyOnReturn() {
        var sched = new AuroraSkyDomeSchedule();
        var init = sched.advance(0.1f, 1.0f, 1, 0, 1.0f, 0.0013f, true);
        assertTrue(init.valid);

        // Hide sky while phase advances far past cached interval
        for (int f = 1; f <= 60; f++) {
            var hidden = sched.advance(0.1f + f * 0.01f, 1.0f, 1, 0, 1.0f, 0.0013f, false);
            assertEquals(0, hidden.bakeCount);
        }

        // Freeze (speed 0) and look back up at phase 0.7: must resync single key at 0.7, not stale 0.116
        var resync = sched.advance(0.7f, 1.0f, 1, 0, 0.0f, 0.0013f, true);
        assertTrue(resync.valid);
        assertEquals(1, resync.bakeCount);
        assertEquals(resync.prevSlot, resync.currSlot);
        assertEquals(0.7f, resync.bake0.phase, 1e-5f);
        assertEquals(0f, resync.blend, 1e-6f);

        // Subsequent frozen frames emit 0 bakes
        for (int f = 0; f < 10; f++) {
            var frozen = sched.advance(0.7f, 1.0f, 1, 0, 0.0f, 0.0013f, true);
            assertEquals(0, frozen.bakeCount);
        }

        // Unfreezing resumes smoothly from 0.7 with no jump
        var resumed = sched.advance(0.701f, 1.0f, 1, 0, 1.0f, 0.0013f, true);
        assertNotEquals(resumed.prevSlot, resumed.currSlot);
        assertTrue(resumed.blend > 0f && resumed.blend < 0.25f);
    }

    @Test
    void ultraUsesTighterPhaseGapAtNormalFpsAndAdaptsUnderLowFpsOrHighSpeed() {
        // 60 and 240 fps at speed 1.0 preserve the crisp 0.008 rad ULTRA cadence (~7.5 full bakes/sec)
        for (int fps : new int[]{60, 240}) {
            var sched = new AuroraSkyDomeSchedule();
            float dPhase = 0.06f / fps;
            float phase = 0f;
            sched.advance(phase, 1.0f, 2, 0, 1.0f, 0.0013f, true);

            double totalColumnsBaked = 0;
            int frames = fps * 2;
            for (int f = 0; f < frames; f++) {
                phase = AuroraSkyDomeSchedule.wrapPhase(phase + dPhase);
                var plan = sched.advance(phase, 1.0f, 2, 0, 1.0f, 0.0013f, true);
                assertTrue(plan.valid);
                assertTrue(plan.bakeCount <= 1, "Steady playback at " + fps + " fps should not cold-resync");
                if (plan.bakeCount == 1) {
                    totalColumnsBaked += (plan.bake0.colEnd - plan.bake0.colStart);
                }
            }
            double fullBakesPerSec = (totalColumnsBaked / AuroraSkyDomeSchedule.domeWidth(2)) / 2.0;
            assertTrue(fullBakesPerSec >= 6.0 && fullBakesPerSec <= 10.0,
                    "Unexpected ULTRA bake rate at " + fps + " fps: " + fullBakesPerSec);
        }

        // Low FPS + high drift speed stress sweep (10..60 fps x speed 1.0..2.0):
        // average full bakes per frame stays bounded and zero double-bake coldSyncs occur after warm-up.
        int[] fpsList = {10, 20, 30, 60};
        float[] speeds = {1.0f, 2.0f};
        for (int fps : fpsList) {
            for (float speed : speeds) {
                var sched = new AuroraSkyDomeSchedule();
                float dPhase = (0.06f * speed) / fps;
                float phase = 0f;
                sched.advance(phase, 1.0f, 2, 0, speed, 0.0013f, true);

                double totalCols = 0;
                int doubleBakeFrames = 0;
                int totalFrames = fps * 10; // 10 simulated seconds
                int warmup = 10;
                for (int f = 0; f < totalFrames; f++) {
                    phase = AuroraSkyDomeSchedule.wrapPhase(phase + dPhase);
                    var plan = sched.advance(phase, 1.0f, 2, 0, speed, 0.0013f, true);
                    assertTrue(plan.valid);
                    if (f >= warmup) {
                        if (plan.bakeCount > 1) doubleBakeFrames++;
                        if (plan.bakeCount >= 1) totalCols += (plan.bake0.colEnd - plan.bake0.colStart);
                        if (plan.bakeCount >= 2) totalCols += (plan.bake1.colEnd - plan.bake1.colStart);
                    }
                }
                double avgBakesPerFrame = (totalCols / AuroraSkyDomeSchedule.domeWidth(2)) / (totalFrames - warmup);
                double maxAllowed = fps <= 10 ? 0.22 : 0.16;
                assertEquals(0, doubleBakeFrames,
                        "Double-bake frames at " + fps + " fps speed=" + speed);
                assertTrue(avgBakesPerFrame <= maxAllowed,
                        "Avg bakes/frame too high at " + fps + " fps speed=" + speed + ": " + avgBakesPerFrame);
            }
        }
    }

    @Test
    void singleHitchSpikeDoesNotWidenKeyframeGapForSeconds() {
        var sched = new AuroraSkyDomeSchedule();
        float dPhase = 0.001f; // 60 fps, speed 1.0
        float phase = 0f;
        sched.advance(phase, 1.0f, 2, 0, 1.0f, 0.0013f, true);
        for (int f = 0; f < 30; f++) {
            phase = AuroraSkyDomeSchedule.wrapPhase(phase + dPhase);
            sched.advance(phase, 1.0f, 2, 0, 1.0f, 0.0013f, true);
        }
        // Inject a single 300 ms hitch (0.018 rad jump)
        phase = AuroraSkyDomeSchedule.wrapPhase(phase + 0.018f);
        sched.advance(phase, 1.0f, 2, 0, 1.0f, 0.0013f, true);

        // Resume 60 fps; within 15 frames the keyframe gap must already be back near nominal 0.009 rad
        for (int f = 0; f < 15; f++) {
            phase = AuroraSkyDomeSchedule.wrapPhase(phase + dPhase);
            sched.advance(phase, 1.0f, 2, 0, 1.0f, 0.0013f, true);
        }
        double totalCols = 0;
        for (int f = 0; f < 60; f++) {
            phase = AuroraSkyDomeSchedule.wrapPhase(phase + dPhase);
            var plan = sched.advance(phase, 1.0f, 2, 0, 1.0f, 0.0013f, true);
            if (plan.bakeCount >= 1) totalCols += (plan.bake0.colEnd - plan.bake0.colStart);
        }
        double fullBakesInOneSec = totalCols / AuroraSkyDomeSchedule.domeWidth(2);
        // Nominal 0.009 rad at 0.06 rad/s is ~6.67 full bakes/sec; if gap stayed stuck wide this would be < 3.
        assertTrue(fullBakesInOneSec >= 5.0, "Keyframe gap lingered wide after single hitch: " + fullBakesInOneSec);
    }
}
