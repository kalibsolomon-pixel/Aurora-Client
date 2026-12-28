package com.aurora.client.feature;

import com.aurora.client.util.AuroraAnim;

/** A fraction remaining of one is just disabled. Zero is ready. */
public final class ShieldCooldown {
    private ShieldCooldown() {}

    public static int color(int ready, int disabled, boolean fade, float remaining) {
        if (remaining <= 0) return ready;
        if (!fade || remaining >= 1) return disabled;
        int mixed = AuroraAnim.lerpArgb(ready, disabled, remaining);
        // A straight red/green mix loses half its brightness on the grey metal rim.
        // Interpolate the peak channel separately, keeping the chosen opacity unchanged.
        int peak = peak(mixed);
        int target = Math.round(peak(ready) * (1 - remaining) + peak(disabled) * remaining);
        if (peak == 0 || peak == target) return mixed;
        float scale = (float) target / peak;
        return (mixed & 0xff000000)
                | (Math.round(((mixed >>> 16) & 255) * scale) << 16)
                | (Math.round(((mixed >>> 8) & 255) * scale) << 8)
                | Math.round((mixed & 255) * scale);
    }

    private static int peak(int color) {
        return Math.max((color >>> 16) & 255, Math.max((color >>> 8) & 255, color & 255));
    }

    /** Only remote players need an estimate. Local cooldowns come from the held stack. */
    public static float estimate(int elapsedTicks, float partialTick) {
        if (elapsedTicks < 0 || elapsedTicks >= 100) return 0;
        return Math.clamp(1f - (elapsedTicks + partialTick) / 100f, 0f, 1f);
    }

    /** A single hit can produce both disable and block sounds, sometimes across a tick boundary. */
    public static boolean laterBlock(int elapsedTicks) {
        return elapsedTicks > 1;
    }

    /** Ignore distant sounds and players too close together to identify the blocker. */
    public static boolean clearMatch(double nearestSquared, double nextSquared) {
        return nearestSquared <= 1.5 * 1.5 && Math.sqrt(nextSquared) - Math.sqrt(nearestSquared) > 0.25;
    }
}
