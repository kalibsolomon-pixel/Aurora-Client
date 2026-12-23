package com.aurora.client.render;

/** Vanilla's star light rises from zero at dusk to 0.5 in a clear night.
 * Sample it before any user changes to star visibility or brightness. */
public final class AuroraSkyMath {
    private double lastTick = Double.NaN;
    private double phase;

    public static float fade(boolean nightOnly, float stars) {
        if (!nightOnly) return 1;
        float t = Math.clamp(stars * 2, 0, 1);
        return t * t * (3 - 2 * t);
    }

    public static float clamp(double value) {
        return Double.isFinite(value) ? (float) Math.clamp(value, 0, 2) : 1;
    }

    /** Integrate game time so dragging the speed slider never jumps to another fold.
     * Discard gaps when the sky was hidden, and wrap only at the shader's full period. */
    public float advance(long ticks, float partialTick, double speed) {
        double now = ticks + (double) partialTick;
        double dt = now - lastTick;
        lastTick = now;
        if (dt > 0 && dt <= 20) phase = (phase + dt * clamp(speed) * 0.003) % (2 * Math.PI);
        return (float) phase;
    }
}
