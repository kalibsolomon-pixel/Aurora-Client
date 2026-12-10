package com.aurora.client.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CpsTrackerTest {
    @Test
    void countsOnlyTheLastSecond() {
        CpsTracker cps = new CpsTracker();
        cps.click(1_000L);
        cps.click(1_500L);
        cps.click(1_900L);
        assertEquals(3, cps.get(1_950L));
        assertEquals(2, cps.get(2_400L));
        assertEquals(0, cps.get(3_000L));
    }

    @Test
    void staysBoundedWhenNothingReadsIt() {
        CpsTracker cps = new CpsTracker();
        // A long session with no CPS readout: one click every 100 ms for an hour.
        for (long t = 0; t < 3_600_000L; t += 100L) cps.click(t);
        assertEquals(10, cps.get(3_599_950L));
    }

    @Test
    void saturatesAtCapacityInsteadOfGrowing() {
        CpsTracker cps = new CpsTracker();
        for (int i = 0; i < CpsTracker.CAPACITY * 3; i++) cps.click(5_000L);
        assertEquals(CpsTracker.CAPACITY, cps.get(5_000L));
        assertEquals(0, cps.get(6_001L));
    }
}
