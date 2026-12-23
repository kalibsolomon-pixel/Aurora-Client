package com.aurora.client.memory;

/**
 * Keyframes in the viewer (ADR 0012): what the timeline's rows can do with
 * them. Playback eases from one speed key to the next (ramps into slow motion,
 * timelapses), the sky from one time key to the next, and the lens and camera
 * shake follow theirs. All apply while watching and in exports, which follow
 * the same clock.
 */
public final class MemoryKeys {
    /** Keys this close together count as one, so adding one again replaces it. */
    private static final long SNAP_MS = 100;
    /** How near the playhead a key must be for Remove to take it. */
    private static final long REMOVE_WINDOW_MS = 1_000;

    private MemoryKeys() {}

    /** Sample speed before advancing. The sky is sampled after feeding packets at the new position. */
    static void tick(MemoryViewer.Session s) {
        if (s.playback.sampleSpeed(s.edits.active(MemoryTrack.SPEED))) MemoryViewer.applyClock(s);
    }

    // ---- Any row ----

    /** Keeps the row's value now at this moment, replacing a key already here. */
    static void add(net.minecraft.client.Minecraft mc, MemoryTrack track) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        switch (track) {
            case CAMERA -> MemoryCamera.addKeyframe(mc);
            case SPEED -> addSpeedKey();
            case TIME -> addTimeKey();
            case FOV -> put(s, track, Math.round(MemoryCamera.nextFov(mc, s)));
            case SHAKE -> put(s, track, shownShake(s));
        }
    }

    /** Camera shake at the playhead, in percent. */
    static long shownShake(MemoryViewer.Session s) {
        var keys = s.edits.active(MemoryTrack.SHAKE);
        return Math.round(keys.isEmpty() ? MemoryCameraPath.shakePercent(s.edits.cameraShake)
                : MemoryKeyTrack.sample(keys, s.playback.positionMs()));
    }

    static void put(MemoryViewer.Session s, MemoryTrack track, double value) {
        MemoryKeyTrack.put(s.edits.keys(track), new MemoryKeyTrack.Key(s.playback.positionMs(), value, s.interpolation), SNAP_MS);
        changed(s, track.label + " key: " + valueLabel(track, value) + " at " + MemoryTimelineView.formatPrecise(s.positionFromStart()));
    }

    /** Gives one key a new value and leaves its time and easing alone. */
    static void setValue(MemoryViewer.Session s, MemoryEdits.KeyRef ref, double value) {
        var keys = s.edits.keys(ref.track());
        if (ref.index() >= keys.size()) return;
        keys.get(ref.index()).value = value;
        changed(s, ref.track().label + " key: " + valueLabel(ref.track(), value));
        s.select(java.util.List.of(ref));
    }

    /** What a key holds, as the timeline and menus show it. */
    static String valueLabel(MemoryTrack track, double value) {
        return switch (track) {
            case SPEED -> label(value);
            case TIME -> MemoryVisuals.dayTimeLabel(Math.round(value));
            case FOV -> Long.toString(Math.round(value));
            case SHAKE -> Math.round(value) + "%";
            case CAMERA -> "";
        };
    }

    /** The key within reach of the playhead, or -1. */
    static int near(MemoryViewer.Session s, MemoryTrack track) {
        long at = s.playback.positionMs();
        return track == MemoryTrack.CAMERA ? MemoryEdits.nearest(s.edits.camera, at, REMOVE_WINDOW_MS, k -> k.timeMs)
                : MemoryEdits.nearest(s.edits.keys(track), at, REMOVE_WINDOW_MS, k -> k.timeMs);
    }

    static void removeNear(MemoryTrack track) {
        MemoryViewer.Session s = MemoryViewer.session();
        int index = s == null ? -1 : near(s, track);
        if (index >= 0) remove(s, java.util.List.of(new MemoryEdits.KeyRef(track, index)));
    }

    static void remove(MemoryViewer.Session s, java.util.Collection<MemoryEdits.KeyRef> keys) {
        int removed = s.edits.removeKeys(java.util.List.copyOf(keys));
        if (removed > 0) changed(s, removed == 1 ? "Key removed" : removed + " keys removed");
    }

    /** Switches a row off without losing its keys, or on again. */
    static void toggle(MemoryTrack track) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        s.edits.toggle(track);
        changed(s, track.label + (s.edits.enabled(track) ? " keys on" : " keys off"));
    }

    /** Moves keys together and keeps them picked. */
    static void shift(MemoryViewer.Session s, java.util.Collection<MemoryEdits.KeyRef> keys, long deltaMs) {
        var moved = s.edits.shiftKeys(java.util.List.copyOf(keys), deltaMs, s.timeline.startMs(), s.timeline.endMs());
        if (moved.isEmpty()) return;
        changed(s, moved.size() == 1 ? "Key moved to " + MemoryTimelineView.formatPrecise(
                s.edits.keyTime(moved.getFirst().track(), moved.getFirst().index()) - s.timeline.startMs())
                : moved.size() + " keys moved");
        s.select(moved);
    }

    static void ease(MemoryViewer.Session s, java.util.Collection<MemoryEdits.KeyRef> keys, MemoryCameraPath.Interpolation mode) {
        var picked = java.util.List.copyOf(keys);
        for (var key : picked) s.edits.setInterpolation(key.track(), key.index(), mode);
        changed(s, "Easing: " + mode.label);
        s.select(picked);
    }

    private static MemoryEdits.Copied copied;

    static boolean canPaste() { return copied != null && !copied.isEmpty(); }

    static void copy(MemoryViewer.Session s, java.util.Collection<MemoryEdits.KeyRef> keys) {
        if (keys.isEmpty()) return;
        copied = s.edits.copyKeys(keys);
        MemoryNotices.editorStatus(keys.size() == 1 ? "Key copied" : keys.size() + " keys copied");
    }

    /** Pastes with the first key at the playhead. Copies carry over to other clips. */
    static void paste(MemoryViewer.Session s) {
        if (!canPaste()) {
            MemoryNotices.editorStatus("Copy some keys first");
            return;
        }
        int pasted = s.edits.pasteKeys(copied, s.playback.positionMs(), s.timeline.endMs(), SNAP_MS);
        if (pasted > 0) changed(s, pasted == 1 ? "Key pasted" : pasted + " keys pasted");
    }

    /** Refreshes the sky, which only updates by itself while time keys drive it. */
    private static void changed(MemoryViewer.Session s, String notice) {
        MemoryVisuals.apply(s);
        MemoryViewer.editsChanged(s, notice);
    }

    // ---- Speed keys ----

    /** Keeps the speed chosen with Slower and Faster (↑/↓) at this moment. */
    public static void addSpeedKey() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        addSpeedKey(s, s.playback.selectedSpeed());
    }

    static void addSpeedKey(MemoryViewer.Session s, double speed) {
        MemoryKeyTrack.put(s.edits.speedKeys, new MemoryKeyTrack.Key(s.playback.positionMs(), speed, s.interpolation), SNAP_MS);
        MemoryViewer.editsChanged(s, "Speed key: " + label(speed) + " at " + MemoryNotices.duration(s.positionFromStart()));
    }

    public static void clearSpeedKeys() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.edits.speedKeys.isEmpty()) return;
        s.edits.speedKeys.clear();
        MemoryViewer.editsChanged(s, "Speed keys cleared");
    }

    // ---- Time keys ----

    /** Keeps the time of day shown now (the Time override, or the recorded sky) at this moment. */
    public static void addTimeKey() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        addTimeKey(s, MemoryVisuals.shownDayTime(s));
    }

    static void addTimeKey(MemoryViewer.Session s, long ticks) {
        MemoryKeyTrack.put(s.edits.timeKeys, new MemoryKeyTrack.Key(s.playback.positionMs(), ticks, s.interpolation), SNAP_MS);
        MemoryViewer.editsChanged(s, "Time key: " + MemoryVisuals.dayTimeLabel(ticks) + " at " + MemoryNotices.duration(s.positionFromStart()));
    }

    public static void clearTimeKeys() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.edits.timeKeys.isEmpty()) return;
        s.edits.timeKeys.clear();
        MemoryVisuals.apply(s);
        MemoryViewer.editsChanged(s, "Time keys cleared");
    }

    /** Sets a key on {@code track} at the playhead (the acceptance probe). */
    public static void put(String track, double value) {
        var s = MemoryViewer.session();
        if (s != null) put(s, MemoryTrack.valueOf(track.toUpperCase(java.util.Locale.ROOT)), value);
    }

    static String speedLabel(double speed) {
        return label(speed);
    }

    private static String label(double speed) {
        return (speed == Math.rint(speed) ? String.valueOf((int) speed) : String.valueOf(speed)) + "×";
    }
}
