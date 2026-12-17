package com.aurora.client.media;

/** Worker-owned Hann-windowed FFT. Publish only sixteen logarithmic band levels, 4 bits each. */
public final class AudioSpectrum {
    public static final int BANDS = 16;
    private static final int N = 1024;
    private final double[] re = new double[N], im = new double[N], window = new double[N];
    private final int[] band = new int[N / 2];
    private int cursor;
    private volatile long levels;
    private volatile long published;

    public AudioSpectrum(int rate) {
        if (rate <= 0) throw new IllegalArgumentException("Invalid sample rate");
        for (int i = 0; i < N; i++) window[i] = .5 - .5 * Math.cos(2 * Math.PI * i / N);
        for (int i = 1; i < band.length; i++) {
            double hz = (double) i * rate / N;
            band[i] = Math.clamp((int) (Math.log(hz / 60) / Math.log(16000.0 / 60) * BANDS), 0, BANDS - 1);
        }
    }

    public void sample(double value) {
        int i = Integer.reverse(cursor) >>> (Integer.SIZE - Integer.numberOfTrailingZeros(N));
        re[i] = value * window[cursor];
        im[i] = 0;
        if (++cursor < N) return;
        cursor = 0;
        for (int size = 2; size <= N; size *= 2) {
            double step = -2 * Math.PI / size;
            double cos = Math.cos(step), sin = Math.sin(step);
            double x = 1, y = 0;
            for (int j = 0; j < size / 2; j++) {
                for (int k = j; k < N; k += size) {
                    int r = k + size / 2;
                    double a = x * re[r] - y * im[r], b = x * im[r] + y * re[r];
                    re[r] = re[k] - a;
                    im[r] = im[k] - b;
                    re[k] += a;
                    im[k] += b;
                }
                double nextX = x * cos - y * sin;
                y = x * sin + y * cos;
                x = nextX;
            }
        }
        long packed = 0;
        double peak = 0;
        for (int k = 1; k < band.length; k++) {
            peak = Math.max(peak, re[k] * re[k] + im[k] * im[k]);
            if (k == band.length - 1 || band[k + 1] != band[k]) {
                // Wider dynamic range for quiet desktop mixes, with 5 dB per step.
                int level = Math.clamp((int) Math.round(16 + 2.0 * Math.log10(peak / (N * N / 16.0))), 0, 15);
                if (peak > 0) packed |= (long) level << (4 * band[k]);
                peak = 0;
            }
        }
        levels = packed;
        published = System.nanoTime();
    }

    public long levels(long now) { return now - published > 150_000_000L ? 0 : levels; }
}
