package com.aurora.client.memory;

import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;

/** Session-only playheads. Retain neither the world nor the clip's timeline, markers or server. */
public final class MemoryProgress {
    static final int LIMIT = 32;
    private final LinkedHashMap<Path, Point> points = new LinkedHashMap<>();

    public record Point(Instant recordedAt, long durationMs, long startMs, long offsetMs, long timelineMs) {
        public float fraction() { return (float) offsetMs / timelineMs; }
    }

    /** The editor clock can include paused intervals, and starts after the first complete snapshot. */
    public synchronized void remember(Path file, MemoryClipFile.Meta meta, long offsetMs, long timelineMs) {
        points.remove(file);
        if (offsetMs < 1_000 || timelineMs - offsetMs < 1_000) return;
        points.put(file, new Point(meta.recordedAt(), meta.durationMs(), meta.startMs(), offsetMs, timelineMs));
        if (points.size() > LIMIT) points.pollFirstEntry();
    }

    public synchronized Point get(Path file, MemoryClipFile.Meta meta) {
        Point point = points.get(file);
        return point != null && point.recordedAt().equals(meta.recordedAt())
                && point.durationMs() == meta.durationMs() && point.startMs() == meta.startMs() ? point : null;
    }

    public synchronized void renamed(Path from, Path to) {
        Point point = points.remove(from);
        points.remove(to);
        if (point != null) points.put(to, point);
    }

    public synchronized void forget(Path file) { points.remove(file); }
}
