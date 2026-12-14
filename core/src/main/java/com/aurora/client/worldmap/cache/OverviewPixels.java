package com.aurora.client.worldmap.cache;

/** The two terrain readers share the same alpha threshold and channel rounding. */
public final class OverviewPixels {
    public static final int DOWN = 8;
    public static final int SIZE = WorldMapSize.BLOCKS / DOWN;
    private static final int COVERAGE = DOWN * DOWN * 255 * 15 / 100;

    private OverviewPixels() {}

    /** Reduce eight rows of the on-disk ABGR surface into one ABGR overview row. */
    public static void sampleRow(int[] strip, int[] dest, int offset) {
        for (int tx = 0; tx < SIZE; tx++) {
            int alpha = 0, green = 0;
            long redBlue = 0;
            for (int y = 0; y < DOWN; y++) {
                int start = y * WorldMapSize.BLOCKS + tx * DOWN;
                for (int x = 0; x < DOWN; x++) {
                    int p = strip[start + x];
                    if (p == 0) continue;
                    int a = p >>> 24;
                    alpha += a;
                    // Each sum fits in 22 bits, so red cannot carry into blue.
                    redBlue += (((long) (p & 0xff0000) << 16) | (p & 255)) * a;
                    green += ((p >>> 8) & 255) * a;
                }
            }
            dest[offset + tx] = pack(alpha, (int) (redBlue >>> 32), green, (int) redBlue);
        }
    }

    /** Pack weighted channels in the caller's order. Sparse coverage stays transparent. */
    public static int pack(int alpha, int high, int green, int low) {
        if (alpha < COVERAGE) return 0;
        int half = alpha / 2;
        return 0xff000000 | ((high + half) / alpha << 16) | ((green + half) / alpha << 8)
                | (low + half) / alpha;
    }
}
