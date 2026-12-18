package com.aurora.client.util;

/** Third-person angles in radians. All phases come from the interpolated vanilla render state. */
public final class PlayerPose {
    private PlayerPose() {}

    public static float ease(float phase) {
        float t = Math.clamp(phase, 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    /** Blend along the short arc, including across the wrap in a swimming stroke. */
    public static float blend(float start, float target, float weight) {
        return start + (float) Math.IEEEremainder(target - start, 2 * Math.PI) * weight;
    }

    public static float consumePitch(float ticks, float look, boolean drink) {
        float nod = (float) Math.cos(ticks * (drink ? 0.65 : 1.55));
        return (drink ? -1.59f : -1.56f) + nod * (drink ? 0.035f : 0.095f)
                + Math.clamp(look, -0.55f, 0.7f) * 0.65f;
    }

    /** Keep the original shield pose through the vanilla 30 degree turn, then follow further. */
    public static float shieldTurn(float yaw) {
        float limit = (float) Math.PI / 6;
        return Math.clamp(yaw, -1.22f, 1.22f) - Math.clamp(yaw, -limit, limit);
    }

    public static float stride(float distance, float speed) {
        return (float) Math.sin(distance * 0.67f) * ease(speed * 2.5f);
    }
}
