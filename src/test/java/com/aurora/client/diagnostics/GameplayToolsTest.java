package com.aurora.client.diagnostics;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class GameplayToolsTest {
    @Test void traceCountsCoincidenceOncePerSlowFrame() {
        FrameTrace trace = new FrameTrace();
        trace.tick(11, false, false);
        trace.frame(1);
        trace.frame(50_000_001);
        trace.frame(125_000_001);
        trace.tick(12, true, false);
        trace.tick(13, false, true);
        assertEquals("2 spikes | GC 2 | chunks 2 | reload 0", trace.summary());
        assertEquals(75000, trace.micros(FrameTrace.SIZE - 1));
        for (int i = 1; i <= 61; i++) trace.frame(125_000_001 + i * 1_000_000L);
        assertEquals(1000, trace.micros(0));
    }

    @Test void runsSurviveRestartNewestFirst(@TempDir Path dir) {
        Path file = dir.resolve("runs.json");
        var history = new GameplayHistory(file);
        for (int i = 0; i < 12; i++) history.add(run(i, 1920));
        history.flush();
        var next = new GameplayHistory(file);
        next.flush();
        assertEquals(10, next.runs().size());
        assertEquals(11, next.runs().getFirst().time());
        assertEquals(2, next.runs().getLast().time());
        assertEquals("+1.0 FPS, +2.0 low, -1.00 ms p95", run(2, 1920).comparison(run(1, 1920)));
        assertEquals("Different resolution", run(2, 1280).comparison(run(1, 1920)));
    }

    @Test void trialRequiresThePlannedChangeAndFlagsTradeoffs() {
        var before = run(0, 1920);
        var cap = HardwareAdvice.Adjustment.CAP;
        assertFalse(TrialResult.compare(before, run(4, 1280), cap, 120).comparable());
        assertFalse(TrialResult.compare(before, run(4, 1920), cap, 90).comparable());
        var after = new GameplayHistory.Run(2, 72, 25, 23, 1920, 1080, 12, 8, 90, false, "");
        assertEquals("Mixed results", TrialResult.compare(before, after, cap, 90).verdict());
        var faster = new GameplayHistory.Run(2, 72, 34, 17, 1920, 1080, 10, 8, 120, false, "");
        assertEquals("Faster in this run", TrialResult.compare(before, faster, HardwareAdvice.Adjustment.VIEW, 10).verdict());
        var invalid = new GameplayHistory.Run(2, 72, 0, 0, 1920, 1080, 10, 8, 120, false, "");
        assertFalse(TrialResult.compare(before, invalid, HardwareAdvice.Adjustment.VIEW, 10).comparable());
    }

    private static GameplayHistory.Run run(int i, int width) {
        return new GameplayHistory.Run(i, 60 + i, 30 + 2 * i, 20 - i, width, 1080, 12, 8, 120, false, "");
    }
}
