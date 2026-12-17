package com.aurora.client.util;

/** Estimate the on-screen displacement during a short exposure from the camera's angular velocity. */
public final class CameraBlur {
    private boolean valid;
    private float yaw, pitch;
    public float u, v;

    public void reset() { valid = false; u = v = 0; }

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
                || width <= 0 || height <= 0 || dx * dx + dy * dy > 900) return;
        double exposure = PackTweaksMath.clampMotionBlur(strength) / (60 * dt);
        double scale = Math.PI / 360 * exposure / Math.tan(Math.toRadians(fov * .5));
        double length = Math.hypot(dx, dy) * scale;
        if (length * height < .5) return;
        scale *= Math.min(1, .035 / length);
        u = (float) (dx * scale * height / width);
        v = (float) (-dy * scale);
    }
}
