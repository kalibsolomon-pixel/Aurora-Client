package com.aurora.client.feature;

/** The player's latest vanilla brightness and the exact value Aurora wrote over it. */
public record FullBrightOverride(double brightness, double applied) {
    public static FullBrightOverride update(FullBrightOverride previous, double current, int percent) {
        double applied = Math.clamp(percent, 100, 1500) / 100.0;
        double brightness = previous == null
                ? (Double.isFinite(current) ? Math.clamp(current, 0.0, 1.0) : 0.5)
                : previous.brightnessFor(current);
        if (previous != null && previous.brightness == brightness && previous.applied == applied) return previous;
        return new FullBrightOverride(brightness, applied);
    }

    /** A vanilla slider edit can arrive before a save, before a tick, or just before disable. */
    public double brightnessFor(double current) {
        // At 100% the forced value itself is in range. Do not mistake it for an edit.
        return current != applied && current >= 0.0 && current <= 1.0 ? current : brightness;
    }
}
