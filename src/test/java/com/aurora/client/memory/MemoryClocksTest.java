package com.aurora.client.memory;

import com.aurora.client.memory.MemoryClocks.Reading;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MemoryClocksTest {
    private final MemoryClocks<String> clocks = new MemoryClocks<>();
    private final Map<String, Reading> updates = new HashMap<>();

    @Test void keyframeKeepsIndependentRatesAcrossPartialSyncs() {
        clocks.sync("sky", new Reading(100, 23000, 0.25f, 0.5f));
        clocks.sync("end", new Reading(101, 840, 0.8f, 0));
        clocks.snapshot(103, "sky", 23001, updates::put);
        assertEquals(new Reading(103, 23001, 0.75f, 0.5f), updates.get("sky"));
        assertEquals(new Reading(103, 840, 0.8f, 0), updates.get("end"));
        clocks.sync("end", new Reading(105, 52, 0, 2));
        clocks.snapshot(106, null, 0, updates::put);
        assertEquals(new Reading(106, 23003, 0.25f, 0.5f), updates.get("sky"));
        assertEquals(new Reading(106, 54, 0, 2), updates.get("end"));
    }

    @Test void legacyClipRecoversItsVisibleClockEvenWhenTheLastPacketWasEmpty() {
        clocks.show(205086, "sky", 10734, 6000, updates::put);
        assertEquals(Map.of("sky", new Reading(205086, 6000, 0, 0)), updates);
        clocks.show(205086, "sky", 6000, 18000, updates::put);
        clocks.show(205086, "sky", 18000, -1, updates::put);
        assertEquals(new Reading(205086, 10734, 0, 1), updates.get("sky"));
        assertFalse(clocks.overridden());
    }

    @Test void repeatedPresetHoldsThroughSyncAndRestoresAtCurrentTime() {
        clocks.sync("sky", new Reading(10, 47996, 0, 1));
        clocks.show(10, "sky", 47996, 6000, updates::put);
        assertEquals(new Reading(10, 30000, 0, 0), updates.get("sky"));
        updates.clear();
        clocks.sync("end", new Reading(11, 50, 0, 0));
        clocks.show(11, "sky", 30000, 6000, updates::put);
        assertTrue(updates.isEmpty());
        clocks.sync("sky", new Reading(12, 47998, 0.5f, 0.5f));
        clocks.show(12, "sky", 47998, 6000, updates::put);
        assertEquals(new Reading(12, 30000, 0, 0), updates.get("sky"));
        clocks.show(15, "sky", 30000, -1, updates::put);
        assertEquals(new Reading(15, 48000, 0, 0.5f), updates.get("sky"));
    }

    @Test void dimensionChangeReleasesThePreviousSkyAndRestartDropsBoth() {
        clocks.sync("sky", new Reading(2, 17, 0, 0));
        clocks.show(2, "sky", 17, 12000, updates::put);
        clocks.show(6, "end", 204, 12000, updates::put);
        assertEquals(new Reading(6, 17, 0, 0), updates.get("sky"));
        assertEquals(new Reading(6, 12000, 0, 0), updates.get("end"));
        clocks.clear();
        updates.clear();
        clocks.show(0, "end", 100, -1, updates::put);
        clocks.snapshot(0, null, 0, updates::put);
        assertTrue(updates.isEmpty());
    }
}
