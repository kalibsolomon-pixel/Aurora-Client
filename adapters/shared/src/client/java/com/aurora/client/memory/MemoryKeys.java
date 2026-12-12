package com.aurora.client.memory;

/**
 * Speed and time-of-day keyframes in the viewer (ADR 0012), after Flashback's
 * speed and time keyframes: playback eases from one speed key to the next
 * (ramps into slow motion, timelapses) and the sky from one time key to the
 * next. Both apply while watching and in exports, which follow the same clock.
 */
public final class MemoryKeys {
    /** Keys this close together count as one, so adding one again replaces it. */
    private static final long SNAP_MS = 100;
    /** How near the playhead a key must be for Remove to take it. */
    private static final long REMOVE_WINDOW_MS = 1_000;

    private MemoryKeys() {}

    /** Each tick before playback advances: speed from its keys, the sky from its keys. */
    static void tick(MemoryViewer.Session s) {
        long position = s.playback.positionMs();
        if (s.edits.speedKeys.isEmpty()) {
            if (s.playback.keyed()) {
                s.playback.setKeyedSpeed(0);
                MemoryViewer.applyClock(s);
            }
        } else {
            float rate = s.playback.tickRate();
            boolean wasKeyed = s.playback.keyed();
            s.playback.setKeyedSpeed(MemoryKeyTrack.sample(s.edits.speedKeys, position));
            // Slow motion lowers the replay world's tick rate; tell it when that moves noticeably.
            if (!wasKeyed || Math.abs(s.playback.tickRate() - rate) > 0.05f) MemoryViewer.applyClock(s);
        }
        if (!s.edits.timeKeys.isEmpty()) {
            MemoryVisuals.showDayTime(s, MemoryKeyTrack.sampleDayTime(s.edits.timeKeys, position));
        }
    }

    // ---- Speed keys ----

    /** Keeps the speed chosen with Slower and Faster (↑/↓) at this moment. */
    public static void addSpeedKey() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        double speed = s.playback.steppedSpeed();
        MemoryKeyTrack.put(s.edits.speedKeys, new MemoryKeyTrack.Key(s.playback.positionMs(), speed), SNAP_MS);
        MemoryViewer.editsChanged(s, "Speed key: " + label(speed) + " at " + MemoryNotices.duration(s.positionFromStart()));
    }

    public static void removeSpeedKey() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        if (MemoryKeyTrack.removeNear(s.edits.speedKeys, s.playback.positionMs(), REMOVE_WINDOW_MS)) {
            MemoryViewer.editsChanged(s, "Speed key removed");
        } else {
            MemoryNotices.record("No speed key within a second of here");
        }
    }

    public static void clearSpeedKeys() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.edits.speedKeys.isEmpty()) return;
        s.edits.speedKeys.clear();
        MemoryViewer.editsChanged(s, "Speed keys cleared");
    }

    /** Moves speed key {@code index} to {@code recordedMs} and re-sorts. */
    static void moveSpeedKey(int index, long recordedMs) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        long clamped = Math.max(s.timeline.startMs(), Math.min(s.timeline.endMs(), recordedMs));
        if (MemoryKeyTrack.move(s.edits.speedKeys, index, clamped) >= 0) {
            MemoryViewer.editsChanged(s, "Speed key moved to " + MemoryTimelineView.formatPrecise(clamped - s.timeline.startMs()));
        }
    }

    /** Removes speed key {@code index}. */
    static void removeSpeedKeyAt(int index) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        if (MemoryKeyTrack.removeAt(s.edits.speedKeys, index)) {
            MemoryViewer.editsChanged(s, "Speed key removed");
        }
    }

    // ---- Time keys ----

    /** Keeps the time of day shown now (the Time override, or the recorded sky) at this moment. */
    public static void addTimeKey() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        long ticks = MemoryVisuals.shownDayTime(s);
        MemoryKeyTrack.put(s.edits.timeKeys, new MemoryKeyTrack.Key(s.playback.positionMs(), ticks), SNAP_MS);
        MemoryViewer.editsChanged(s, "Time key: " + MemoryVisuals.dayTimeLabel(ticks) + " at " + MemoryNotices.duration(s.positionFromStart()));
    }

    public static void removeTimeKey() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        if (MemoryKeyTrack.removeNear(s.edits.timeKeys, s.playback.positionMs(), REMOVE_WINDOW_MS)) {
            if (s.edits.timeKeys.isEmpty()) MemoryVisuals.apply(s);
            MemoryViewer.editsChanged(s, "Time key removed");
        } else {
            MemoryNotices.record("No time key within a second of here");
        }
    }

    public static void clearTimeKeys() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.edits.timeKeys.isEmpty()) return;
        s.edits.timeKeys.clear();
        MemoryVisuals.apply(s);
        MemoryViewer.editsChanged(s, "Time keys cleared");
    }

    /** Removes every speed and time key in one step, so one Undo puts them all back. */
    public static void clearKeys() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        if (s.edits.speedKeys.isEmpty() && s.edits.timeKeys.isEmpty()) {
            MemoryNotices.record("No speed or time keys to clear");
            return;
        }
        s.edits.speedKeys.clear();
        s.edits.timeKeys.clear();
        MemoryVisuals.apply(s);
        MemoryViewer.editsChanged(s, "Speed and time keys cleared");
    }

    /** Moves time key {@code index} to {@code recordedMs} and re-sorts. */
    static void moveTimeKey(int index, long recordedMs) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        long clamped = Math.max(s.timeline.startMs(), Math.min(s.timeline.endMs(), recordedMs));
        if (MemoryKeyTrack.move(s.edits.timeKeys, index, clamped) >= 0) {
            MemoryViewer.editsChanged(s, "Time key moved to " + MemoryTimelineView.formatPrecise(clamped - s.timeline.startMs()));
        }
    }

    /** Removes time key {@code index}. */
    static void removeTimeKeyAt(int index) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        if (MemoryKeyTrack.removeAt(s.edits.timeKeys, index)) {
            if (s.edits.timeKeys.isEmpty()) MemoryVisuals.apply(s);
            MemoryViewer.editsChanged(s, "Time key removed");
        }
    }

    static String speedLabel(double speed) {
        return label(speed);
    }

    private static String label(double speed) {
        return (speed == Math.rint(speed) ? String.valueOf((int) speed) : String.valueOf(speed)) + "×";
    }
}
