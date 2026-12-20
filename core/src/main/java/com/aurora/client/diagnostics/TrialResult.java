package com.aurora.client.diagnostics;

import java.util.Locale;

/** Compare only a single planned option change. No scene identifiers are stored on disk. */
public record TrialResult(boolean comparable, String verdict, String delta) {
    public static TrialResult compare(GameplayHistory.Run before, GameplayHistory.Run after,
                                      HardwareAdvice.Adjustment adjustment, int expected) {
        boolean same = before.width() == after.width() && before.height() == after.height()
                && before.vsync() == after.vsync()
                && after.limit() == (adjustment == HardwareAdvice.Adjustment.CAP ? expected : before.limit())
                && after.distance() == (adjustment == HardwareAdvice.Adjustment.VIEW ? expected : before.distance())
                && after.simulation() == (adjustment == HardwareAdvice.Adjustment.SIMULATION ? expected : before.simulation());
        if (!same || adjustment == HardwareAdvice.Adjustment.NONE)
            return new TrialResult(false, "Settings changed", "Revert and measure again");

        double fps = after.fps() / before.fps(), low = after.low() / before.low();
        double time = after.p95() / before.p95();
        if (!(before.fps() > 0 && before.low() > 0 && before.p95() > 0
                && after.fps() > 0 && after.low() > 0 && after.p95() > 0)
                || !Double.isFinite(fps + low + time))
            return new TrialResult(false, "Insufficient samples", "Repeat the test");
        boolean gain = fps >= 1.05 || low >= 1.05 || time <= .95;
        boolean loss = fps <= .95 || low <= .95 || time >= 1.05;
        String verdict = gain && loss ? "Mixed results" : loss ? "Slower in this run"
                : gain ? "Faster in this run" : "Within 5% of baseline";
        return new TrialResult(true, verdict, String.format(Locale.ROOT, "%+.1f FPS, %+.1f low, %+.2f ms p95",
                after.fps() - before.fps(), after.low() - before.low(), after.p95() - before.p95()));
    }
}
