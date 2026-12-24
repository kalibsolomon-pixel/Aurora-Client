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
        return trial != null || (com.aurora.client.hud.module.InfoModule.active(c) && c.infoPerformance && c.infoShowGpu)
                || (visibleUntil != 0 && System.nanoTime() < visibleUntil);
    }
    private static final FrameTrace GRAPH = new FrameTrace();
    private static String spikes;
    private static int selected;
    private static GameplayHistory history;
    private static GameplayHistory history() {
        if (history == null) history = new GameplayHistory(
                com.aurora.client.config.ConfigDirectory.get().resolve("aurora-gameplay.json"));
        return history;
    }

    private static final TrialJournal journal = new TrialJournal(
            com.aurora.client.config.ConfigDirectory.get().resolve("aurora-trial.json"));
    private static boolean arming;

    public static void recover(Minecraft mc) {
        var saved = journal.read();
        if (saved == null) return;
        var option = switch (saved.adjustment()) {
            case CAP -> mc.options.framerateLimit();
            case VIEW -> mc.options.renderDistance();
            case SIMULATION -> mc.options.simulationDistance();
            case NONE -> null;
        };
        if (option != null && saved.matches(option.get())) {
            option.set(saved.original());
            mc.options.save();
        }
        journal.clear();
    }

    public static void shutdown() {
        if (arming) {
            arming = false;
            journal.clear();
        }
        revert();
        journal.flush();
        if (history != null) history.flush();
    }

    public static void frame(boolean graph) {
        if (!graph && trial == null) return;
        long now = System.nanoTime();
        if (graph) GRAPH.frame(now);
        if (trial != null && now - trial.start >= 2_000_000_000L) trial.trace.frame(now);
    }

    public static int graphMicros(int i) { return GRAPH.micros(i); }
    public static void chunkLoaded() { if (trial != null) trial.chunk = true; }
    public static String spikes() {
        var runs = history().runs();
        if (selected == 0 && spikes != null) return spikes;
        if (selected >= runs.size() || runs.get(selected).spikes() == null) return "No test";
        return runs.get(selected).spikes();
    }
    private static long summaryRevision;
    public static long summaryRevision() { return summaryRevision; }
    public static boolean hasRun(int index) {
        return index >= 0 && index < history().runs().size();
    }

    public static void select(int index) {
        if (!hasRun(index)) return;
        selected = index;
        summaryRevision++;
    }

    public static String run(int index, boolean settings) {
        var runs = history().runs();
        if (index < 0 || index >= runs.size()) return "";
        var run = runs.get(index);
        return settings ? run.settings() : run.label();
    }

    public static void cycle() { summaryRevision++; selected = (selected + 1) % Math.max(1, history().runs().size()); }
    public static String entry(boolean settings) {
        var runs = history().runs();
        if (runs.isEmpty()) return "No tests";
        var run = runs.get(Math.min(selected, runs.size() - 1));
        return settings ? run.settings() : run.label();
    }
    public static String comparison() {
        var runs = history().runs();
        if (runs.size() < 2) return "Measure twice in the same scene";
        return runs.getFirst().comparison(runs.get(Math.clamp(selected, 1, runs.size() - 1)));
    }

    private record Change(net.minecraft.client.OptionInstance<Integer> option, int from, int to, String impact) {}
    private static Change revert;
    private static Trial baseline;
    private static HardwareAdvice.Adjustment adjustment;
    private static TrialResult comparison;

    public static String nextStep() {
        if (trial != null) return "Repeat the same route";
        if (revert != null) return comparison == null ? "Retest the same route" : comparison.verdict();
        if (completed == null) return "Measure in a world";
        return canTry() ? "Review the trade-off and apply" : advice().suggestion();
    }

    public static String trialDelta() {
        return comparison == null ? "Waiting for a second test" : comparison.delta();
    }

    public static boolean canKeep() {
        return revert != null && trial == null && comparison != null && comparison.comparable()
                && completed != null && completed.matches(Minecraft.getInstance())
                && revert.option.get() == revert.from;
    }
    private static Change suggestion() {
        if (completed == null || trial != null) return null;
        var options = Minecraft.getInstance().options;
        return switch (advice().adjustment()) {
            case CAP -> new Change(options.framerateLimit(), completed.limit,
                    Math.min(Options.UNLIMITED_FRAMERATE_CUTOFF, ((evaluatedTarget + 9) / 10) * 10),
                    "FPS cap, more power");
            case VIEW -> new Change(options.renderDistance(), completed.renderDistance,
                    completed.renderDistance - 2, "View, shorter horizon");
            case SIMULATION -> new Change(options.simulationDistance(), completed.simulationDistance,
                    Math.max(5, completed.simulationDistance - 2), "Simulation, fewer active chunks");
            case NONE -> null;
        };
    }
    private static String trialState = "No active trial";

    public static String trialState() {
        if (arming) return "Preparing change";
        return revert == null ? trialState : "Testing · " + revert.impact;
    }

    public static String confidence() {
        if (completed == null) return "No measurement";
        if (completed.chunk || "Variable workload".equals(advice().forecast())) return "Limited · varying workload";
        if (comparison != null && comparison.comparable()) return "Two comparable runs";
        return "One run · repeat to confirm";
    }

    public static boolean hasTrial() { return revert != null; }
    public static boolean canTry() {
        return !arming && !hasTrial() && completed != null && completed.matches(Minecraft.getInstance())
                && advice().adjustment() != HardwareAdvice.Adjustment.NONE;
    }
    public static String preview() {
        Change change = revert == null ? suggestion() : revert;
        if (change == null) return "Manual advice only";
        return revert == null ? change.impact + " " + change.from + " -> " + change.to
                : "Testing " + change.from + " (was " + change.to + ")";
    }
    public static void tryChange() {
        Change change = suggestion();
        if (!canTry() || change == null || change.option.get() != change.from) {
            notifyPlayer("Revert first or measure again");
            return;
        }
        var mc = Minecraft.getInstance();
        var measurement = completed;
        var proposed = advice().adjustment();
        arming = true;
        journal.arm(new TrialJournal.Entry(proposed, change.from, change.to)).whenCompleteAsync((saved, error) -> {
            if (!arming) return;
            arming = false;
            if (error != null || !Boolean.TRUE.equals(saved) || completed != measurement || !canTry()
                    || advice().adjustment() != proposed || change.option.get() != change.from) {
                journal.clear();
                notifyPlayer("Could not start trial. Measure again.");
                return;
            }
            applyTrial(change);
        }, mc::execute);
    }

    private static void applyTrial(Change change) {
        change.option.set(change.to);
        if (change.option.get() != change.to) {
            change.option.set(change.from);
            journal.clear();
            return;
        }
        baseline = completed;
        adjustment = advice().adjustment();
        comparison = null;
        summaryRevision++;
        revert = new Change(change.option, change.option.get(), change.from, change.impact);
    }
    public static void revert() {
        if (revert == null) return;
        if (revert.option.get() == revert.from) {
            trialState = "Trial undone";
            revert.option.set(revert.to);
            Minecraft.getInstance().options.save();
        }
        else { trialState = "Kept your newer setting"; notifyPlayer(trialState); }
        completed = null;
        goal = null;
        advice = new HardwareAdvice("No measurement", "Trial ended", "Measure again");
        clearTrial();
    }
    public static void keep() {
        if (!canKeep()) return;
        trialState = "Trial kept";
        Minecraft.getInstance().options.save();
        clearTrial();
    }
    private static void clearTrial() {
        journal.clear();
        summaryRevision++;
        revert = null;
        baseline = null;
        comparison = null;
        adjustment = null;
    }

    private static Trial completed;
    private static int evaluatedTarget;
    private static String goal;

    private static void evaluate() {
        AuroraConfig cfg = AuroraConfig.get();
        var preset = cfg.perfTarget == null ? AuroraConfig.PerformanceTarget.BALANCED : cfg.perfTarget;
        int target = preset.fps(cfg.perfCustomFps);
        if (goal != null && target == evaluatedTarget) return;
        summaryRevision++;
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
        comparison = null;
        completed = null;
        goal = null;
        selected = 0;
        summaryRevision++;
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
        final FrameTrace trace = new FrameTrace();
        final java.util.List<java.lang.management.GarbageCollectorMXBean> collectors = ManagementFactory.getGarbageCollectorMXBeans();
        boolean chunk, reload;
        void observe(Minecraft mc) {
            long count = 0;
            for (var bean : collectors) count += Math.max(0, bean.getCollectionCount());
            boolean loading = BackgroundReload.inProgress() || NativeUi.overlay(mc) instanceof net.minecraft.client.gui.screens.LoadingOverlay;
            trace.tick(count, chunk, loading || reload);
            reload = loading;
            chunk = false;
        }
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
        final java.lang.ref.WeakReference<Object> world;
        GameplayHistory.Run sample;
        boolean matches(Minecraft mc) {
            return mc.level != null && world.get() == mc.level
                    && mc.getWindow().getWidth() == width && mc.getWindow().getHeight() == height
                    && mc.options.enableVsync().get() == vsync && mc.options.framerateLimit().get() == limit
                    && mc.options.renderDistance().get() == renderDistance
                    && (!mc.hasSingleplayerServer() || mc.options.simulationDistance().get() == simulationDistance);
        }
        Trial(Minecraft mc) {
            world = new java.lang.ref.WeakReference<>(mc.level);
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
        if (baseline != null && (mc.level == null || baseline.world.get() != mc.level)) revert();
        if (trial == null && visibleUntil == 0 && !(com.aurora.client.hud.module.InfoModule.active(cfg) && cfg.infoPerformance && (cfg.infoShowCpu || cfg.infoShowGpu))) return;
        long now = System.nanoTime();
        if (now >= visibleUntil) visibleUntil = 0;
        Trial run = trial;
        if (run != null) run.observe(mc);
        if (run != null && (mc.level == null || NativeUi.screen(mc) != null || NativeUi.overlay(mc) != null
                || BackgroundReload.inProgress() || !mc.isWindowActive() || !run.matches(mc))) run.interrupted = true;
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
        summaryRevision++;
        trial = null;
        int n = run.count;
        run.observe(Minecraft.getInstance());
        spikes = run.trace.summary();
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
        selected = 0;
        run.sample = new GameplayHistory.Run(System.currentTimeMillis(), stats.averageFps(), stats.onePercentLowFps(),
                stats.p95Ms(), run.width, run.height, run.renderDistance, run.simulationDistance, run.limit, run.vsync, spikes);
        history().add(run.sample);
        if (baseline != null && baseline.world.get() == run.world.get())
            comparison = TrialResult.compare(baseline.sample, run.sample, adjustment, revert.from);
        goal = null;
        evaluate();
        result = Math.round(stats.averageFps()) + " FPS average, " + Math.round(stats.onePercentLowFps()) + " FPS 1% low";
        notifyPlayer(comparison == null ? "Results in Settings > Diagnostics" : comparison.verdict() + " - see Diagnostics");
    }
}
