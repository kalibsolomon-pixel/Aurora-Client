package com.aurora.client.media;

/** Time-based motion shared by the Now Playing widget and its settings preview. */
public final class MediaMotion {
    private MediaMotion() {}

    /** A gap belongs to one full title traversal. Only the start of a cycle dwells. */
    public static float offset(long playedNs, int stride, int em) {
        if (stride <= 0) return 0;
        double speed = Math.max(1, em) * 2.3;
        double time = playedNs / 1e9 % (1.2 + stride / speed);
        return (float) (Math.max(0, time - 1.2) * speed);
    }

    /** One envelope per band. Repeated samples do not restart a transition. */
    public static final class Band {
        private float from, target;
        private long start, duration;

        public float level(int sample, long now, boolean reduced) {
            float value = now - start >= duration ? target
                    : from + (target - from) * ((float) (now - start) / duration);
            float next = sample / 15f;
            if (next != target) {
                from = value;
                target = next;
                start = now;
                duration = target > from ? (reduced ? 125_000_000L : 50_000_000L) : 150_000_000L;
            }
            return value;
        }
    }
}
