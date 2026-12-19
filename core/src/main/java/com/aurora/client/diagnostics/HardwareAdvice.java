package com.aurora.client.diagnostics;

import java.util.Arrays;

/** Estimate only the workload just measured. One-second windows separate sustained load from outliers. */
public record HardwareAdvice(String forecast, String cause, String suggestion, Adjustment adjustment) {
    public enum Adjustment { NONE, CAP, VIEW, SIMULATION }

    public HardwareAdvice(String forecast, String cause, String suggestion) {
        this(forecast, cause, suggestion, Adjustment.NONE);
    }

    public static HardwareAdvice analyze(FrameBenchmark.Stats frames, int[] fps, double[] gpu,
                                         double[] cpu, double[] heap, int cap, boolean vsync) {
        return analyze(frames, fps, gpu, cpu, heap, new double[0], cap, vsync, 0, 0, 0);
    }

    public static String goal(FrameBenchmark.Stats frames, int target) {
        String label = target + " FPS";
        if (frames == null || frames.seconds() < 5 || frames.frames() < 100) return label;
        if (frames.averageFps() < target * 0.98) return "Below " + label;
        return frames.p95Ms() <= 1_050.0 / target ? "Sustained " + label : label + " with dips";
    }

    public static HardwareAdvice analyze(FrameBenchmark.Stats frames, int[] fps, double[] gpu,
                                         double[] cpu, double[] heap, double[] clientThread,
                                         int cap, boolean vsync, int target, int renderDistance, int simulationDistance) {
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
        boolean nearCap = cap > 0 && Math.abs(mid - cap) <= Math.max(2, cap * 0.04);
        boolean met = target > 0 && frames.averageFps() >= target * 0.98 && frames.p95Ms() <= 1_050.0 / target;
        if (sustained(heap, 88))
            return new HardwareAdvice(range, "Sustained heap pressure", "Try smaller textures and retest");
        if (nearCap)
            return new HardwareAdvice(range, "Near the FPS limit", cap < target && !met
                    ? "Raise Max Framerate and retest" : "Keep the current frame limit",
                    cap < target && !met ? Adjustment.CAP : Adjustment.NONE);
        if (unstable)
            return new HardwareAdvice(range, "Uneven frame times", "Let chunks load and measure again");
        if (met)
            return new HardwareAdvice(range, "Target sustained", "Keep your current settings");
        boolean busyGpu = sustained(gpu, 90);
        boolean busyThread = sustained(clientThread, 85);
        if (busyGpu && busyThread)
            return new HardwareAdvice(range, "GPU and client thread busy", "Lower render distance and retest",
                    renderDistance > 4 ? Adjustment.VIEW : Adjustment.NONE);
        if (busyGpu)
            return new HardwareAdvice(range, "High GPU frame time", renderDistance > 4
                    ? "Lower render distance and retest" : "Lower shader quality or resolution",
                    renderDistance > 4 ? Adjustment.VIEW : Adjustment.NONE);
        if (busyThread)
            return new HardwareAdvice(range, "Client thread busy",
                    renderDistance > 4 ? "Try " + (renderDistance - 2) + " chunks of render distance" : "Reduce entity distance",
                    renderDistance > 4 ? Adjustment.VIEW : Adjustment.NONE);
        if (sustained(cpu, 80))
            return new HardwareAdvice(range, "High CPU use", simulationDistance > 5
                    ? "Try " + Math.max(5, simulationDistance - 2) + " chunks of simulation" : "Reduce entity distance and retest",
                    simulationDistance > 5 ? Adjustment.SIMULATION : Adjustment.NONE);
        // VSync being enabled alone does not prove a refresh-rate limit.
        if (vsync)
            return new HardwareAdvice(range, "VSync enabled", "Retest with VSync off to check");
        if (frames.onePercentLowFps() < mid * 0.55)
            return new HardwareAdvice(range, "Occasional stalls", "Compare another run on this route");
        return new HardwareAdvice(range, "No clear limit", "Check external FPS limits and retest");
    }

    private static boolean sustained(double[] samples, int threshold) {
        int count = 0;
        for (double value : samples) if (Double.isFinite(value) && value >= threshold) count++;
        return samples.length >= 5 && count * 4 >= samples.length * 3;
    }
}
