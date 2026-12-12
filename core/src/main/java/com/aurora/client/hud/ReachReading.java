package com.aurora.client.hud;

import java.util.concurrent.TimeUnit;

/** A local distance sample. Text and backing use the same monotonic fade. */
public record ReachReading(double distance, long startedNs) {
    private static final long DURATION = TimeUnit.SECONDS.toNanos(5);
    private static final long FADE = TimeUnit.MILLISECONDS.toNanos(1500);

    public float opacity(long nowNs) {
        long age = nowNs - startedNs;
        if (age >= DURATION) return 0f;
        if (age <= DURATION - FADE) return 1f;
        float remaining = (DURATION - age) / (float) FADE;
        return remaining * remaining * (3f - 2f * remaining);
    }
}
