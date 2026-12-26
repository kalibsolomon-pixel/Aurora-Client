package com.aurora.client.util;

/**
 * Estimate the on-screen displacement during a short exposure from the camera's
 * angular velocity, filtered over a short real-time window so high frame rates
 * (240–4,000+ FPS) stay smooth across discrete 1–8 kHz mouse polling reports.
 */
public final class CameraBlur {
    /** Real-time exponential smoothing constant (~4.5 ms: transparent at 60 Hz, smooth at 3,000 FPS). */
    private static final double TAU_SECONDS = 0.0045;
    /** Clear lingering smoothed velocity after this long without camera motion. */
    private static final double IDLE_CLEAR_SECONDS = 0.012;
    /** Sub-ms frames (> 500 FPS) ramp into the EMA instead of seeding a single report spike. */
    private static final double SEED_MIN_DT_SECONDS = 0.002;
    /** Smoothstep fade bounds in screen pixels, replacing a hard binary cutoff. */
    private static final double FADE_MIN_PX = 0.20;
    private static final double FADE_MAX_PX = 0.75;

    private boolean valid;
    private boolean velocitySeeded;
    private float yaw, pitch;
    private double velYaw, velPitch;
    private double idleSeconds;
    public float u, v;

    public void reset() {
        valid = false;
        velocitySeeded = false;
        velYaw = velPitch = 0;
        idleSeconds = 0;
        u = v = 0;
    }

    public void update(float nextYaw, float nextPitch, float fov, double dt, int width, int height, double strength) {
        float dx = (nextYaw - yaw) % 360;
        if (dx > 180) dx -= 360;
        if (dx < -180) dx += 360;
        float dy = nextPitch - pitch;
        yaw = nextYaw;
        pitch = nextPitch;
        u = v = 0;
        boolean ready = valid;
        valid = Float.isFinite(yaw) && Float.isFinite(pitch);
        if (!ready || !valid || !(dt > 0 && dt < .1) || !(fov > 1 && fov < 179)
                || width <= 0 || height <= 0 || dx * dx + dy * dy > 900) {
            velocitySeeded = false;
            velYaw = velPitch = 0;
            idleSeconds = 0;
            return;
        }
        double clampedStrength = PackTweaksMath.clampMotionBlur(strength);
        if (clampedStrength <= 0.001) {
            velocitySeeded = false;
            velYaw = velPitch = 0;
            idleSeconds = 0;
            return;
        }
        if (dx == 0f && dy == 0f) {
            idleSeconds += dt;
            if (idleSeconds >= IDLE_CLEAR_SECONDS) {
                velocitySeeded = false;
                velYaw = velPitch = 0;
                return;
            }
        } else {
            idleSeconds = 0;
        }
        double rawVx = dx / dt;
        double rawVy = dy / dt;
        if (!velocitySeeded && dt >= SEED_MIN_DT_SECONDS && (dx != 0f || dy != 0f)) {
            velYaw = rawVx;
            velPitch = rawVy;
            velocitySeeded = true;
        } else {
            double alpha = -Math.expm1(-dt / TAU_SECONDS);
            velYaw += (rawVx - velYaw) * alpha;
            velPitch += (rawVy - velPitch) * alpha;
            if (dx != 0f || dy != 0f) velocitySeeded = true;
        }
        double speed = Math.sqrt(velYaw * velYaw + velPitch * velPitch);
        if (!(speed > 0)) return;
        double exposure = clampedStrength / 60.0;
        double scale = Math.PI / 360.0 * exposure / Math.tan(Math.toRadians(fov * 0.5));
        double length = speed * scale;
        double px = length * height;
        if (px <= FADE_MIN_PX) return;
        if (px < FADE_MAX_PX) {
            double t = (px - FADE_MIN_PX) / (FADE_MAX_PX - FADE_MIN_PX);
            scale *= t * t * (3.0 - 2.0 * t);
        }
        scale *= Math.min(1.0, 0.035 / length);
        u = (float) (velYaw * scale * height / width);
        v = (float) (-velPitch * scale);
    }
}
