package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static com.aurora.client.memory.MemoryCameraPath.Interpolation.*;
import static org.junit.jupiter.api.Assertions.*;

class MemoryCameraPathTest {
    private static MemoryEdits.CameraKeyframe key(long t, double x, float yaw, MemoryCameraPath.Interpolation i) {
        return new MemoryEdits.CameraKeyframe(t, x, 64, 0, yaw, 0, 70, 0, i);
    }

    @Test void longPausedPathsOnlyInspectKeysNearThePlayhead() {
        var keys = new java.util.AbstractList<MemoryEdits.CameraKeyframe>() {
            int reads;
            @Override public int size() { return 1_000_000; }
            @Override public MemoryEdits.CameraKeyframe get(int i) {
                reads++;
                return key(i * 100L, i, 0, i == size() - 2 ? HOLD : LINEAR);
            }
        };
        assertFalse(MemoryCameraPath.cuts(keys, 99_999_800, 99_999_800));
        assertFalse(MemoryCameraPath.cuts(keys, 99_999_800, 99_999_899));
        assertTrue(MemoryCameraPath.cuts(keys, 99_999_899, 99_999_900));
        assertEquals(999_998, MemoryCameraPath.sample(keys, 99_999_899).x());
        assertTrue(keys.reads < 100);
    }

    @Test void holdsBeforeTheFirstAndAfterTheLastKeyframe() {
        List<MemoryEdits.CameraKeyframe> keys = List.of(key(1_000, 0, 0, LINEAR), key(2_000, 10, 0, LINEAR));
        assertNull(MemoryCameraPath.sample(List.of(), 0));
        assertEquals(0, MemoryCameraPath.sample(keys, 0).x());
        assertEquals(10, MemoryCameraPath.sample(keys, 5_000).x());
        assertEquals(0, MemoryCameraPath.sample(List.of(key(1_000, 0, 0, LINEAR)), 1_500).x(), "one keyframe holds");
    }

    @Test void linearAndSmoothMeetHalfwayButDifferOnTheWay() {
        List<MemoryEdits.CameraKeyframe> linear = List.of(key(0, 0, 0, LINEAR), key(1_000, 10, 0, LINEAR));
        List<MemoryEdits.CameraKeyframe> smooth = List.of(key(0, 0, 0, SMOOTH), key(1_000, 10, 0, SMOOTH));
        assertEquals(5, MemoryCameraPath.sample(linear, 500).x(), 1e-9);
        assertEquals(5, MemoryCameraPath.sample(smooth, 500).x(), 1e-9);
        assertEquals(2.5, MemoryCameraPath.sample(linear, 250).x(), 1e-9);
        assertTrue(MemoryCameraPath.sample(smooth, 250).x() < 2.5, "smooth eases out of the first keyframe");
    }

    @Test void yawTurnsTheShortWayRound() {
        List<MemoryEdits.CameraKeyframe> keys = List.of(key(0, 0, 170, LINEAR), key(1_000, 0, -170, LINEAR));
        float mid = MemoryCameraPath.sample(keys, 500).yaw();
        assertEquals(0, MemoryCameraPath.wrap(mid - 180), 1e-3, "through 180, not through 0");
    }

    @Test void holdStaysOnItsKeyframeThenCutsToTheNext() {
        List<MemoryEdits.CameraKeyframe> keys = List.of(key(0, 0, 0, HOLD), key(1_000, 10, 90, LINEAR), key(2_000, 20, 90, LINEAR));
        assertEquals(0, MemoryCameraPath.sample(keys, 999).x(), 1e-9, "no glide before the cut");
        assertEquals(0, MemoryCameraPath.sample(keys, 999).yaw(), 1e-9);
        assertEquals(10, MemoryCameraPath.sample(keys, 1_000).x(), 1e-9, "the cut lands on the next keyframe");
        assertEquals(15, MemoryCameraPath.sample(keys, 1_500).x(), 1e-9, "the next shot moves as it was set to");
        assertTrue(MemoryCameraPath.cuts(keys, 900, 1_000));
        assertFalse(MemoryCameraPath.cuts(keys, 1_000, 1_900), "the second keyframe glides");
        assertFalse(MemoryCameraPath.cuts(keys, 0, 999));
    }

