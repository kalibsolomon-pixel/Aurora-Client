package com.aurora.client.diagnostics;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class HardwareAdviceTest {
    private static double[] samples(double value) {
        double[] values = new double[7];
        Arrays.fill(values, value);
        return values;
    }

    private static HardwareAdvice run(double gpu, double cpu, double heap, int limit, int last) {
        long[] intervals = new long[800];
        Arrays.fill(intervals, 10_000_000);
        var stats = FrameBenchmark.Stats.of(intervals, new long[800], 800, 0, 0);
        return HardwareAdvice.analyze(stats, new int[]{100,100,100,100,100,100,last},
                samples(gpu), samples(cpu), samples(heap), limit, false);
    }

    @Test void frameWindowsCountEachFrameOnceAndPreserveStalls() {
        int[] windows = new int[4];
        FrameBenchmark.countWindows(new long[]{500_000_000, 500_000_000, 2_100_000_000L, 100_000_000}, 4, windows);
        assertArrayEquals(new int[]{2, 0, 0, 2}, windows);
    }

    @Test void distinguishesSustainedPressureFromCapsAndMissingCounters() {
        assertEquals("High GPU frame time", run(95, 40, 50, 0, 100).cause());
        assertEquals("High CPU use", run(Double.NaN, 81, 50, 0, 100).cause());
        assertEquals("Sustained heap pressure", run(90, 81, 92, 0, 100).cause());
        assertEquals("No clear limit", run(-1, -1, 30, 0, 100).cause());
        var capped = run(97, 90, 40, 100, 100);
        assertEquals("Near the FPS limit", capped.cause());
        assertEquals("98 to 100 FPS", capped.forecast());
    }

    @Test void declinesForecastWhenHeldOutWindowsDivergeOrFramesAreMissing() {
        assertEquals("Variable workload", run(95, 40, 30, 0, 85).forecast());
        assertEquals("Insufficient data", HardwareAdvice.analyze(null, new int[0],
                samples(100), samples(100), samples(100), 0, false).forecast());
    }
}
