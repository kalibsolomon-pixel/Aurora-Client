package com.aurora.client.ui.util;

/**
 * Window open/close motion state machine (design language §9).
 *
 * <p>Windows enter over {@link Motion#WINDOW_OPEN_MS} (180 ms, ease-out,
 * {@link Motion#WINDOW_SCALE_FROM} → 1.0 + fade) and close over
 * {@link Motion#WINDOW_CLOSE_MS} (120 ms, ease-in, 1.0 → 0.96 + fade).
 * Glass stays at its native screen rectangle and never scales; only the
 * window chrome and content pose animate while {@code progress < 1f}.
 *
 * <p>Honours {@code reducedMotion}: opening settles at {@code 1f} immediately,
 * and {@link #beginClose} invokes the close callback synchronously.
 */
public final class WindowMotion {

    private static final float REST_SCALE = 1f;

    private final long openMs;
    private final long closeMs;
    private boolean open = true;
    private float from = 0f;
    private float linearFrom = 0f;
    private long startedNs;
    private boolean started;
    private boolean closing;
    private boolean closeFired;
    private Runnable onClosed;

    public WindowMotion() {
        this(Motion.WINDOW_OPEN_MS, Motion.WINDOW_CLOSE_MS);
    }

    public WindowMotion(long openMs, long closeMs) {
        this.openMs = Math.max(1L, openMs);
        this.closeMs = Math.max(1L, closeMs);
    }

    /** Starts (or restarts) the open transition from {@code 0 -> 1}. */
    public void beginOpen(long nowNs) {
        this.open = true;
        this.closing = false;
        this.closeFired = false;
        this.onClosed = null;
        this.from = 0f;
        this.linearFrom = 0f;
        this.startedNs = nowNs;
        this.started = true;
    }

    /**
     * Begins closing the window and invokes {@code finishClose} once the
     * close transition completes (or immediately when {@code reducedMotion}
     * is enabled). Repeated calls while already closing are ignored.
     */
    public void beginClose(long nowNs, boolean reducedMotion, Runnable finishClose) {
        if (closing) return;
        if (reducedMotion) {
            closing = true;
            open = false;
            from = 0f;
            linearFrom = 0f;
            started = true;
            closeFired = true;
            if (finishClose != null) finishClose.run();
            return;
        }
        float current = rawProgress(nowNs, false);
        float currentLinear = rawLinearProgress(nowNs, false);
        this.closing = true;
        this.open = false;
        this.from = current;
        this.linearFrom = currentLinear;
        this.startedNs = nowNs;
        this.started = true;
        this.onClosed = finishClose;
        this.closeFired = false;
        if (current <= 0f && currentLinear <= 0f) {
            fireClosed();
        }
    }

    /**
     * Advances and returns the current progress in {@code [0, 1]}.
     * Fires the pending close callback once when a closing transition hits {@code 0}.
     */
    public float progress(long nowNs, boolean reducedMotion) {
        if (!started) {
            started = true;
            startedNs = nowNs;
        }
        float p = rawProgress(nowNs, reducedMotion);
        if (closing && p <= 0f) {
            fireClosed();
        }
        return p;
    }

    /**
     * Advances and returns the linear progress in {@code [0, 1]} for callers
     * that apply their own multi-axis curve (such as {@link GenieTransition}).
     * Fires the pending close callback once when a closing transition hits {@code 0}.
     */
    public float linearProgress(long nowNs, boolean reducedMotion) {
        if (!started) {
            started = true;
            startedNs = nowNs;
        }
        float u = rawLinearProgress(nowNs, reducedMotion);
        if (closing && u <= 0f) {
            fireClosed();
        }
        return u;
    }

    private float rawProgress(long nowNs, boolean reducedMotion) {
        float target = open ? 1f : 0f;
        if (reducedMotion || from == target) return target;
        if (!started) return from;
        long durationMs = open ? openMs : closeMs;
        double durationNs = durationMs * 1_000_000.0 * Math.abs(target - from);
        if (durationNs <= 0.0) return target;
        double elapsed = (nowNs - startedNs) / durationNs;
        if (elapsed <= 0.0) return from;
        if (elapsed >= 1.0) return target;
        // Ease-out on open for crisp arrival; ease-out reversed (gentle acceleration) on close.
        double curve = open
                ? CubicBezier.EASE_OUT.at(elapsed)
                : 1.0 - CubicBezier.EASE_OUT.at(1.0 - elapsed);
        return (float) (from + (target - from) * curve);
    }

    private float rawLinearProgress(long nowNs, boolean reducedMotion) {
        float target = open ? 1f : 0f;
        if (reducedMotion || linearFrom == target) return target;
        if (!started) return linearFrom;
        long durationMs = open ? openMs : closeMs;
        double durationNs = durationMs * 1_000_000.0 * Math.abs(target - linearFrom);
        if (durationNs <= 0.0) return target;
        double elapsed = (nowNs - startedNs) / durationNs;
        if (elapsed <= 0.0) return linearFrom;
        if (elapsed >= 1.0) return target;
        return (float) (linearFrom + (target - linearFrom) * elapsed);
    }

    public boolean isOpening() { return open && !closing; }

    private void fireClosed() {
        if (closeFired) return;
        closeFired = true;
        Runnable cb = onClosed;
        onClosed = null;
        if (cb != null) cb.run();
    }

    public boolean isClosing() { return closing; }

    public boolean isAtRest(long nowNs, boolean reducedMotion) {
        float p = rawProgress(nowNs, reducedMotion);
        return open ? p >= 1f : p <= 0f;
    }

    /** Scale factor for progress {@code p}: {@code 0.96 -> 1.0}, exactly {@code 1f} at rest. */
    public static float scale(float progress) {
        return progress >= 1f ? REST_SCALE : Motion.WINDOW_SCALE_FROM + (REST_SCALE - Motion.WINDOW_SCALE_FROM) * progress;
    }
}
