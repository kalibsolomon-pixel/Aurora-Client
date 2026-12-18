package com.aurora.client.diagnostics;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.resourcepack.BackgroundReload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;

import java.lang.management.ManagementFactory;
import java.util.Arrays;

/** Client thread only. No sampling in the default gameplay path. */
public final class HardwareMonitor {
    private HardwareMonitor() {}
    private static long next, visibleUntil, previousTime, previousCpu;
    private static String cpu = "Sampling", gpu = "Sampling";
    private static Trial trial;
    private static HardwareAdvice advice = new HardwareAdvice("No measurement", "Run in a world", "Play normally for 10 seconds");
    private static String result = "No measurement";

    public static String cpu() { return cpu; }
    public static String gpu() { return gpu; }
    public static String memory() {
        Runtime rt = Runtime.getRuntime();
        return ((rt.totalMemory() - rt.freeMemory()) >> 20) + " / " + (rt.maxMemory() >> 20) + " MiB";
    }
    public static String liveCpu() {
        visibleUntil = System.nanoTime() + 1_500_000_000L;
        return cpu;
    }
    public static String liveGpu() {
        liveCpu();
        return gpu;
    }
    public static boolean requestGpu() {
        AuroraConfig c = AuroraConfig.get();
        return trial != null || (c.infoEnabled && c.infoShowGpu)
                || (visibleUntil != 0 && System.nanoTime() < visibleUntil);
    }
    private static Trial completed;
    private static int evaluatedTarget;
    private static String goal;

    private static void evaluate() {
        AuroraConfig cfg = AuroraConfig.get();
        var preset = cfg.perfTarget == null ? AuroraConfig.PerformanceTarget.BALANCED : cfg.perfTarget;
        int target = preset.fps(cfg.perfCustomFps);
        if (goal != null && target == evaluatedTarget) return;
        evaluatedTarget = target;
        Trial run = completed;
        goal = HardwareAdvice.goal(run == null ? null : run.stats, target);
        if (run != null) {
            advice = HardwareAdvice.analyze(run.stats, run.fps, run.gpu, run.cpu, run.heap, run.thread,
                    run.limit >= Options.UNLIMITED_FRAMERATE_CUTOFF ? 0 : run.limit, run.vsync,
                    target, run.renderDistance, run.simulationDistance);
        }
    }

    public static String targetResult() { evaluate(); return goal; }
    public static HardwareAdvice advice() { evaluate(); return advice; }
    public static String result() { return trial == null ? result : "Measuring"; }
    public static String report() {
        return "\nHardware test (last run)\n" + result() + "\nTarget: " + targetResult() + "\nSame scene: " + advice.forecast()
                + "\n" + advice.cause() + " - " + advice.suggestion() + "\n";
    }

