package com.aurora.client.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReachReadingTest {
    @Test void staysLegibleThenFadesSmoothlyAndExpires() {
        long start = -2_000_000_000L;
        var sample = new ReachReading(1.5, start);
        assertEquals(1f, sample.opacity(start));
        assertEquals(1f, sample.opacity(start + 3_500_000_000L));
        assertEquals(0.5f, sample.opacity(start + 4_250_000_000L));
        assertEquals(0f, sample.opacity(start + 5_000_000_000L));
        assertEquals(0f, sample.opacity(start + 9_000_000_000L));
        float previous = 1f;
        for (int ms = 3500; ms <= 5000; ms++) {
            float value = sample.opacity(start + ms * 1_000_000L);
            assertTrue(value >= 0 && value <= previous);
            previous = value;
        }
    }
}