    @Test void aSplineNeverBendsAcrossACut() {
        // Spline 0 -> 10 -> 20 after a cut from far away: the far keyframe must not curve the new shot.
        List<MemoryEdits.CameraKeyframe> cut = List.of(
                key(0, -500, 0, HOLD), key(1_000, 0, 0, HERMITE), key(2_000, 10, 0, HERMITE), key(3_000, 20, 0, HERMITE));
        List<MemoryEdits.CameraKeyframe> fresh = List.of(
                key(1_000, 0, 0, HERMITE), key(2_000, 10, 0, HERMITE), key(3_000, 20, 0, HERMITE));
        assertEquals(MemoryCameraPath.sample(fresh, 1_500).x(), MemoryCameraPath.sample(cut, 1_500).x(), 1e-9);
    }

    @Test void theSplinePassesThroughEveryKeyframeWithoutStopping() {
        List<MemoryEdits.CameraKeyframe> keys = new ArrayList<>(List.of(
                key(0, 0, 0, HERMITE), key(1_000, 10, 0, HERMITE), key(2_000, 30, 0, HERMITE)));
        assertEquals(10, MemoryCameraPath.sample(keys, 1_000).x(), 1e-9);
        double before = MemoryCameraPath.sample(keys, 990).x();
        double after = MemoryCameraPath.sample(keys, 1_010).x();
        assertTrue(after - 10 > 0.1 && 10 - before > 0.1, "it keeps moving through the middle keyframe");
    }

    @Test void keyframesReplaceNeighboursAndRoundTripWithTheVisuals(@TempDir Path dir) throws Exception {
        MemoryEdits edits = new MemoryEdits();
        edits.putKeyframe(key(1_000, 0, 0, SMOOTH), 100);
        edits.putKeyframe(key(1_050, 5, 0, LINEAR), 100);
        edits.putKeyframe(key(3_000, 9, 0, HERMITE), 100);
        assertEquals(2, edits.camera.size(), "a keyframe within the snap replaces the one there");
        assertEquals(5, edits.camera.get(0).x);
        assertTrue(edits.removeKeyframeNear(2_900, 200));
        assertFalse(edits.removeKeyframeNear(2_900, 200));

        edits.timeOfDay = 6_000;
        edits.weather = "THUNDER";
        edits.hideNametags = true;
        edits.hiddenEntities.add(42);
        Path clip = dir.resolve("a.aurora-memory");
        Files.writeString(clip, "x");
        edits.save(clip);
        MemoryEdits read = MemoryEdits.load(clip);
        assertEquals(1, read.camera.size());
        assertEquals(LINEAR, MemoryCameraPath.Interpolation.parse(read.camera.get(0).interpolation));
        assertEquals(6_000, read.timeOfDay);
        assertEquals("THUNDER", read.weather);
        assertTrue(read.hideNametags);
        assertEquals(List.of(42), read.hiddenEntities);
        assertFalse(read.isEmpty());
    }

    @Test void shakeIsBoundedSmoothAndRepeatable() {
        float[] off = MemoryCameraPath.shake(12_345, 0);
        assertEquals(0f, off[0]);
        assertEquals(0f, off[1]);
        float peak = 0;
        float[] previous = MemoryCameraPath.shake(0, 2);
        for (long t = 0; t <= 120_000; t += 50) {
            float[] now = MemoryCameraPath.shake(t, 2);
            peak = Math.max(peak, Math.max(Math.abs(now[0]), Math.abs(now[1])));
            assertTrue(Math.abs(now[0] - previous[0]) < 0.4f && Math.abs(now[1] - previous[1]) < 0.4f,
                    "one tick moves the view only a little at " + t);
            previous = now;
        }
        assertTrue(peak > 1f && peak <= 1.8f, "strong shake stays within its peak: " + peak);
        assertArrayEquals(MemoryCameraPath.shake(7_000, 1), MemoryCameraPath.shake(7_000, 1), "the same time shakes the same way");
        float subtle = Math.abs(MemoryCameraPath.shake(7_000, 1)[0]);
        float strong = Math.abs(MemoryCameraPath.shake(7_000, 2)[0]);
        assertEquals(strong / 3f, subtle, 1e-4f);
    }

