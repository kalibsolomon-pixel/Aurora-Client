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

    /** Recorded time playback has reached. */
    public long positionMs() { return positionMs; }

    public void setPositionMs(long ms) { positionMs = ms; }

    public boolean paused() { return paused; }

    public void setPaused(boolean paused) { this.paused = paused; }

    public double speed() { return SPEEDS[speed]; }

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
    public long tick() {
        if (!paused) positionMs += speed() >= 1 ? Math.round(TICK_MS * speed()) : TICK_MS;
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

    /** {@code "1×"}, {@code "0.25×"}. */
    public String speedLabel() {
        double s = speed();
        return (s == Math.rint(s) ? String.valueOf((int) s) : String.valueOf(s)) + "×";
    }
}
