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
 * added and the in and out points for trimming. Kept beside the clip as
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

    public List<Marker> markers = new ArrayList<>();
    /** Trim range; -1 when unset. */
    public long inMs = -1;
    public long outMs = -1;

    public static Path pathFor(Path clip) {
        return clip.resolveSibling(clip.getFileName() + SUFFIX);
    }

    /** The clip's edits, or empty ones when it has none or they cannot be read. */
    public static MemoryEdits load(Path clip) {
        Path file = pathFor(clip);
        if (!Files.isRegularFile(file)) return new MemoryEdits();
        try {
            MemoryEdits edits = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), MemoryEdits.class);
            if (edits == null) return new MemoryEdits();
            if (edits.markers == null) edits.markers = new ArrayList<>();
            return edits;
        } catch (IOException | JsonParseException e) {
            return new MemoryEdits();
        }
    }

    /** Writes beside the clip, whole or not at all; with nothing to keep, removes the file. */
    public void save(Path clip) throws IOException {
        Path file = pathFor(clip);
        if (isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        Path temp = Files.createTempFile(file.getParent(), "edits", ".tmp");
        try {
            Files.writeString(temp, GSON.toJson(this), StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public boolean isEmpty() {
        return markers.isEmpty() && inMs < 0 && outMs < 0;
    }

    public void addMarker(long timeMs, String label) {
        markers.add(new Marker(timeMs, label));
        markers.sort(Comparator.comparingLong(m -> m.timeMs));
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
