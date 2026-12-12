package com.aurora.client.memory;

/**
 * The viewer's clock (ADR 0012): paused or playing, at one of {@link #SPEEDS}.
 *
 * <p>The client never ticks faster than 20 times a second, so faster speeds
 * apply more recorded time per tick, and slower ones lower the replay
 * world's tick rate so entities move smoothly in slow motion.
 */
public final class MemoryPlayback {
    /** Up to 16× for timelapses. */
    public static final double[] SPEEDS = {0.25, 0.5, 1, 2, 4, 8, 16};
    private static final int NORMAL = 2;
    private static final long TICK_MS = 50;

    private int speed = NORMAL;
    private boolean paused;
    private long positionMs;
    /** Speed from the clip's speed keys, or 0 when it has none and the chosen step applies. */
    private double keyedSpeed;
    private String cachedLabel;
    private double lastLabelSpeed;
    private boolean lastLabelKeyed;
    /** Fractions of a millisecond not yet played, so keyed speeds like 2.37× keep exact time. */
    private double carryMs;

    /** Recorded time playback has reached. */
    public long positionMs() { return positionMs; }

    public void setPositionMs(long ms) {
        positionMs = ms;
        carryMs = 0;
    }

    public boolean paused() { return paused; }

    public void setPaused(boolean paused) { this.paused = paused; }

    public double speed() { return keyedSpeed > 0 ? keyedSpeed : SPEEDS[speed]; }

    /** Speed keys drive the speed now; 0 hands it back to the chosen step. Kept within the stepped range. */
    public void setKeyedSpeed(double speed) {
        keyedSpeed = speed > 0 ? Math.max(SPEEDS[0], Math.min(SPEEDS[SPEEDS.length - 1], speed)) : 0;
    }

    public boolean keyed() { return keyedSpeed > 0; }

    /** Even a tiny per-tick speed change matters across a long slow-motion ramp. */
    public boolean sampleSpeed(java.util.List<MemoryKeyTrack.Key> keys) {
        float previousRate = tickRate();
        setKeyedSpeed(keys.isEmpty() ? 0 : MemoryKeyTrack.sample(keys, positionMs));
        return tickRate() != previousRate;
    }

    /** One step faster; while speed keys play, this sets the speed the next key will keep. */
    public boolean faster() {
        if (speed == SPEEDS.length - 1) return false;
        speed++;
        return true;
    }

    public boolean slower() {
        if (speed == 0) return false;
        speed--;
        return true;
    }

    /** Advances one client tick and returns the new position. */
    public long tick() { return tick(Long.MAX_VALUE); }

    /** Stop at a range boundary before applying packets from a later scene. */
    public long tick(long limitMs) {
        if (!paused) {
            if (speed() >= 1) {
                carryMs += TICK_MS * speed();
                long whole = (long) carryMs;
                carryMs -= whole;
                positionMs += whole;
            } else {
                positionMs += TICK_MS;
            }
        }
        positionMs = Math.min(positionMs, limitMs);
        return positionMs;
    }

    /** The replay world's tick rate: 20 at normal speed and above, lower in slow motion. */
    public float tickRate() {
        return (float) (20 * Math.min(1, speed()));
    }

    /** How much the free camera's flying speed is raised so it moves at its usual pace in slow motion. */
    public float flySpeedScale() {
        return (float) (1 / Math.min(1, speed()));
    }

    /** {@code "1×"}, {@code "0.25×"}; keyed speeds to one decimal, as {@code "Keyed 2.4×"}. */
    public String speedLabel() {
        double s = speed();
        if (lastLabelSpeed != s || lastLabelKeyed != keyed()) {
            lastLabelSpeed = s;
            lastLabelKeyed = keyed();
            cachedLabel = keyed() ? String.format(java.util.Locale.ROOT, s >= 1 ? "Keyed %.1f×" : "Keyed %.2f×", s)
                    : (s == Math.rint(s) ? String.valueOf((int) s) : String.valueOf(s)) + "×";
        }
        return cachedLabel;
    }

    /** The speed step chosen with Slower and Faster, whatever the keys say. */
    public double steppedSpeed() { return SPEEDS[speed]; }
}
