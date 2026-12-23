package com.aurora.client.memory;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * What a player changed about a clip in the viewer (ADR 0012): markers they
 * added, the in and out points for trimming, camera keyframes, and visual
 * overrides (time of day, weather, what is hidden). Kept beside the clip as
 * {@code <clip>.edits.json}, so the clip itself is never rewritten. Times
 * are recorded times in ms. Later editor features add their fields here.
 */
public final class MemoryEdits {
    public static final String SUFFIX = ".edits.json";
    private static final Gson GSON = new Gson();

    public static final int MAX_MARKER_NAME = 64;

    /** A marker added in the viewer. */
    public static final class Marker {
        public long timeMs;
        public String label;

        public Marker() {}

        public String displayName() {
            return label == null || label.isBlank() || "Marker".equals(label) ? "" : label;
        }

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
    /** Names for fixed recording flags, keyed by stream time. Never add an extra marker or edit a packet. */
    private Map<Long, String> recordedNames = new HashMap<>();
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
    /** Field-of-view keys in degrees, over any camera but Their View, in time order. */
    public List<MemoryKeyTrack.Key> fovKeys = new ArrayList<>();
    /** Handheld shake keys, as a percentage of Strong, in time order. */
    public List<MemoryKeyTrack.Key> shakeKeys = new ArrayList<>();
    /** Timeline rows switched off: their keys stay but no longer drive the clip. */
    public List<MemoryTrack> mutedTracks = new ArrayList<>();
    /** Parts of the picture left out. Names a newer version wrote read as null and are dropped. */
    public List<MemoryLayer> hiddenLayers = new ArrayList<>();
    /** How the recorded microphone and voice chat play, in percent. */
    public int microphoneVolume = 100;
    public int voiceVolume = 100;

    public static final int MAX_VOLUME = 200;

    public boolean enabled(MemoryTrack track) { return !mutedTracks.contains(track); }

    /** The camera keys that fly the path now: none while the row is off. */
    public List<CameraKeyframe> activeCamera() { return enabled(MemoryTrack.CAMERA) ? camera : List.of(); }

    /** The keys of a value row, on or off. */
    public List<MemoryKeyTrack.Key> keys(MemoryTrack track) {
        return switch (track) {
            case FOV -> fovKeys;
            case SPEED -> speedKeys;
            case TIME -> timeKeys;
            case SHAKE -> shakeKeys;
            case CAMERA -> throw new IllegalArgumentException("Camera keys are poses");
        };
    }

    /** The keys driving a value now: none while the row is off. */
    public List<MemoryKeyTrack.Key> active(MemoryTrack track) { return enabled(track) ? keys(track) : List.of(); }

    public int keyCount(MemoryTrack track) { return track == MemoryTrack.CAMERA ? camera.size() : keys(track).size(); }

    public long keyTime(MemoryTrack track, int index) {
        return track == MemoryTrack.CAMERA ? camera.get(index).timeMs : keys(track).get(index).timeMs;
    }

    public MemoryCameraPath.Interpolation interpolation(MemoryTrack track, int index) {
        return track == MemoryTrack.CAMERA ? MemoryCameraPath.Interpolation.parse(camera.get(index).interpolation)
                : keys(track).get(index).interpolation();
    }

    public void setInterpolation(MemoryTrack track, int index, MemoryCameraPath.Interpolation mode) {
        if (track == MemoryTrack.CAMERA) camera.get(index).interpolation = mode.name();
        else keys(track).get(index).interpolation = mode.name();
    }

    public void toggle(MemoryTrack track) {
        if (!mutedTracks.remove(track)) mutedTracks.add(track);
    }

    public boolean hides(MemoryLayer layer) { return hiddenLayers.contains(layer); }

    public void toggle(MemoryLayer layer) {
        if (!hiddenLayers.remove(layer)) hiddenLayers.add(layer);
    }

