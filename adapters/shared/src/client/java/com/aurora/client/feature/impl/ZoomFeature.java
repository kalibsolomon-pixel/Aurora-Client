package com.aurora.client.feature.impl;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.Feature;
import com.aurora.client.util.AuroraKey;
import net.minecraft.client.Minecraft;

/**
 * Hold-to-zoom with time-based quadratic ease-in-out, plus live
 * scroll-wheel zoom adjustment while the key is held.
 *
 * <p>While zoomed, scrolling the MouseHandler wheel multiplies the zoom level by
 * {@link #scrollMultiplier}. The multiplier resets to 1.0 when the zoom
 * key is released, so the next zoom starts at the config-defined level.
 */
public class ZoomFeature implements Feature {
    public static final String ID = "zoom";

    private static volatile boolean zooming;

    // Scroll-wheel multiplier stacked on top of config zoom level.
    private static volatile double scrollMultiplier = 1.0;
    private static final double MULT_MIN = 1.0;
    private static final double MULT_MAX = 8.0;
    private static final double MULT_STEP = 1.12; // per scroll click (geometric)

    // Animation state.
    private static long   animStartNanos;
    private static double animFromDivisor = 1.0;
    private static volatile double animToDivisor = 1.0;
    private static double animDurationMs  = 200.0;

    @Override public String id() { return ID; }

    @Override
    public void onTick(Minecraft client) {
        syncHoldState(client);
    }

    /**
     * Synchronizes zoom hold state. Called both per-tick and at frame rate so
     * zoom-in and release animations begin on the very next frame rather than
     * waiting up to 50 ms for the next client tick.
     */
    public static void syncHoldState(Minecraft client) {
        AuroraConfig cfg = AuroraConfig.get();
        boolean down = cfg.zoomEnabled && client != null && client.player != null && AuroraKey.isDown(cfg.zoomKey);
        if (!down && !zooming) return;
        zooming = down;
        if (!down) scrollMultiplier = 1.0;
        beginAnim(down ? effectiveTargetDivisor(cfg) : 1.0, Math.max(10.0, cfg.zoomSmoothness * 1000.0));
    }

    /** Called by MouseMixin on scroll when active. Positive v = scroll up = zoom in. */
    public static void onScroll(double vertical) {
        if (!isActive()) return;
        if (vertical > 0) {
            scrollMultiplier = Math.min(MULT_MAX, scrollMultiplier * MULT_STEP);
        } else if (vertical < 0) {
            scrollMultiplier = Math.max(MULT_MIN, scrollMultiplier / MULT_STEP);
        }

        AuroraConfig cfg = AuroraConfig.get();
        beginAnim(effectiveTargetDivisor(cfg), Math.max(60.0, cfg.zoomSmoothness * 400.0));
    }

    public static boolean isActive() {
        return zooming && AuroraConfig.get().zoomEnabled;
    }

    /**
     * Both mouse paths scale the live value at the point of use. Options always owns the original.
     * Solves vanilla's cubic turn-rate curve {@code (s * 0.6 + 0.2)^3} against the live FOV divisor
     * so angular screen speed stays 1:1 with the animated zoom level instead of snapping.
     */
    public static double mouseSensitivity(double sensitivity) {
        if (!AuroraConfig.get().zoomEnabled) return sensitivity;
        double divisor = getCurrentFovDivisor();
        if (divisor <= 1.001) return sensitivity;
        double base = sensitivity * 0.6 + 0.2;
        double scaled = base / Math.cbrt(divisor);
        return (scaled - 0.2) / 0.6;
    }

    private static double effectiveTargetDivisor(AuroraConfig cfg) {
        double base = Math.max(1.01, cfg.zoomLevel);
        return Math.min(80.0, base * scrollMultiplier);
    }

    private static void beginAnim(double target, double durationMs) {
        if (Math.abs(target - animToDivisor) < 0.0005) return;
        animFromDivisor = getCurrentFovDivisor();
        animToDivisor = target;
        animStartNanos = System.nanoTime();
        animDurationMs = durationMs;
    }

    public static double getCurrentFovDivisor() {
        double elapsed = (System.nanoTime() - animStartNanos) / 1_000_000.0;
        if (elapsed <= 0) return animFromDivisor;
        if (elapsed >= animDurationMs) return animToDivisor;
        double t = elapsed / animDurationMs;
        return animFromDivisor + (animToDivisor - animFromDivisor) * easeInOutQuad(t);
    }

    private static double easeInOutQuad(double t) {
        if (t < 0.5) return 2.0 * t * t;
        double u = -2.0 * t + 2.0;
        return 1.0 - (u * u) / 2.0;
    }
}
