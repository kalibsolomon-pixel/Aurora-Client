package com.aurora.client.memory;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemoryKeyTrackTest {
    private static List<MemoryKeyTrack.Key> keys(double... timeValue) {
        List<MemoryKeyTrack.Key> out = new ArrayList<>();
        for (int i = 0; i < timeValue.length; i += 2) out.add(new MemoryKeyTrack.Key((long) timeValue[i], timeValue[i + 1]));
        return out;
    }

    @Test void skyClockRoundTripsEveryMinuteAndRejectsInvalidTimes() {
        assertEquals(0, MemoryKeyTrack.parseClock("6:00"));
        assertEquals(6000, MemoryKeyTrack.parseClock("12:00"));
        assertEquals(12000, MemoryKeyTrack.parseClock(" 18:00 "));
        assertEquals(18000, MemoryKeyTrack.parseClock("00:00"));
        for (long minute = 0; minute < 1440; minute++) {
            long tick = MemoryKeyTrack.parseClock(MemoryVisuals.clockLabel(minute));
            assertTrue(tick >= 0 && tick < MemoryKeyTrack.DAY);
            assertEquals(minute, MemoryKeyTrack.dayMinute(tick));
            assertNotEquals(minute, MemoryKeyTrack.dayMinute(tick - 1));
        }
        for (String bad : new String[]{null, "", ":", "24:00", "23:60", "6:1", "6:000", "9.30", "-1:33", "0:aa"})
            assertEquals(-1, MemoryKeyTrack.parseClock(bad));
    }

    @Test void precisePlaybackAndExportUseTheSameSpeedBetweenPresets() {
        var p = new MemoryPlayback();
        assertEquals(75, MemoryPlayback.parsePercent(".75"));
        assertEquals(125, MemoryPlayback.parsePercent(" 1.25× "));
        assertEquals(150, MemoryPlayback.parsePercent("1,5x"));
        assertEquals(1600, MemoryPlayback.parsePercent("16"));
        for (String bad : new String[]{null, "", "1.999", "x", ".24", "NaN", "16.01", "1e1", "-3", "0"})
            assertEquals(-1, MemoryPlayback.parsePercent(bad));
        assertThrows(IllegalArgumentException.class, () -> p.setPercent(24));
        assertThrows(IllegalArgumentException.class, () -> p.setPercent(1601));
        p.setPercent(113);
        for (int i = 0; i < 20; i++) p.tick();
        assertEquals(1130, p.positionMs());
        assertEquals("1.13×", p.speedLabel());
        p.setPercent(125);
        assertEquals(121, new MemoryExportPlan(0, 5000, 30, p.selectedSpeed()).frameCount());
        assertTrue(p.slower());
        assertEquals(1, p.selectedSpeed());
        p.setPercent(125);
        assertTrue(p.faster());
        assertEquals(2, p.selectedSpeed());
        p.setKeyedSpeed(1.25);
        assertEquals("Keyed 1.25×", p.speedLabel());
        p.setKeyedSpeed(4);
        p.setPercent(75);
        assertEquals(4, p.speed());
        assertEquals(.75, p.selectedSpeed());
        p.setKeyedSpeed(0);
        assertEquals(15, p.tickRate());
    }

    @Test void longTracksSampleAndPickWithoutScanningThePrefix() {
        var track = new java.util.AbstractList<MemoryKeyTrack.Key>() {
            int reads;
            public int size() { return 1_000_000; }
            public MemoryKeyTrack.Key get(int i) {
                reads++;
                return new MemoryKeyTrack.Key(i * 100L, i);
            }
        };
        assertEquals(999_998.5, MemoryKeyTrack.sample(track, 99_999_850L));
        assertEquals(999_999L % MemoryKeyTrack.DAY, MemoryKeyTrack.sampleDayTime(track, 99_999_850L));
        var view = new MemoryTimelineView(100_000_000L);
        view.setZoom(20_000, 100_000_000L);
        assertEquals(999_998, view.keyAtX(track, k -> k.timeMs, 0, 0, 500, 485, 6));
        assertTrue(track.reads < 100, "expected logarithmic lookups, got " + track.reads);
    }

    @Test void coincidentKeysKeepStableOrderAndInclusiveSnapBoundaries() {
        var track = keys(100, 1, 200, 2, 200, 3, 300, 4);
        assertEquals(0, MemoryKeyTrack.move(track, 0, 200));
        assertEquals(3, MemoryKeyTrack.move(track, 3, 200));
        assertEquals(1, MemoryKeyTrack.sample(track, 200));
        assertEquals(4, MemoryKeyTrack.sample(track, 201));
        assertTrue(MemoryKeyTrack.removeNear(track, 201, 1));
        assertEquals(2, track.getFirst().value);
        MemoryKeyTrack.put(track, new MemoryKeyTrack.Key(205, 7), 5);
        assertEquals(1, track.size());
        assertEquals(7, track.getFirst().value);
        MemoryKeyTrack.put(track, new MemoryKeyTrack.Key(215, 8), 0);
        assertTrue(MemoryKeyTrack.removeNear(track, 210, 5));
        assertEquals(8, track.getFirst().value);
    }

    @Test void speedHoldsOutsideAndEasesBetween() {
        List<MemoryKeyTrack.Key> speed = keys(1_000, 1, 3_000, 8);
        assertTrue(Double.isNaN(MemoryKeyTrack.sample(List.of(), 5)));
        assertEquals(1, MemoryKeyTrack.sample(speed, 0));
        assertEquals(8, MemoryKeyTrack.sample(speed, 10_000));
        assertEquals(4.5, MemoryKeyTrack.sample(speed, 2_000), 1e-9, "halfway in time is halfway in value");
        double early = MemoryKeyTrack.sample(speed, 1_200);
        assertTrue(early > 1 && early < 1 + (8 - 1) * 0.2, "eases in: " + early);
    }

    @Test void dayTimeTurnsForwardsThroughMidnight() {
        List<MemoryKeyTrack.Key> day = keys(0, 12_000, 10_000, 0);
        assertEquals(12_000, MemoryKeyTrack.sampleDayTime(day, -5));
        assertEquals(18_000, MemoryKeyTrack.sampleDayTime(day, 5_000), "noon to sunrise passes midnight, not morning");
        assertEquals(0, MemoryKeyTrack.sampleDayTime(day, 10_000));
        assertEquals(-1, MemoryKeyTrack.sampleDayTime(List.of(), 0));
    }

    @Test void keyedSpeedKeepsExactTimeAndLocksTheSteps() {
        MemoryPlayback p = new MemoryPlayback();
        p.setKeyedSpeed(2.37);
        assertTrue(p.keyed());
        assertTrue(p.faster(), "the step still moves, for the next key");
        assertEquals(2, p.selectedSpeed());
        assertEquals(2.37, p.speed(), 1e-9, "while the keys keep playing");
        p.slower();
        for (int i = 0; i < 100; i++) p.tick();
        assertEquals(Math.round(100 * 50 * 2.37), p.positionMs(), 1, "fractions of a millisecond carry over");
        assertEquals("Keyed 2.37×", p.speedLabel());
        p.setKeyedSpeed(40);
        assertEquals(16, p.speed(), "kept within the stepped range");
        p.setKeyedSpeed(0.3);
        assertEquals(6f, p.tickRate(), 1e-4f, "slow motion lowers the tick rate");
        assertEquals("Keyed 0.30×", p.speedLabel());
        p.setKeyedSpeed(0);
        assertFalse(p.keyed());
        assertEquals(1, p.speed());
        assertTrue(p.faster());
    }

    @Test void editsRoundTripThroughJsonForUndo() {
        MemoryEdits edits = new MemoryEdits();
        edits.speedKeys.add(new MemoryKeyTrack.Key(1_000, 2));
        edits.timeKeys.add(new MemoryKeyTrack.Key(2_000, 18_000));
        edits.nightVision = true;
        edits.cameraShake = 2;
        MemoryEdits back = MemoryEdits.fromJson(edits.toJson());
        assertEquals(edits.toJson(), back.toJson());
        assertEquals(2, back.speedKeys.get(0).value);
        MemoryEdits old = MemoryEdits.fromJson("{\"markers\":[],\"weather\":\"RAIN\"}");
        assertTrue(old.speedKeys.isEmpty() && old.timeKeys.isEmpty(), "older edits files gain empty key lists");
        assertEquals("RAIN", old.weather);
        assertTrue(MemoryEdits.fromJson("not json").isEmpty());
    }

    @Test void putReplacesNearbyAndKeepsOrder() {
        List<MemoryKeyTrack.Key> track = keys(5_000, 2, 1_000, 1);
        track.sort(java.util.Comparator.comparingLong(k -> k.timeMs));
        MemoryKeyTrack.put(track, new MemoryKeyTrack.Key(5_050, 4), 100);
        MemoryKeyTrack.put(track, new MemoryKeyTrack.Key(3_000, 3), 100);
        assertEquals(List.of(1_000L, 3_000L, 5_050L), track.stream().map(k -> k.timeMs).toList());
        assertEquals(4, track.get(2).value);
        assertTrue(MemoryKeyTrack.removeNear(track, 3_400, 500));
        assertFalse(MemoryKeyTrack.removeNear(track, 3_400, 500));
        assertEquals(2, track.size());
    }

    @Test void moveReSortsAndRemoveAtBoundsChecks() {
        List<MemoryKeyTrack.Key> track = keys(1_000, 1.0, 5_000, 2.0, 10_000, 4.0);
        int moved = MemoryKeyTrack.move(track, 0, 7_500);
        assertEquals(1, moved);
        assertEquals(List.of(5_000L, 7_500L, 10_000L), track.stream().map(k -> k.timeMs).toList());
        assertEquals(1.0, track.get(1).value, "moved key retains its value");

        int movedToEnd = MemoryKeyTrack.move(track, 0, 12_000);
        assertEquals(2, movedToEnd);
        assertEquals(List.of(7_500L, 10_000L, 12_000L), track.stream().map(k -> k.timeMs).toList());
        assertEquals(2.0, track.get(2).value);

        assertEquals(-1, MemoryKeyTrack.move(track, -1, 1_000));
        assertEquals(-1, MemoryKeyTrack.move(track, 5, 1_000));
        assertFalse(MemoryKeyTrack.removeAt(track, 3));
        assertTrue(MemoryKeyTrack.removeAt(track, 1));
        assertEquals(List.of(7_500L, 12_000L), track.stream().map(k -> k.timeMs).toList());
    }

    @Test void linearAndHeldKeysPlayAndTimeAsTheyLook() {
        var linear = java.util.List.of(new MemoryKeyTrack.Key(0, 1, MemoryCameraPath.Interpolation.LINEAR), new MemoryKeyTrack.Key(1000, 2));
        assertEquals(1.25, MemoryKeyTrack.sample(linear, 250), 1e-9);
        assertEquals(1000 * Math.log(2), MemoryKeyTrack.videoMs(linear, 0, 1000), 0.01);
        var held = java.util.List.of(new MemoryKeyTrack.Key(0, 0.5, MemoryCameraPath.Interpolation.HOLD), new MemoryKeyTrack.Key(1000, 4));
        assertEquals(0.5, MemoryKeyTrack.sample(held, 999));
        assertEquals(4, MemoryKeyTrack.sample(held, 1000));
        assertEquals(2000 + 250, MemoryKeyTrack.videoMs(held, 0, 2000), 0.01);
        assertEquals(6000, MemoryKeyTrack.sampleDayTime(java.util.List.of(
                new MemoryKeyTrack.Key(0, 6000, MemoryCameraPath.Interpolation.HOLD), new MemoryKeyTrack.Key(1000, 18000)), 900));
        assertEquals(MemoryCameraPath.Interpolation.SMOOTH,
                new MemoryKeyTrack.Key(0, 1, MemoryCameraPath.Interpolation.HERMITE).interpolation());
    }
}
