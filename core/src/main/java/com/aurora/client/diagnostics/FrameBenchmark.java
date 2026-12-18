package com.aurora.client.diagnostics;

import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The short benchmark inside the diagnostics report (ADR 0004): frame times
 * over a few seconds of whatever is on screen, and Aurora's own share of each
 * frame against the overhead budget (ADR 0005).
 *
 * <p>{@link #onFrame} is called once per rendered frame from the frame-head
 * mixin. While no benchmark is running it reads one volatile flag and
 * returns. A run discards a warm-up period, records frame intervals and
 * Aurora's time per frame ({@link AuroraCost}) into fixed buffers, and hands
 * the {@link Stats} to its callback on the render thread. No Minecraft imports.
 */
public final class FrameBenchmark {
    private FrameBenchmark() {}

    /** Enough for the full run at 2000 fps; a faster run simply ends early. */
    private static final int CAPACITY = 16_384;

    /**
     * What the run measured. Times are milliseconds. The Aurora figures are the
     * time inside Aurora's entry points per frame; glass and fills are averages.
     */
    public record Stats(int frames, double seconds, double averageFps, double onePercentLowFps,
                        double medianMs, double p95Ms, double p99Ms, double maxMs, double fillsPerFrame,
                        double auroraMeanMs, double auroraMedianMs, double auroraP95Ms,
                        double glassPerFrame) {

        /**
         * Summarize frame intervals and Aurora's time per frame (nanoseconds,
         * one entry per interval). Null when there is nothing to summarize.
         */
        public static Stats of(long[] intervalsNanos, long[] auroraNanos, int count, long fills, long glass) {
            if (intervalsNanos == null || count <= 0) return null;
            return summarizeInPlace(Arrays.copyOf(intervalsNanos, count),
                    auroraNanos == null ? null : Arrays.copyOf(auroraNanos, count), count, fills, glass);
        }

        /** The benchmark owns both buffers. Only the recorded prefix belongs to this run. */
        private static Stats summarizeInPlace(long[] sorted, long[] aurora, int count, long fills, long glass) {
            if (count == 0) return null;
            Arrays.sort(sorted, 0, count);
            long total = 0;
            for (int i = 0; i < count; i++) total += sorted[i];
            if (total <= 0) return null;
            // 1% low: the average frame rate over the slowest 1% of frames (at least one).
            int slowCount = Math.max(1, count / 100);
            long slowTotal = 0;
            for (int i = count - slowCount; i < count; i++) slowTotal += sorted[i];
            long auroraTotal = 0;
            if (aurora != null) {
                Arrays.sort(aurora, 0, count);
                for (int i = 0; i < count; i++) auroraTotal += aurora[i];
            }
            double seconds = total / 1e9;
            return new Stats(count, seconds, count / seconds, slowCount / (slowTotal / 1e9),
                    percentile(sorted, count, 0.50) / 1e6, percentile(sorted, count, 0.95) / 1e6,
                    percentile(sorted, count, 0.99) / 1e6, sorted[count - 1] / 1e6, (double) fills / count,
                    auroraTotal / 1e6 / count, percentile(aurora, count, 0.50) / 1e6, percentile(aurora, count, 0.95) / 1e6,
                    (double) glass / count);
        }

        private static double percentile(long[] sorted, int count, double p) {
            if (sorted == null) return 0;
            return sorted[(int) Math.ceil(p * count) - 1];
        }
    }

    private static volatile boolean active;

    /** Loaded by start(), so idle frames never reserve the sample buffers. */
    private static final class Samples {
        static long[] INTERVALS = new long[CAPACITY];
        static long[] AURORA = new long[CAPACITY];
        static int limit = CAPACITY;
        static int count;
    }

    private static long warmupUntil, endAt, lastFrame, lastAurora, fillsAtStart, glassAtStart;
    private static LongSupplier fillCounter, glassCounter;
    private static Consumer<Stats> callback;
    private static int[] calibrationWindows;

    /** True while a run is in progress. */
    public static boolean running() { return active; }

    /**
     * Start a run. Call from the render thread.
     *
     * @param warmupSeconds  frames in this period are ignored (a screen is closing)
     * @param measureSeconds how long to record after the warm-up
     * @param fills          running total of UI fills submitted, for a per-frame average
     * @param glass          running total of glass panels captured, for a per-frame average
     * @param onDone         receives the result on the render thread; null if no frame was seen
     * @return false if a run is already in progress
     */
    public static boolean start(double warmupSeconds, double measureSeconds,
                                LongSupplier fills, LongSupplier glass, Consumer<Stats> onDone) {
        if (active) return false;
        return startWithCapacity(warmupSeconds, measureSeconds, fills, glass, onDone, CAPACITY);
    }

    /** Longer hardware calibration also covers clients rendering above 2,000 fps. */
    public static boolean calibrate(int[] fps, Consumer<Stats> onDone) {
        if (active) return false;
        calibrationWindows = fps;
        return startWithCapacity(2, 8, null, null, onDone, 65_536);
    }

    private static boolean startWithCapacity(double warmupSeconds, double measureSeconds, LongSupplier fills,
                                             LongSupplier glass, Consumer<Stats> onDone, int limit) {
        if (Samples.INTERVALS.length < limit) {
            Samples.INTERVALS = new long[limit];
            Samples.AURORA = new long[limit];
        }
        Samples.limit = limit;
        Samples.count = 0;
        long now = System.nanoTime();
        lastFrame = 0;
        warmupUntil = now + (long) (warmupSeconds * 1e9);
        endAt = warmupUntil + (long) (measureSeconds * 1e9);
        fillCounter = fills;
        glassCounter = glass;
        callback = onDone;
        active = true;
        return true;
    }

    /** Once per rendered frame, on the render thread. */
    public static void onFrame() {
        if (!active) return;
        long now = System.nanoTime();
        if (now < warmupUntil) return;
        long aurora = AuroraCost.totalNanos();
        if (lastFrame == 0) {
            lastFrame = now;
            lastAurora = aurora;
            fillsAtStart = read(fillCounter);
            glassAtStart = read(glassCounter);
            return;
        }
        Samples.INTERVALS[Samples.count] = now - lastFrame;
        Samples.AURORA[Samples.count++] = aurora - lastAurora;
        lastFrame = now;
        lastAurora = aurora;
        if (now >= endAt || Samples.count == Samples.limit) finish();
    }

    /**
     * End a run that produced no frames: call from the client tick, so a
     * session without the frame hook still gets its report.
     */
    public static void tick() {
        if (active && System.nanoTime() > endAt + 2_000_000_000L) finish();
    }

    private static long read(LongSupplier counter) {
        return counter == null ? 0 : counter.getAsLong();
    }

    // Count actual frame completions before the percentile calculation sorts the samples.
    // A stall spanning whole seconds must leave empty windows in the series.
    static void countWindows(long[] intervals, int count, int[] windows) {
        Arrays.fill(windows, 0);
        long elapsed = 0;
        for (int i = 0; i < count; i++) {
            elapsed += intervals[i];
            int second = (int) ((elapsed - 1) / 1_000_000_000L);
            if (second >= windows.length) break;
            windows[second]++;
        }
    }

    private static void finish() {
        active = false;
        if (calibrationWindows != null) {
            countWindows(Samples.INTERVALS, Samples.count, calibrationWindows);
            calibrationWindows = null;
        }
        Stats stats = Stats.summarizeInPlace(Samples.INTERVALS, Samples.AURORA, Samples.count,
                read(fillCounter) - fillsAtStart, read(glassCounter) - glassAtStart);
        Consumer<Stats> done = callback;
        callback = null;
        fillCounter = null;
        glassCounter = null;
        if (done != null) done.accept(stats);
    }
}
