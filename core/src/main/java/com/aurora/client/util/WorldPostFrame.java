package com.aurora.client.util;

/** Routes the two render hooks without advancing the camera or frame history twice. */
public final class WorldPostFrame {
    public enum Pass { COMBINED, BLUR_ONLY, SATURATION_ONLY, SKIP }

    private boolean blurredBeforeHands;
    private boolean finished;

    public void beginFrame() {
        blurredBeforeHands = false;
        finished = false;
    }

    public Pass next(boolean beforeHands, float saturation) {
        if (finished) return Pass.SKIP;
        if (beforeHands) {
            if (blurredBeforeHands) return Pass.SKIP;
            blurredBeforeHands = true;
            return Pass.BLUR_ONLY;
        }
        finished = true;
        // Third person, exports and a missed hand hook all use the normal GUI pass.
        if (!blurredBeforeHands) return Pass.COMBINED;
        return saturation == 1f ? Pass.SKIP : Pass.SATURATION_ONLY;
    }
}