    /** One key on one row, for selections that span rows. */
    public record KeyRef(MemoryTrack track, int index) {}

    /** Removes the keys together, whatever order they were picked in. */
    public int removeKeys(java.util.Collection<KeyRef> refs) {
        int removed = 0;
        for (MemoryTrack track : MemoryTrack.values()) {
            List<?> keys = track == MemoryTrack.CAMERA ? camera : keys(track);
            int[] indices = refs.stream().filter(r -> r.track() == track).mapToInt(KeyRef::index).distinct().sorted().toArray();
            for (int i = indices.length - 1; i >= 0; i--) {
                if (indices[i] < 0 || indices[i] >= keys.size()) continue;
                keys.remove(indices[i]);
                removed++;
            }
        }
        return removed;
    }

    /**
     * Moves the keys together by {@code deltaMs}, less where the first or last
     * would leave the clip, and returns where they ended up. Keys that were not
     * picked stay, even at the same time.
     */
    public List<KeyRef> shiftKeys(java.util.Collection<KeyRef> refs, long deltaMs, long minMs, long maxMs) {
        long first = Long.MAX_VALUE, last = Long.MIN_VALUE;
        for (KeyRef ref : refs) {
            long at = keyTime(ref.track(), ref.index());
            first = Math.min(first, at);
            last = Math.max(last, at);
        }
        if (first > last) return List.of();
        long low = Math.min(0, minMs - first), high = Math.max(0, maxMs - last);
        long delta = Math.clamp(deltaMs, low, high);
        List<KeyRef> moved = new ArrayList<>();
        for (MemoryTrack track : MemoryTrack.values()) {
            var picked = new java.util.TreeSet<Integer>();
            for (KeyRef ref : refs) if (ref.track() == track) picked.add(ref.index());
            if (picked.isEmpty()) continue;
            if (track == MemoryTrack.CAMERA) shift(track, camera, picked, k -> k.timeMs, k -> k.timeMs += delta, moved);
            else shift(track, keys(track), picked, k -> k.timeMs, k -> k.timeMs += delta, moved);
        }
        return moved;
    }

    private static <T> void shift(MemoryTrack track, List<T> keys, java.util.TreeSet<Integer> picked, ToLongFunction<T> time,
                                  java.util.function.Consumer<T> move, List<KeyRef> out) {
        List<T> chosen = new ArrayList<>();
        for (int index : picked) chosen.add(keys.get(index));
        chosen.forEach(move);
        keys.sort(Comparator.comparingLong(time));
        var identity = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<T, Boolean>());
        identity.addAll(chosen);
        for (int i = 0; i < keys.size(); i++) if (identity.contains(keys.get(i))) out.add(new KeyRef(track, i));
    }

    /** Copied keys, with times relative to the first one. */
    public record Copied(List<CameraKeyframe> camera, java.util.Map<MemoryTrack, List<MemoryKeyTrack.Key>> values) {
        public boolean isEmpty() { return camera.isEmpty() && values.isEmpty(); }
    }

    public Copied copyKeys(java.util.Collection<KeyRef> refs) {
        long first = Long.MAX_VALUE;
        for (KeyRef ref : refs) first = Math.min(first, keyTime(ref.track(), ref.index()));
        List<CameraKeyframe> poses = new ArrayList<>();
        var values = new java.util.EnumMap<MemoryTrack, List<MemoryKeyTrack.Key>>(MemoryTrack.class);
        for (KeyRef ref : refs) {
            if (ref.track() == MemoryTrack.CAMERA) poses.add(at(camera.get(ref.index()), camera.get(ref.index()).timeMs - first));
            else {
                var key = keys(ref.track()).get(ref.index());
                values.computeIfAbsent(ref.track(), t -> new ArrayList<>())
                        .add(new MemoryKeyTrack.Key(key.timeMs - first, key.value, key.interpolation()));
            }
        }
        return new Copied(poses, values);
    }

