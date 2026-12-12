package com.aurora.client.memory;

/**
 * The viewer's clock (ADR 0012): paused or playing, with presets in {@link #SPEEDS} and exact hundredths.
 *
 * <p>The client never ticks faster than 20 times a second, so faster speeds
 * apply more recorded time per tick, and slower ones lower the replay
 * world's tick rate so entities move smoothly in slow motion.
 */
public final class MemoryPlayback {
    /** Up to 16× for timelapses. */
    public static final double[] SPEEDS = {0.25, 0.5, 1, 2, 4, 8, 16};
    private static final java.util.regex.Pattern MULTIPLIER = java.util.regex.Pattern.compile(
            "(?:[0-9]{1,2}(?:[.,][0-9]{1,2})?|[.,][0-9]{1,2})[xX×]?");
    private static final long TICK_MS = 50;

    private int percent = 100;
    private boolean paused;
    private long positionMs;
    /** Speed from the clip's speed keys, or 0 when it has none and the chosen step applies. */
    private double keyedSpeed;
    private String cachedLabel;
    private int lastLabelPercent;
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

    public double speed() { return keyedSpeed > 0 ? keyedSpeed : selectedSpeed(); }

    /** Playback and export share a multiplier. Keys temporarily override it. */
    public double selectedSpeed() { return percent / 100.0; }

    public void setPercent(int value) {
        if (value < 25 || value > 1600) throw new IllegalArgumentException("Speed outside 0.25× to 16×");
        percent = value;
    }

    /** A multiplier like .75, 1.25× or 1,5x, returned in hundredths without silent rounding. */
    public static int parsePercent(String draft) {
        if (draft == null) return -1;
        String text = draft.strip();
        if (!MULTIPLIER.matcher(text).matches()) return -1;
        if (!Character.isDigit(text.charAt(text.length() - 1))) text = text.substring(0, text.length() - 1);
        int value = (int) Math.round(Double.parseDouble(text.replace(',', '.')) * 100);
        return value < 25 || value > 1600 ? -1 : value;
    }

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
        for (double preset : SPEEDS) {
            if (preset > selectedSpeed()) {
                setPercent((int) (preset * 100));
                return true;
            }
        }
        return false;
    }

    public boolean slower() {
        for (int i = SPEEDS.length - 1; i >= 0; i--) {
            if (SPEEDS[i] < selectedSpeed()) {
                setPercent((int) (SPEEDS[i] * 100));
                return true;
            }
        }
        return false;
    }

    /** Advances one client tick and returns the new position. */
    public long tick() { return tick(Long.MAX_VALUE); }

    /** Stop at a range boundary before applying packets from a later scene. */
    public long tick(long limitMs) {
        if (!paused) {
            if (speed() >= 1) {
                carryMs += keyed() ? TICK_MS * speed() : TICK_MS * percent / 100.0;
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

    /** Match the precision of the editor, including between keys, without formatting each frame. */
    public String speedLabel() {
        int value = keyed() ? (int) Math.round(keyedSpeed * 100) : percent;
        if (lastLabelPercent != value || lastLabelKeyed != keyed()) {
            lastLabelPercent = value;
            lastLabelKeyed = keyed();
            if (keyed()) {
                int fraction = value % 100;
                cachedLabel = "Keyed " + value / 100 + "." + (fraction < 10 ? "0" : "") + fraction + "×";
            } else {
                cachedLabel = (value % 100 == 0 ? Integer.toString(value / 100) : Double.toString(selectedSpeed())) + "×";
            }
        }
        return cachedLabel;
    }
}
