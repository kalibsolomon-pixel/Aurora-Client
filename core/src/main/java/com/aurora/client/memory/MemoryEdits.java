package com.aurora.client.memory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What a player changed about a clip in the viewer (ADR 0012): markers they
 * added, the in and out points for trimming, camera keyframes, and visual
 * overrides (time of day, weather, what is hidden). Kept beside the clip as
 * {@code <clip>.edits.json}, so the clip itself is never rewritten. Times
 * are recorded times in ms. Later editor features add their fields here.
 */
public final class MemoryEdits {
    public static final String SUFFIX = ".edits.json";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** A marker added in the viewer. */
    public static final class Marker {
        public long timeMs;
        public String label;

        public Marker() {}

        public Marker(long timeMs, String label) {
            this.timeMs = timeMs;
            this.label = label;
        }
    }

    /** A camera keyframe (see {@link MemoryCameraPath}); {@code interpolation} names how it moves on to the next. */
    public static final class CameraKeyframe {
        public long timeMs;
        public double x, y, z;
        public float yaw, pitch, fov = 70, roll;
        public String interpolation = MemoryCameraPath.Interpolation.SMOOTH.name();

        public CameraKeyframe() {}

        public CameraKeyframe(long timeMs, double x, double y, double z, float yaw, float pitch, float fov, float roll,
                              MemoryCameraPath.Interpolation interpolation) {
            this.timeMs = timeMs;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
            this.fov = fov;
            this.roll = roll;
            this.interpolation = interpolation.name();
        }
    }

    public List<Marker> markers = new ArrayList<>();
    /** Trim range; -1 when unset. */
    public long inMs = -1;
    public long outMs = -1;
    /** Camera keyframes in time order. */
    public List<CameraKeyframe> camera = new ArrayList<>();
    /** Time of day shown, in ticks (0 = sunrise), or -1 for the recorded time. */
    public long timeOfDay = -1;
    /** {@code RECORDED}, {@code CLEAR}, {@code RAIN} or {@code THUNDER}. */
    public String weather = "RECORDED";
    public boolean hideNametags;
    /** Hide every player but the one who recorded. */
    public boolean hideOtherPlayers;
    /** Entity ids hidden one by one (ids come from the recording, so they last across seeks). */
    public List<Integer> hiddenEntities = new ArrayList<>();
    /** Night vision on the camera, so dark clips read clearly. */
    public boolean nightVision;
    /** Handheld shake on Follow, Orbit and Camera Path: 0 off, 1 subtle, 2 strong. */
    public int cameraShake;
    /** Aurora's world overlays (hitboxes, waypoints) drawn in the clip; off keeps them out of exports. */
    public boolean showOverlays;
    /** Playback speed keys (speed ramps, timelapses), as multiples of real time, in time order. */
    public List<MemoryKeyTrack.Key> speedKeys = new ArrayList<>();
    /** Time-of-day keys, in ticks within a day (0 = sunrise), in time order. */
    public List<MemoryKeyTrack.Key> timeKeys = new ArrayList<>();

    public static Path pathFor(Path clip) {
        return clip.resolveSibling(clip.getFileName() + SUFFIX);
    }