    /** Pastes with the first key at {@code atMs}; keys past {@code maxMs} are left out. Returns how many were pasted. */
    public int pasteKeys(Copied copied, long atMs, long maxMs, long snapMs) {
        int pasted = 0;
        for (var key : copied.camera()) {
            if (atMs + key.timeMs > maxMs) continue;
            putKeyframe(at(key, atMs + key.timeMs), snapMs);
            pasted++;
        }
        for (var row : copied.values().entrySet()) {
            for (var key : row.getValue()) {
                if (atMs + key.timeMs > maxMs) continue;
                MemoryKeyTrack.put(keys(row.getKey()), new MemoryKeyTrack.Key(atMs + key.timeMs, key.value, key.interpolation()), snapMs);
                pasted++;
            }
        }
        return pasted;
    }

    private static CameraKeyframe at(CameraKeyframe k, long timeMs) {
        return new CameraKeyframe(timeMs, k.x, k.y, k.z, k.yaw, k.pitch, k.fov, k.roll,
                MemoryCameraPath.Interpolation.parse(k.interpolation));
    }

    public static Path pathFor(Path clip) {
        return clip.resolveSibling(clip.getFileName() + SUFFIX);
    }

    /** The clip's edits, or empty ones when it has none or they cannot be read. */
    public static MemoryEdits load(Path clip) {
        return MemoryEditStore.open(clip).edits();
    }

    /** These edits as JSON: what the file holds, and the viewer's undo history keeps. */
    public String toJson() {
        return GSON.toJson(this);
    }

    /** Edits read back from {@link #toJson}; missing or unreadable parts fall back to their defaults. */
    public static MemoryEdits fromJson(String json) {
        try {
            return parse(json);
        } catch (JsonParseException | IllegalArgumentException e) {
            return new MemoryEdits();
        }
    }

    static MemoryEdits parse(String json) {
        MemoryEdits edits = GSON.fromJson(json, MemoryEdits.class);
        if (edits == null) throw new JsonParseException("Empty edits");
        if (edits.markers == null) edits.markers = new ArrayList<>();
        if (edits.recordedNames == null) edits.recordedNames = new HashMap<>();
        edits.recordedNames.entrySet().removeIf(e -> e.getKey() == null || !validName(e.getValue())
                || e.getValue().isBlank());
        if (edits.camera == null) edits.camera = new ArrayList<>();
        if (edits.hiddenEntities == null) edits.hiddenEntities = new ArrayList<>();
        if (edits.speedKeys == null) edits.speedKeys = new ArrayList<>();
        if (edits.timeKeys == null) edits.timeKeys = new ArrayList<>();
        if (edits.fovKeys == null) edits.fovKeys = new ArrayList<>();
        if (edits.shakeKeys == null) edits.shakeKeys = new ArrayList<>();
        edits.mutedTracks = known(edits.mutedTracks);
        edits.hiddenLayers = known(edits.hiddenLayers);
        edits.microphoneVolume = Math.clamp(edits.microphoneVolume, 0, MAX_VOLUME);
        edits.voiceVolume = Math.clamp(edits.voiceVolume, 0, MAX_VOLUME);
        if (edits.weather == null) edits.weather = "RECORDED";
        order(edits.fovKeys, k -> k.timeMs);
        order(edits.shakeKeys, k -> k.timeMs);
        order(edits.markers, m -> m.timeMs);
        order(edits.camera, k -> k.timeMs);
        order(edits.speedKeys, k -> k.timeMs);
        order(edits.timeKeys, k -> k.timeMs);
        edits.hiddenEntities.removeIf(java.util.Objects::isNull);
        for (var key : edits.camera) {
            if (!Double.isFinite(key.x) || !Double.isFinite(key.y) || !Double.isFinite(key.z)
                    || !Float.isFinite(key.yaw) || !Float.isFinite(key.pitch)
                    || !Float.isFinite(key.fov) || !Float.isFinite(key.roll))
                throw new JsonParseException("Invalid camera key");
        }
        for (var key : edits.speedKeys) if (!Double.isFinite(key.value)) throw new JsonParseException("Invalid speed");
        for (var key : edits.timeKeys) if (!Double.isFinite(key.value)) throw new JsonParseException("Invalid time");
        for (var key : edits.fovKeys) if (!Double.isFinite(key.value)) throw new JsonParseException("Invalid field of view");
        for (var key : edits.shakeKeys) if (!Double.isFinite(key.value)) throw new JsonParseException("Invalid shake");
        return edits;
    }

