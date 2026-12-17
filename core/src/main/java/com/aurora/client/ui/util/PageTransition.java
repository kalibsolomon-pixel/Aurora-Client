package com.aurora.client.ui.util;

/**
 * Directional 160 ms ease-out slide + fade for tab and page switches
 * (design language §9). Applies purely as a pose translation on already-cached
 * layers with zero cache invalidation.
 */
public final class PageTransition {

    private int direction = 0; // +1 entering from right, -1 entering from left
    private long startedNs = 0L;
    private boolean active = false;

    /** Triggers a directional transition: {@code +1} forward/right, {@code -1} backward/left. */
    public void trigger(int dir, long nowNs) {
        this.direction = dir >= 0 ? 1 : -1;
        this.startedNs = nowNs;
        this.active = true;
    }

    /** Clears any in-flight transition (idle at rest). */
    public void reset() {
        this.active = false;
        this.direction = 0;
    }

    /** Eased progress in {@code [0, 1]}; always {@code 1f} at rest or under reduced motion. */
    public float progress(long nowNs, boolean reducedMotion) {
        double scale = Motion.durationScale();
        if (!active || reducedMotion || scale == 0) {
            active = false;
            return 1f;
        }
        double durationNs = Motion.PAGE_MS * 1_000_000.0 * scale;
        double elapsed = (nowNs - startedNs) / durationNs;
        if (elapsed <= 0.0) return 0f;
        if (elapsed >= 1.0) {
            active = false;
            return 1f;
        }
        return (float) CubicBezier.EASE_OUT.at(elapsed);
    }

    /** Horizontal pose translation in GUI pixels (0 at rest or under reduced motion). */
    public float offsetX(long nowNs, boolean reducedMotion) {
        float p = progress(nowNs, reducedMotion);
        if (p >= 1f) return 0f;
        return direction * Motion.PAGE_SLIDE_PX * (1f - p);
    }

    public boolean isActive(long nowNs, boolean reducedMotion) {
        return progress(nowNs, reducedMotion) < 1f;
    }
}