    @Test void newEditsDefaultToPlainFootage() {
        MemoryEdits edits = new MemoryEdits();
        assertFalse(edits.nightVision);
        assertEquals(0, edits.cameraShake);
        assertFalse(edits.showOverlays, "Aurora's overlays stay out of clips unless asked for");
        assertTrue(edits.isEmpty());
        edits.nightVision = true;
        assertFalse(edits.isEmpty(), "a clip with only night vision on still keeps its edits file");
    }

    @Test void binarySearchSamplesLongPathsAccurately() {
        List<MemoryEdits.CameraKeyframe> keys = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            keys.add(key(i * 1_000L, i * 10.0, 0f, LINEAR));
        }
        assertEquals(0.0, MemoryCameraPath.sample(keys, 0).x(), 1e-9);
        assertEquals(55.0, MemoryCameraPath.sample(keys, 5_500).x(), 1e-9);
        assertEquals(125.0, MemoryCameraPath.sample(keys, 12_500).x(), 1e-9);
        assertEquals(190.0, MemoryCameraPath.sample(keys, 19_000).x(), 1e-9);
    }

    @Test void theFrustumPointsWhereTheCameraLooks() {
        // Yaw 0 looks to +Z, where the camera's right is -X.
        double[] f = MemoryCameraPath.frustum(0, 0, 0, 90, 2, 1);
        assertArrayEquals(new double[]{2, 1, 1, -2, 1, 1, -2, -1, 1, 2, -1, 1}, java.util.Arrays.copyOf(f, 12), 1e-6);
        assertEquals(1.45, f[13], 1e-6);
        // Yaw 90 looks to -X; pitch 90 looks down.
        double[] west = MemoryCameraPath.frustum(90, 0, 0, 60, 1, 2);
        assertEquals(-2, (west[0] + west[6]) / 2, 1e-6);
        double[] down = MemoryCameraPath.frustum(0, 90, 0, 60, 1, 2);
        assertEquals(-2, (down[1] + down[7]) / 2, 1e-6);
        assertTrue(down[14] > 0, "looking down, up is forward");
        // Every corner keeps its distance whatever the turn, tilt and roll.
        double[] any = MemoryCameraPath.frustum(37, -21, 64, 70, 1.5, 1);
        double[] level = MemoryCameraPath.frustum(0, 0, 0, 70, 1.5, 1);
        for (int i = 0; i < 15; i += 3)
            assertEquals(Math.hypot(Math.hypot(level[i], level[i + 1]), level[i + 2]), Math.hypot(Math.hypot(any[i], any[i + 1]), any[i + 2]), 1e-6);
    }

    @Test void keyedShakeMatchesThePresets() {
        assertArrayEquals(MemoryCameraPath.shake(1234, 2), MemoryCameraPath.shakePercent(1234, 100), 1e-6f);
        assertEquals(33, MemoryCameraPath.shakePercent(1));
        assertArrayEquals(new float[2], MemoryCameraPath.shakePercent(1234, 0));
    }

    @Test
    void dashesCoverThePathAndRestartAtCuts() {
        double[] line = {0, 0, 0, 1, 0, 0, 1, 0, 0, 3, 0, 0};
        double[] dashes = MemoryCameraPath.dashes(line, 0.5, 0.5, 100);
        double drawn = 0;
        for (int i = 0; i < dashes.length; i += 6) drawn += dashes[i + 3] - dashes[i];
        assertEquals(1.5, drawn, 1e-6);
        // Half a dash fits before the cut; the far shot starts with a whole one.
        double[] cut = MemoryCameraPath.dashes(new double[]{0, 0, 0, 0.75, 0, 0, 100, 0, 0, 101, 0, 0}, 0.5, 0.5, 100);
        assertArrayEquals(new double[]{0, 0, 0, 0.5, 0, 0, 100, 0, 0, 100.5, 0, 0}, cut, 1e-6);
    }

    @Test
    void dashesStayFewOnALongPath() {
        double[] dashes = MemoryCameraPath.dashes(new double[]{0, 0, 0, 1e6, 0, 0}, 0.5, 0.5, 300);
        assertTrue(dashes.length / 6 <= 301, dashes.length / 6 + " dashes");
        assertEquals(0, MemoryCameraPath.dashes(new double[]{1, 1, 1, 1, 1, 1}, 0.5, 0.5, 300).length);
    }
}