    private static <T> List<T> known(List<T> values) {
        List<T> kept = new ArrayList<>();
        if (values != null) for (T value : values) if (value != null && !kept.contains(value)) kept.add(value);
        return kept;
    }

    private static <T> void order(List<T> track, ToLongFunction<T> time) {
        track.removeIf(java.util.Objects::isNull);
        track.sort(Comparator.comparingLong(time));
    }

    /** Writes beside the clip, whole or not at all; with nothing to keep, removes the file. */
    public void save(Path clip) throws IOException {
        saveSnapshot(clip, isEmpty() ? null : toJson());
    }

    /** The same immutable snapshot as undo. A null snapshot clears the sidecar. */
    public static void saveSnapshot(Path clip, String json) throws IOException {
        write(pathFor(clip), MemoryEditStore.encode(json));
    }

    static void write(Path file, byte[] bytes) throws IOException {
        if (bytes == null) {
            Files.deleteIfExists(file);
            return;
        }
        Path temp = Files.createTempFile(file.getParent(), "edits", ".tmp");
        try {
            Files.write(temp, bytes);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public boolean isEmpty() {
        return markers.isEmpty() && recordedNames.isEmpty() && inMs < 0 && outMs < 0 && camera.isEmpty() && timeOfDay < 0
                && "RECORDED".equals(weather) && !hideNametags && !hideOtherPlayers && hiddenEntities.isEmpty()
                && !nightVision && cameraShake == 0 && !showOverlays && speedKeys.isEmpty() && timeKeys.isEmpty()
                && fovKeys.isEmpty() && shakeKeys.isEmpty() && mutedTracks.isEmpty() && hiddenLayers.isEmpty()
                && microphoneVolume == 100 && voiceVolume == 100;
    }

    /** Adds a camera keyframe, replacing one within {@code snapMs} of the same time. */
    public void putKeyframe(CameraKeyframe key, long snapMs) {
        putKey(camera, key, snapMs, k -> k.timeMs);
    }

    /** Removes the camera keyframe nearest {@code timeMs} within {@code withinMs}; false when there is none. */
    public boolean removeKeyframeNear(long timeMs, long withinMs) {
        return removeKeyframe(nearest(camera, timeMs, withinMs, k -> k.timeMs));
    }

    /** Moves the camera keyframe and returns its new index, or -1 if out of range. */
    public int moveKeyframe(int index, long newTimeMs) {
        int to = relocate(camera, index, newTimeMs, k -> k.timeMs);
        if (to >= 0) camera.get(to).timeMs = newTimeMs;
        return to;
    }

    /** Removes the camera keyframe at {@code index}; false when out of range. */
    public boolean removeKeyframe(int index) {
        if (index < 0 || index >= camera.size()) return false;
        camera.remove(index);
        return true;
    }

    public void addMarker(long timeMs, String label) {
        markers.add(bound(markers, timeMs, true, m -> m.timeMs), new Marker(timeMs, label));
    }

    /**
     * Moves the viewer-added marker at {@code index} to {@code newTimeMs} and
     * re-sorts in time order. Returns the marker's new index, or -1 if out of range.
     */
    public int moveMarker(int index, long newTimeMs) {
        if (index < 0 || index >= markers.size()) return -1;
        if (markers.get(index).timeMs == newTimeMs) return index;
        Marker moved = markers.remove(index);
        moved.timeMs = newTimeMs;
        int to = bound(markers, newTimeMs, true, m -> m.timeMs);
        markers.add(to, moved);
        return to;
    }

    /** An editor opened before undo or removal must not overwrite a different flag at the same index. */
    public boolean renameMarker(Marker marker, String name) {
        if (marker == null || !markers.contains(marker)) return false;
        String value = name == null ? "" : name.strip();
        if (!validName(value)) return false;
        if (value.isEmpty()) value = "Marker";
        if (value.equals(marker.label)) return false;
        marker.label = value;
        return true;
    }

    private static boolean validName(String value) {
        return value != null && value.length() <= MAX_MARKER_NAME && value.codePoints().noneMatch(Character::isISOControl);
    }

    public String recordedName(MemoryTimeline.Marker flag) {
        return flag.cue() == MemoryTimeline.Cue.RECORDED ? recordedNames.getOrDefault(flag.timeMs(), "") : "";
    }

    public boolean renameRecorded(MemoryTimeline.Marker flag, String name) {
        if (flag == null || flag.cue() != MemoryTimeline.Cue.RECORDED) return false;
        String value = name == null ? "" : name.strip();
        if (!validName(value) || value.equals(recordedName(flag))) return false;
        if (value.isEmpty()) recordedNames.remove(flag.timeMs());
        else recordedNames.put(flag.timeMs(), value);
        return true;
    }

    /** Copy only named flags and added markers in the selected footage, including both endpoints. */
    MemoryEdits markersIn(MemoryTimeline timeline, long start, long end) {
        var copy = new MemoryEdits();
        int first = bound(markers, start, false, m -> m.timeMs);
        for (int i = first; i < markers.size(); i++) {
            var marker = markers.get(i);
            if (marker.timeMs > end) break;
            if (timeline.gapAt(marker.timeMs) == null) copy.markers.add(marker);
        }
        if (!recordedNames.isEmpty()) {
            var flags = timeline.markers();
            first = bound(flags, start, false, MemoryTimeline.Marker::timeMs);
            for (int i = first; i < flags.size(); i++) {
                var flag = flags.get(i);
                if (flag.timeMs() > end) break;
                String name = recordedName(flag);
                if (!name.isEmpty() && timeline.gapAt(flag.timeMs()) == null) copy.renameRecorded(flag, name);
            }
        }
        return copy;
    }

    /** Join the sidecar to real flags only. A copied or stale alias cannot invent a search result. */
    public List<MemoryLibrary.NamedMarker> namedMarkers(List<Long> recorded) {
        List<MemoryLibrary.NamedMarker> result = new ArrayList<>();
        for (Marker flag : markers) {
            String name = flag.displayName();
            if (!name.isEmpty()) result.add(new MemoryLibrary.NamedMarker(name, flag.timeMs));
        }
        if (!recordedNames.isEmpty()) {
            long last = Long.MIN_VALUE;
            for (long time : recorded) {
                String name = recordedNames.get(time);
                if (name != null && time != last) {
                    result.add(new MemoryLibrary.NamedMarker(name, time));
                    last = time;
                }
            }
            result.sort(Comparator.comparingLong(MemoryLibrary.NamedMarker::timeMs));
        }
        return List.copyOf(result);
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

    /** Exact paused position. A name the player wrote takes priority over a review cue. */
    public String markerLabelAt(List<MemoryTimeline.Marker> recorded, long at) {
        int first = bound(markers, at, false, m -> m.timeMs);
        for (int i = first; i < markers.size() && markers.get(i).timeMs == at; i++) {
            String name = markers.get(i).displayName();
            if (!name.isEmpty()) return name;
        }
        boolean captured = false;
        String review = null;
        for (int i = bound(recorded, at, false, MemoryTimeline.Marker::timeMs);
             i < recorded.size() && recorded.get(i).timeMs() == at; i++) {
            var marker = recorded.get(i);
            if (marker.cue() != MemoryTimeline.Cue.RECORDED) {
                if (review == null) review = marker.label();
            } else {
                String name = recordedName(marker);
                if (!name.isEmpty()) return name;
                captured = true;
            }
        }
        if (review != null) return "Pulsar · " + review;
        return captured ? "Recorded marker" : "";
    }

    /** First item at or after target, or strictly after it when skipping the current timestamp. */
    static <T> int bound(List<T> sorted, long target, boolean strict, ToLongFunction<T> time) {
        int lo = 0, hi = sorted.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            long t = time.applyAsLong(sorted.get(mid));
            if (t < target || (strict && t == target)) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /** Replace the closed snap interval in a sorted track. */
    static <T> void putKey(List<T> track, T key, long snapMs, ToLongFunction<T> time) {
        long at = time.applyAsLong(key);
        long lo = snapMs < 0 ? at : at - snapMs;
        long hi = at + snapMs;
        int first = bound(track, lo > at ? Long.MIN_VALUE : lo, snapMs < 0, time);
        if (snapMs >= 0) {
            int end = bound(track, hi < at ? Long.MAX_VALUE : hi, true, time);
            if (first < end) track.subList(first, end).clear();
        }
        track.add(first, key);
    }

    /** Preserve the original order for tied timestamps, just as a stable sort would. */
    static <T> int relocate(List<T> track, int index, long at, ToLongFunction<T> time) {
        if (index < 0 || index >= track.size()) return -1;
        long from = time.applyAsLong(track.get(index));
        if (from == at) return index;
        int to = bound(track, at, from > at, time) - (from < at ? 1 : 0);
        if (to != index) track.add(to, track.remove(index));
        return to;
    }

    /** The earliest of equally near keys, including coincident ones. */
    static <T> int nearest(List<T> track, long at, long radius, ToLongFunction<T> time) {
        int right = bound(track, at, false, time);
        long after = right < track.size() ? time.applyAsLong(track.get(right)) - at : -1;
        if (right > 0) {
            long earlier = time.applyAsLong(track.get(right - 1));
            long before = at - earlier;
            if (before >= 0 && before <= radius && (after < 0 || before <= after))
                return bound(track, earlier, false, time);
        }
        return after >= 0 && after <= radius ? right : -1;
    }

    private static <T> long adjacent(List<T> track, long edge, boolean forward, ToLongFunction<T> time) {
        int index = bound(track, edge, forward, time) - (forward ? 0 : 1);
        return index >= 0 && index < track.size() ? time.applyAsLong(track.get(index)) : -1;
    }

    public static long next(List<Long> markers, long timeMs, long slackMs) {
        return adjacent(markers, timeMs + slackMs, true, Long::longValue);
    }

    public static long previous(List<Long> markers, long timeMs, long slackMs) {
        return adjacent(markers, timeMs - slackMs, false, Long::longValue);
    }

    /** Pick the closest stop across the sorted tracks without building and sorting a list per click. */
    public long jumpTarget(List<Long> markerTimes, long here, long slackMs, boolean forward) {
        long edge = forward ? here + slackMs : here - slackMs;
        long best = adjacent(markerTimes, edge, forward, Long::longValue);
        best = closer(best, adjacent(camera, edge, forward, k -> k.timeMs), forward);
        best = closer(best, adjacent(speedKeys, edge, forward, k -> k.timeMs), forward);
        best = closer(best, adjacent(fovKeys, edge, forward, k -> k.timeMs), forward);
        best = closer(best, adjacent(shakeKeys, edge, forward, k -> k.timeMs), forward);
        return closer(best, adjacent(timeKeys, edge, forward, k -> k.timeMs), forward);
    }

    private static long closer(long a, long b, boolean forward) {
        if (a < 0 || b < 0) return Math.max(a, b);
        return forward ? Math.min(a, b) : Math.max(a, b);
    }
}
