package com.aurora.client.diagnostics;

import java.util.Arrays;

/** Estimate only the workload just measured. One-second windows separate sustained load from outliers. */
public record HardwareAdvice(String forecast, String cause, String suggestion) {
    public static HardwareAdvice analyze(FrameBenchmark.Stats frames, int[] fps, double[] gpu,
                                         double[] cpu, double[] heap, int cap, boolean vsync) {
        if (frames == null || frames.seconds() < 5 || frames.frames() < 100 || fps.length < 5)
            return new HardwareAdvice("Insufficient data", "Short measurement", "Repeat in a loaded world");
        int[] sorted = fps.clone();
        Arrays.sort(sorted);
        int low = sorted[0], high = sorted[sorted.length - 1], mid = sorted[sorted.length / 2];
        boolean unstable = low < 1 || high > low * 1.35 || frames.p95Ms() > frames.medianMs() * 2;
        // Validate the first windows against the last two before extrapolating. Give a
        // steady capped run a small tolerance instead of promising an exact frame rate.
        int split = fps.length - 2;
        double baseline = Arrays.stream(fps, 0, split).average().orElse(0);
        double error = Math.max(Math.abs(fps[split] - baseline), Math.abs(fps[split + 1] - baseline));
        unstable |= error > baseline * 0.12 || Math.abs(frames.averageFps() - mid) > mid * 0.15;
        int margin = (int) Math.ceil(Math.max(mid * 0.02, error));
        int upper = high + margin;
        if (cap > 0 && cap >= mid) upper = Math.min(upper, cap);
        String range = unstable ? "Variable workload" : Math.max(1, low - margin) + " to " + upper + " FPS";
        if (sustained(heap, 88))
            return new HardwareAdvice(range, "Sustained heap pressure", "Try smaller textures and retest");
        if (vsync || cap > 0 && Math.abs(mid - cap) <= Math.max(2, cap * 0.04))
            return new HardwareAdvice(range, vsync ? "VSync enabled" : "Near the FPS limit", "Test uncapped to assess headroom");
        if (unstable)
            return new HardwareAdvice(range, "Uneven frame times", "Let chunks load and measure again");
        if (sustained(gpu, 90))
            return new HardwareAdvice(range, "High GPU frame time", "Try lower shader quality or resolution");
        if (sustained(cpu, 80))
            return new HardwareAdvice(range, "High CPU use", "Try reducing simulation distance");
        if (frames.onePercentLowFps() < mid * 0.55)
            return new HardwareAdvice(range, "Occasional stalls", "Compare another run on this route");
        return new HardwareAdvice(range, "No clear limit", "Keep settings and test a busier area");
    }

    private static boolean sustained(double[] samples, int threshold) {
        int count = 0;
        for (double value : samples) if (Double.isFinite(value) && value >= threshold) count++;
        return samples.length >= 5 && count * 4 >= samples.length * 3;
    }
}
