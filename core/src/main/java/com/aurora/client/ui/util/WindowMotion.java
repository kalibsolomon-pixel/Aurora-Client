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
 * <p>Time is measured in drawn frames, not wall time (2026-12-09): the clock
 * starts on the first sample after {@link #beginOpen}/{@link #beginClose}, so
 * a slow {@code init()} or a screen switch never skips the first part of the
 * motion, and each sample advances it by at most {@link #MAX_FRAME_STEP_NS},
 * so a hitch frame (a cache rasterized on first use) delays the motion
 * instead of jumping it.
 *
 * <p>Honours {@code reducedMotion}: opening settles at {@code 1f} immediately,
 * and {@link #beginClose} invokes the close callback synchronously.
 */
public final class WindowMotion {

    private static final float REST_SCALE = 1f;
    /** Longest step one frame may advance the motion: a 24 fps frame. */
    static final long MAX_FRAME_STEP_NS = 42_000_000L;

    private final long openMs;
    private final long closeMs;
    private boolean open = true;
    private float from = 0f;
    private float linearFrom = 0f;
    /** Motion time since the transition began, advanced per sample. */
    private long elapsedNs;
    private double durationScale = 1;
    private long lastSampleNs;
    /** False until the first sample after a transition began; that sample starts the clock. */
    private boolean clockStarted;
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

    /** Starts (or restarts) the open transition from {@code 0 -> 1}; the clock starts on the next sample. */
    public void beginOpen(long nowNs) {
        this.open = true;
        this.closing = false;
        this.closeFired = false;
        this.onClosed = null;
        this.from = 0f;
        this.linearFrom = 0f;
        restartClock();
        this.started = true;
    }

    /**
     * Begins closing the window and invokes {@code finishClose} once the
     * close transition completes (or immediately when {@code reducedMotion}
     * is enabled). Repeated calls while already closing are ignored.
     */
    public void beginClose(long nowNs, boolean reducedMotion, Runnable finishClose) {
        if (closing) return;
        if (reducedMotion || Motion.durationScale() == 0) {
            closing = true;
            open = false;
            from = 0f;
            linearFrom = 0f;
            started = true;
            closeFired = true;
            if (finishClose != null) finishClose.run();
            return;
        }
        float current = rawProgress(false);
        float currentLinear = rawLinearProgress(false);
        this.closing = true;
        this.open = false;
        this.from = current;
        this.linearFrom = currentLinear;
        // Interrupting an open keeps the frame already on screen: the close
        // continues from it on the next sample with no gap or jump.
        restartClock();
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
        advance(nowNs);
        float p = rawProgress(reducedMotion);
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
        advance(nowNs);
        float u = rawLinearProgress(reducedMotion);
        if (closing && u <= 0f) {
            fireClosed();
        }
        return u;
    }

    private void restartClock() {
        durationScale = Motion.durationScale();
        elapsedNs = 0L;
        clockStarted = false;
    }

    private void advance(long nowNs) {
        started = true;
        if (!clockStarted) {
            clockStarted = true;
            lastSampleNs = nowNs;
            return;
        }
        long step = nowNs - lastSampleNs;
        lastSampleNs = nowNs;
        if (step > 0L) elapsedNs += Math.min(step, MAX_FRAME_STEP_NS);
    }

    private float rawProgress(boolean reducedMotion) {
        float target = open ? 1f : 0f;
        if (reducedMotion || from == target) return target;
        if (!started) return from;
        long durationMs = open ? openMs : closeMs;
        double durationNs = durationMs * 1_000_000.0 * durationScale * Math.abs(target - from);
        if (durationNs <= 0.0) return target;
        double elapsed = elapsedNs / durationNs;
        if (elapsed <= 0.0) return from;
        if (elapsed >= 1.0) return target;
        // Ease-out on open for crisp arrival; ease-out reversed (gentle acceleration) on close.
        double curve = open
                ? CubicBezier.EASE_OUT.at(elapsed)
                : 1.0 - CubicBezier.EASE_OUT.at(1.0 - elapsed);
        return (float) (from + (target - from) * curve);
    }

    private float rawLinearProgress(boolean reducedMotion) {
        float target = open ? 1f : 0f;
        if (reducedMotion || linearFrom == target) return target;
        if (!started) return linearFrom;
        long durationMs = open ? openMs : closeMs;
        double durationNs = durationMs * 1_000_000.0 * durationScale * Math.abs(target - linearFrom);
        if (durationNs <= 0.0) return target;
        double elapsed = elapsedNs / durationNs;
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
        float p = rawProgress(reducedMotion);
        return open ? p >= 1f : p <= 0f;
    }

    /** Scale factor for progress {@code p}: {@code 0.96 -> 1.0}, exactly {@code 1f} at rest. */
    public static float scale(float progress) {
        return progress >= 1f ? REST_SCALE : Motion.WINDOW_SCALE_FROM + (REST_SCALE - Motion.WINDOW_SCALE_FROM) * progress;
    }
}
