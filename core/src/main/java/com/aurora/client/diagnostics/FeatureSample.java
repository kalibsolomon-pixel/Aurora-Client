package com.aurora.client.diagnostics;

import java.util.Arrays;
import java.util.Locale;

/** A bounded, player-initiated sample of client tick handlers. All calls are client-thread only. */
public final class FeatureSample {
    private FeatureSample() {}
    private static final int TICKS = 200;
    private static String[] names;
    private static long[] nanos;
    private static int remaining;
    private static String result = "Start a sample in a world";

    public enum Stage { HUD, WORLD, MENU }
    private static final Stage[] STAGES = Stage.values();
    private static final long[] elapsed = new long[STAGES.length], calls = new long[STAGES.length];
    private static String rendering = "Start a sample in a world";

    public static String rendering() { return rendering; }

    public static void record(Stage stage, long duration) {
        if (!sampling()) return;
        elapsed[stage.ordinal()] += duration;
        calls[stage.ordinal()]++;
    }

    public static void start() {
        Arrays.fill(elapsed, 0);
        Arrays.fill(calls, 0);
        rendering = "Sampling";
        remaining = TICKS;
        nanos = null;
        result = "Close menus and play for 10 seconds";
    }

    public static boolean sampling() { return remaining > 0; }
    public static String result() { return result; }

    public static void begin(int count, boolean inWorld) {
        if (!inWorld) {
            remaining = 0;
            names = null;
            nanos = null;
            rendering = result = "Join a world and try again";
        } else if (nanos == null || count != nanos.length) {
            remaining = TICKS;
            names = new String[count];
            nanos = new long[count];
        }
    }

    public static void record(int index, String id, long elapsed) {
        names[index] = id;
        nanos[index] += elapsed;
    }

    public static void end() {
        if (--remaining != 0) return;
        Integer[] order = new Integer[nanos.length];
        Arrays.setAll(order, i -> i);
        Arrays.sort(order, (a, b) -> Long.compare(nanos[b], nanos[a]));
        var lines = new java.util.ArrayList<String>();
        for (int i = 0; i < Math.min(3, order.length); i++) {
            int index = order[i];
            var feature = com.aurora.client.feature.FeatureCatalog.feature(names[index]);
            lines.add(String.format(Locale.ROOT, "%s %.1f", feature == null ? names[index].replace('_', ' ') : feature.name(),
                    nanos[index] / (TICKS * 1000.0)));
        }
        result = String.join(" / ", lines);
        lines.clear();
        for (int i = 0; i < STAGES.length; i++)
            lines.add(calls[i] == 0 ? "-" : String.format(Locale.ROOT, "%.1f", elapsed[i] / (calls[i] * 1000.0)));
        rendering = String.join(" / ", lines);
        names = null;
        nanos = null;
    }
}
