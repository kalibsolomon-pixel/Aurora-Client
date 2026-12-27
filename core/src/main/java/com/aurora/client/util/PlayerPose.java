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
        double diff = target - start;
        if (diff > -Math.PI && diff < Math.PI) return start + (float) diff * weight;
        return start + (float) Math.IEEEremainder(diff, 2 * Math.PI) * weight;
    }

    public static float consumePitch(float ticks, float look, boolean drink) {
        float pitch = drink ? -1.59f + 0.035f * (float) Math.cos(ticks * 0.65)
                : -1.32f - 0.23f * Meal.BITE.contact(ticks, false);
        return pitch + Math.clamp(look, -0.55f, 0.7f) * 0.65f;
    }

    /** Pitches in radians, wrist rotation in degrees. Both render passes share one contact curve. */
    public enum Meal {
        BITE(8, 0, 0.065f, -1.28f, 0.32f, 12, 8),
        SIP(10, -0.15f, -0.17f, -1.58f, 0.20f, 65, 20),
        BOWL(10, 0.26f, -0.10f, -1.35f, 0.13f, 18, 24);

        private final float period, head, nod, arm, lift, wrist, tip;

        Meal(float period, float head, float nod, float arm, float lift, float wrist, float tip) {
            this.period = period;
            this.head = head;
            this.nod = nod;
            this.arm = arm;
            this.lift = lift;
            this.wrist = wrist;
            this.tip = tip;
        }

        public float contact(float ticks, boolean reducedMotion) {
            if (reducedMotion) return 0.75f;
            float phase = 0.5f + 0.5f * (float) Math.cos(ticks * (2 * Math.PI / period));
            return this == BITE ? phase : ease(phase);
        }

        public float headPitch(float contact) { return head + nod * contact; }
        public float armPitch(float contact, float look) {
            return arm - lift * contact + Math.clamp(look, -0.55f, 0.7f) * 0.6f;
        }
        public float wristDegrees(float contact) { return wrist + tip * contact; }
    }

    /** The bristles cross the centre at the vanilla dust event, five ticks into each stroke. */
    public static float brushSweep(float ticks) {
        return (float) Math.sin(ticks * Math.PI / 5);
    }

    public static float hornLift(float ticks) {
        return ease(ticks / 6) + 0.08f * (float) Math.sin(Math.PI * Math.clamp(ticks / 12, 0f, 1f));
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
