package com.aurora.client.ui.util;

/**
 * Frame-rate-independent analytic damped harmonic oscillator.
 *
 * <p>Integrates {@code x'' + c·x' + k·(x - target) = 0} using the exact
 * closed-form solution over each clamped frame delta ({@code dt ≤ 50 ms}),
 * so 60, 120, 240 and 360 Hz refresh rates follow the identical curve with
 * zero integration drift. Idle springs short-circuit with zero math once
 * both position and velocity settle within the spec's epsilons.
 *
 * <p>Honours {@code reducedMotion}: when true, every {@link #update} snaps
 * immediately to the target with zero velocity.
 */
public final class DampedSpring {

    private static final double MAX_DT_SECONDS = 0.05;
    private static final double CRITICAL_EPS = 1e-4;

    private Motion.SpringSpec spec;
    private double value;
    private double target;
    private double velocity;
    private long lastNs;
    private boolean clockPrimed;
    private boolean settled = true;

    public DampedSpring(Motion.SpringSpec spec, float initial) {
        this.spec = spec;
        this.value = initial;
        this.target = initial;
        this.velocity = 0.0;
        this.lastNs = 0L;
        this.settled = true;
    }

    /** Immediately pins value and target to {@code v} with zero velocity. */
    public void snap(float v) {
        this.value = v;
        this.target = v;
        this.velocity = 0.0;
        this.settled = true;
    }

    /** Adds an instantaneous velocity kick (units/sec) and wakes the spring. */
    public void impulse(float deltaVelocity) {
        if (deltaVelocity == 0f) return;
        this.velocity += deltaVelocity;
        this.settled = false;
    }

    /** Offsets both current value and target together (e.g. scroll-frame rebase). */
    public void shift(float delta) {
        if (delta == 0f) return;
        this.value += delta;
        this.target += delta;
    }

    /** Offsets the current value without moving the target (e.g. rubber-band pull). */
    public void displace(float deltaValue, long nowNs) {
        if (deltaValue == 0f) return;
        this.value += deltaValue;
        this.settled = false;
        if (!this.clockPrimed) {
            this.lastNs = nowNs;
            this.clockPrimed = true;
        }
    }

    /** Resets the frame clock so the next update uses a fresh delta. */
    public void resetClock() {
        this.lastNs = 0L;
        this.clockPrimed = false;
    }

    /**
     * Advances toward {@code nextTarget} at monotonic timestamp {@code nowNs}.
     * When {@code reducedMotion} is true, snaps directly to {@code nextTarget}.
     */
    public float update(float nextTarget, long nowNs, boolean reducedMotion) {
        if (reducedMotion) {
            this.lastNs = nowNs;
            this.clockPrimed = true;
            snap(nextTarget);
            return nextTarget;
        }
        if (nextTarget != this.target) {
            this.target = nextTarget;
            this.settled = false;
        }
        if (this.settled) {
            this.lastNs = nowNs;
            this.clockPrimed = true;
            return (float) this.value;
        }
        if (!this.clockPrimed) {
            this.lastNs = nowNs;
            this.clockPrimed = true;
            return (float) this.value;
        }
        long deltaNs = nowNs - this.lastNs;
        this.lastNs = nowNs;
        if (deltaNs <= 0L) {
            return (float) this.value;
        }
        double dt = Math.min(MAX_DT_SECONDS, deltaNs / 1_000_000_000.0);
        step(dt);
        return (float) this.value;
    }

    /** Advances by an explicit duration in seconds (for deterministic unit tests). */
    void step(double dt) {
        if (dt <= 0.0 || settled) return;
        double x0 = this.value - this.target;
        double v0 = this.velocity;
        double omega = Math.sqrt(spec.stiffness());
        double zeta = spec.damping() / (2.0 * omega);

        double x;
        double v;
        if (Math.abs(zeta - 1.0) < CRITICAL_EPS) {
            // Critically damped: x(t) = e^(-ωt) * (A + B*t)
            double decay = Math.exp(-omega * dt);
            double a = x0;
            double b = v0 + omega * x0;
            x = decay * (a + b * dt);
            v = decay * (b - omega * (a + b * dt));
        } else if (zeta < 1.0) {
            // Underdamped: x(t) = e^(-ζωt) * (A*cos(ωd*t) + B*sin(ωd*t))
            double omegaD = omega * Math.sqrt(1.0 - zeta * zeta);
            double decay = Math.exp(-zeta * omega * dt);
            double cos = Math.cos(omegaD * dt);
            double sin = Math.sin(omegaD * dt);
            double a = x0;
            double b = (v0 + zeta * omega * x0) / omegaD;
            x = decay * (a * cos + b * sin);
            v = decay * ((b * omegaD - a * zeta * omega) * cos - (a * omegaD + b * zeta * omega) * sin);
        } else {
            // Overdamped: x(t) = c1*e^(r1*t) + c2*e^(r2*t)
            double root = omega * Math.sqrt(zeta * zeta - 1.0);
            double r1 = -zeta * omega + root;
            double r2 = -zeta * omega - root;
            double c2 = (r1 * x0 - v0) / (r1 - r2);
            double c1 = x0 - c2;
            double e1 = Math.exp(r1 * dt);
            double e2 = Math.exp(r2 * dt);
            x = c1 * e1 + c2 * e2;
            v = c1 * r1 * e1 + c2 * r2 * e2;
        }

        if (Math.abs(x) <= spec.positionEpsilon() && Math.abs(v) <= spec.velocityEpsilon()) {
            this.value = this.target;
            this.velocity = 0.0;
            this.settled = true;
        } else {
            this.value = this.target + x;
            this.velocity = v;
        }
    }

    public float value() { return (float) value; }

    /** Changes the spring's feel; position and velocity carry over, so motion stays continuous. */
    public void spec(Motion.SpringSpec next) { this.spec = next; }
    public float velocity() { return (float) velocity; }
    public float target() { return (float) target; }
    public boolean isSettled() { return settled; }
}
