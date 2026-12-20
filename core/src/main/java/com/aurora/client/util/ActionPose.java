package com.aurora.client.util;

/** Time in client ticks. Only angles and animation phases cross into the model pass. */
public final class ActionPose {
    public enum Action { IDLE, BOW, CROSSBOW, MAP, ROW, LADDER, SPRINT, SWIM, GLIDE, EAT, DRINK, SOUP, BRUSH, HORN }

    public Action action = Action.IDLE;
    public boolean left, twoHands;
    /** Only set on an isolated menu model, never on an extracted world state. */
    public boolean sample;
    public float phase, otherPhase, weight;
    private float lastTime = Float.NaN;

    /** Ease out before switching targets. Multiple render passes at the same time do not advance the pose. */
    public void update(Action target, float time, boolean left, boolean twoHands,
                       float phase, float otherPhase, boolean snap) {
        float dt = time - lastTime;
        lastTime = time;
        boolean change = target != action || this.left != left || this.twoHands != twoHands;
        if (snap || !(dt >= 0 && dt < 8)) {
            weight = 0;
            dt = snap ? 4 : 0;
        }
        if (change && weight > 0) {
            weight = Math.max(0, weight - dt / 3);
            if (weight > 0) return;
            dt = 0;
        }
        action = target;
        this.left = left;
        this.twoHands = twoHands;
        this.phase = phase;
        this.otherPhase = otherPhase;
        weight = target == Action.IDLE ? 0 : Math.min(1, weight + dt / 4);
    }

    public void copyFrom(ActionPose source) {
        action = source.action;
        left = source.left;
        twoHands = source.twoHands;
        phase = source.phase;
        otherPhase = source.otherPhase;
        weight = source.weight;
    }
}