    /** The clip's edits, or empty ones when it has none or they cannot be read. */
    public static MemoryEdits load(Path clip) {
        Path file = pathFor(clip);
        if (!Files.isRegularFile(file)) return new MemoryEdits();
        try {
            return fromJson(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new MemoryEdits();
        }
    }

    /** These edits as JSON: what the file holds, and the viewer's undo history keeps. */
    public String toJson() {
        return GSON.toJson(this);
    }

    /** Edits read back from {@link #toJson}; missing or unreadable parts fall back to their defaults. */
    public static MemoryEdits fromJson(String json) {
        try {
            MemoryEdits edits = GSON.fromJson(json, MemoryEdits.class);
            if (edits == null) return new MemoryEdits();
            if (edits.markers == null) edits.markers = new ArrayList<>();
            if (edits.camera == null) edits.camera = new ArrayList<>();
            if (edits.hiddenEntities == null) edits.hiddenEntities = new ArrayList<>();
            if (edits.speedKeys == null) edits.speedKeys = new ArrayList<>();
            if (edits.timeKeys == null) edits.timeKeys = new ArrayList<>();
            if (edits.weather == null) edits.weather = "RECORDED";
            return edits;
        } catch (JsonParseException e) {
            return new MemoryEdits();
        }
    }

    /** Writes beside the clip, whole or not at all; with nothing to keep, removes the file. */
    public void save(Path clip) throws IOException {
        saveSnapshot(clip, isEmpty() ? null : toJson());
    }

    /** The same immutable snapshot as undo. A null snapshot clears the sidecar. */
    public static void saveSnapshot(Path clip, String json) throws IOException {
        Path file = pathFor(clip);
        if (json == null) {
            Files.deleteIfExists(file);
            return;
        }
        Path temp = Files.createTempFile(file.getParent(), "edits", ".tmp");
        try {
            Files.writeString(temp, json, StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public boolean isEmpty() {
        return markers.isEmpty() && inMs < 0 && outMs < 0 && camera.isEmpty() && timeOfDay < 0
                && "RECORDED".equals(weather) && !hideNametags && !hideOtherPlayers && hiddenEntities.isEmpty()
                && !nightVision && cameraShake == 0 && !showOverlays && speedKeys.isEmpty() && timeKeys.isEmpty();
    }

    /** Adds a camera keyframe, replacing one within {@code snapMs} of the same time. */
    public void putKeyframe(CameraKeyframe key, long snapMs) {
        camera.removeIf(k -> Math.abs(k.timeMs - key.timeMs) <= snapMs);
        camera.add(key);
        camera.sort(Comparator.comparingLong(k -> k.timeMs));
    }

    /** Removes the camera keyframe nearest {@code timeMs} within {@code withinMs}; false when there is none. */
    public boolean removeKeyframeNear(long timeMs, long withinMs) {
        CameraKeyframe nearest = null;
        for (CameraKeyframe k : camera) {
            if (Math.abs(k.timeMs - timeMs) <= withinMs && (nearest == null || Math.abs(k.timeMs - timeMs) < Math.abs(nearest.timeMs - timeMs))) {
                nearest = k;
            }
        }
        return nearest != null && camera.remove(nearest);
    }

    /**
     * Moves the camera keyframe at {@code index} to {@code newTimeMs} and
     * re-sorts in time order. Returns the keyframe's new index, or -1 if out of range.
     */
    public int moveKeyframe(int index, long newTimeMs) {
        if (index < 0 || index >= camera.size()) return -1;
        CameraKeyframe moved = camera.get(index);
        moved.timeMs = newTimeMs;
        camera.sort(Comparator.comparingLong(k -> k.timeMs));
        for (int i = 0; i < camera.size(); i++) if (camera.get(i) == moved) return i;
        return -1;
    }

    /** Removes the camera keyframe at {@code index}; false when out of range. */
    public boolean removeKeyframe(int index) {
        if (index < 0 || index >= camera.size()) return false;
        camera.remove(index);
        return true;
    }

    public void addMarker(long timeMs, String label) {
        markers.add(new Marker(timeMs, label));
        markers.sort(Comparator.comparingLong(m -> m.timeMs));
    }

    /**
     * Moves the viewer-added marker at {@code index} to {@code newTimeMs} and
     * re-sorts in time order. Returns the marker's new index, or -1 if out of range.
     */
    public int moveMarker(int index, long newTimeMs) {
        if (index < 0 || index >= markers.size()) return -1;
        Marker moved = markers.get(index);
        moved.timeMs = newTimeMs;
        markers.sort(Comparator.comparingLong(m -> m.timeMs));
        for (int i = 0; i < markers.size(); i++) if (markers.get(i) == moved) return i;
        return -1;
    }

    /** Removes the viewer-added marker at {@code index}; false when out of range. */
    public boolean removeMarker(int index) {
        if (index < 0 || index >= markers.size()) return false;
        markers.remove(index);
        return true;
    }

    /** Sets the in point; an out point before it is cleared. */
    public void setIn(long timeMs) {
        inMs = timeMs;
        if (outMs >= 0 && outMs <= inMs) outMs = -1;
    }

    /** Sets the out point; an in point after it is cleared. */
    public void setOut(long timeMs) {
        outMs = timeMs;
        if (inMs >= 0 && inMs >= outMs) inMs = -1;
    }

    /** Moves the in handle while keeping at least {@code minGapMs} before an existing out point. */
    public void moveIn(long timeMs, long minGapMs) {
        long gap = Math.max(1, minGapMs);
        inMs = outMs >= 0 ? Math.min(timeMs, outMs - gap) : timeMs;
    }

    /** Moves the out handle while keeping at least {@code minGapMs} after an existing in point. */
    public void moveOut(long timeMs, long minGapMs) {
        long gap = Math.max(1, minGapMs);
        outMs = inMs >= 0 ? Math.max(timeMs, inMs + gap) : timeMs;
    }

    public void clearRange() {
        inMs = -1;
        outMs = -1;
    }

    /**
     * Every marker time, the recorded ones and these, in order, for the
     * timeline and for jumping between them.
     */
    public List<Long> allMarkerTimes(List<MemoryTimeline.Marker> recorded) {
        List<Long> times = new ArrayList<>();
        for (MemoryTimeline.Marker m : recorded) times.add(m.timeMs());
        for (Marker m : markers) times.add(m.timeMs);
        times.sort(Long::compare);
        return times;
    }

    /** The first marker after {@code timeMs} (by more than {@code slackMs}), or -1. */
    public static long next(List<Long> markers, long timeMs, long slackMs) {
        for (long t : markers) if (t > timeMs + slackMs) return t;
        return -1;
    }

    /** The last marker before {@code timeMs} (by more than {@code slackMs}), or -1. */
    public static long previous(List<Long> markers, long timeMs, long slackMs) {
        long found = -1;
        for (long t : markers) {
            if (t < timeMs - slackMs) found = t;
            else break;
        }
        return found;
    }
}