    public static void measure() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || FrameBenchmark.running()) {
            result = mc.level == null ? "Join a world first" : "Benchmark already running";
            return;
        }
        NativeUi.setScreen(mc, null);
        completed = null;
        goal = null;
        trial = new Trial(mc);
        advice = new HardwareAdvice("Measuring", "Test running", "Keep playing with the game focused");
        FrameBenchmark.calibrate(trial.fps, HardwareMonitor::finish);
        notifyPlayer("Play normally for 10 seconds");
    }

    private static void notifyPlayer(String detail) {
        NativeUi.addSystemToast(Minecraft.getInstance(), net.minecraft.network.chat.Component.literal("Hardware Intelligence"),
                net.minecraft.network.chat.Component.literal(detail));
    }

    private static final class Trial {
        final int[] fps = new int[8];
        double[] cpu = new double[16], gpu = new double[16], heap = new double[16], thread = new double[16];
        final java.lang.management.ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        final int renderDistance, simulationDistance;
        FrameBenchmark.Stats stats;
        long lastWall, lastThread = -1;

        double threadLoad(long now) {
            if (!threads.isCurrentThreadCpuTimeSupported() || !threads.isThreadCpuTimeEnabled()) return -1;
            long nanos = threads.getCurrentThreadCpuTime();
            double load = lastThread >= 0 && nanos >= lastThread && now > lastWall
                    ? Math.min(100, 100.0 * (nanos - lastThread) / (now - lastWall)) : -1;
            lastWall = now;
            lastThread = nanos;
            return load;
        }
        final long start = System.nanoTime();
        final int width, height, limit;
        final boolean vsync;
        int count;
        boolean interrupted, throttled;
        Trial(Minecraft mc) {
            renderDistance = mc.options.renderDistance().get();
            simulationDistance = mc.hasSingleplayerServer() ? mc.options.simulationDistance().get() : 0;
            width = mc.getWindow().getWidth();
            height = mc.getWindow().getHeight();
            limit = mc.options.framerateLimit().get();
            vsync = mc.options.enableVsync().get();
        }
    }

    public static void tick(Minecraft mc) {
        var cfg = AuroraConfig.get();
        if (trial == null && visibleUntil == 0 && !(cfg.infoEnabled && (cfg.infoShowCpu || cfg.infoShowGpu))) return;
        long now = System.nanoTime();
        if (now >= visibleUntil) visibleUntil = 0;
        Trial run = trial;
        if (run != null && (mc.level == null || NativeUi.screen(mc) != null || NativeUi.overlay(mc) != null
                || BackgroundReload.inProgress() || !mc.isWindowActive() || mc.getWindow().getWidth() != run.width
                || mc.getWindow().getHeight() != run.height || mc.options.enableVsync().get() != run.vsync
                || mc.options.framerateLimit().get() != run.limit)) run.interrupted = true;
        // Minecraft may apply an idle cap even in a focused world. Never treat
        // those frames as representative of the hardware or the configured limit.
        if (run != null && now - run.start >= 2_000_000_000L
                && mc.getFramerateLimitTracker().getFramerateLimit() < run.limit) run.throttled = true;
        if (now < next) return;
        next = now + 500_000_000L;
        long nanos = ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os
                ? os.getProcessCpuTime() : -1;
        Runtime rt = Runtime.getRuntime();
        double usage = previousTime != 0 && now - previousTime < 2_000_000_000L && previousCpu >= 0 && nanos >= previousCpu
                ? Math.min(100, 100.0 * (nanos - previousCpu) / (now - previousTime) / rt.availableProcessors()) : -1;
        previousTime = now;
        previousCpu = nanos;
        double render = mc.getGpuUtilization();
        cpu = usage < 0 ? "Unavailable" : Math.round(usage) + "%";
        gpu = !Double.isFinite(render) || render <= 0 ? "Unavailable" : render > 100 ? "100%+" : Math.round(render) + "%";
        double threadLoad = run == null ? -1 : run.threadLoad(now);
        if (run != null && run.count < run.cpu.length && now - run.start >= 2_000_000_000L) {
            int i = run.count++;
            run.cpu[i] = usage;
            run.thread[i] = threadLoad;
            run.gpu[i] = render;
            run.heap[i] = (rt.totalMemory() - rt.freeMemory()) * 100.0 / rt.maxMemory();
        }
    }

    private static void finish(FrameBenchmark.Stats stats) {
        Trial run = trial;
        trial = null;
        int n = run.count;
        if (run.interrupted || stats == null) {
            result = "Interrupted";
            advice = new HardwareAdvice("Unavailable", "Test interrupted", "Keep the game focused and menus closed");
            return;
        }
        if (run.throttled) {
            result = "Temporary FPS limit";
            advice = new HardwareAdvice("Unavailable", "Frame rate throttled", "Retest while moving");
            notifyPlayer("Temporary FPS limit. Retest while moving.");
            return;
        }
        run.stats = stats;
        run.cpu = Arrays.copyOf(run.cpu, n);
        run.gpu = Arrays.copyOf(run.gpu, n);
        run.heap = Arrays.copyOf(run.heap, n);
        run.thread = Arrays.copyOf(run.thread, n);
        completed = run;
        goal = null;
        evaluate();
        result = Math.round(stats.averageFps()) + " FPS average, " + Math.round(stats.onePercentLowFps()) + " FPS 1% low";
        notifyPlayer("Results in Settings > Performance");
    }
}
