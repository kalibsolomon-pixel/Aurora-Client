package com.aurora.client.memory;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * The rolling buffer behind Memory (ADR 0012): the session header plus the
 * last few minutes of play records, in compressed segments.
 *
 * <p>A segment closes after {@link #SEGMENT_MS} or {@link #SEGMENT_BYTES} and
 * is deflated on the given executor, so writers never wait for compression.
 * Every {@link #beginKeyframe keyframe} starts a new segment; a keyframe
 * segment and the segments after it, up to the next keyframe, form a group.
 * Trimming and the memory cap drop whole groups, oldest first, and never the
 * newest complete keyframe at or before the window start, so a clip can
 * always start at a complete keyframe.
 *
 * <p>Appends come from the network thread and the client thread; every
 * method locks the buffer, and none does more than copy bytes under it.
 */
public final class MemoryBuffer {
    static final long SEGMENT_MS = 5_000;
    static final int SEGMENT_BYTES = 1 << 20;

    private final Executor compressor;
    private final ArrayDeque<Segment> segments = new ArrayDeque<>();
    private final MemoryRecords.Bytes header = new MemoryRecords.Bytes(64 * 1024);
    private Segment open;
    private Segment pendingKeyframe;
    private long lastTimeMs;

    /** Sees every segment as it is compressed, in order, on the compressor's thread. */
    public interface SegmentListener {
        /**
         * {@code keyframeStart}: the segment begins with a keyframe.
         * {@code deflated} is the segment's records, deflated.
         */
        void segment(long startMs, boolean keyframeStart, byte[] deflated);
    }

    private volatile SegmentListener listener;

    public MemoryBuffer(Executor compressor) {
        this.compressor = compressor;
    }

    /** A recording taps the stream here; null stops it. */
    public void listen(SegmentListener listener) {
        this.listener = listener;
    }

    public SegmentListener listener() { return listener; }

    /** A copy of the session header. */
    public synchronized byte[] header() {
        return header.toByteArray();
    }

    /** Closes the open segment now, so everything appended so far reaches the listener. */
    public synchronized void flush() {
        closeOpen();
    }

    /** Runs {@code task} on the compressor after every segment closed so far has been delivered. */
    public void afterPending(Runnable task) {
        compressor.execute(task);
    }

    /** Drops everything, including the session header. */
    public synchronized void clear() {
        segments.clear();
        header.clear();
        open = null;
        pendingKeyframe = null;
        lastTimeMs = 0;
    }

    /** Appends a record to the session header (configuration phase). */
    public synchronized void appendHeader(byte kind, long timeMs, byte[] payload, int offset, int length) {
        header.writeRecord(kind, timeMs, payload, offset, length);
    }

    public synchronized void append(byte kind, long timeMs, byte[] payload, int offset, int length) {
        Segment segment = openFor(timeMs);
        segment.bytes.writeRecord(kind, timeMs, payload, offset, length);
        segment.endMs = Math.max(segment.endMs, timeMs);
        lastTimeMs = Math.max(lastTimeMs, timeMs);
    }

    public void append(byte kind, long timeMs, byte[] payload) {
        append(kind, timeMs, payload, 0, payload.length);
    }

    /** Starts a keyframe in a new segment. An unfinished earlier keyframe is abandoned. */
    public synchronized void beginKeyframe(long timeMs) {
        closeOpen();
        open = new Segment(timeMs, true);
        segments.addLast(open);
        pendingKeyframe = open;
        append(MemoryRecordKind.KEYFRAME_BEGIN, timeMs, EMPTY, 0, 0);
    }

    /** Completes the keyframe begun last; playback may start at it from now on. */
    public synchronized void endKeyframe(long timeMs) {
        if (pendingKeyframe == null) return;
        append(MemoryRecordKind.KEYFRAME_END, timeMs, EMPTY, 0, 0);
        pendingKeyframe.keyframeComplete = true;
        pendingKeyframe = null;
    }

    /** Abandons the keyframe in progress: it never becomes a starting point. */
    public synchronized void abortKeyframe() {
        pendingKeyframe = null;
    }

    public synchronized boolean keyframeInProgress() {
        return pendingKeyframe != null;
    }

    /**
     * Drops groups that ended before the window, then the oldest groups while
     * the buffer is over {@code maxBytes}. Returns how many groups the cap
     * dropped (zero when only the window trimmed).
     */
    public synchronized int trim(long lengthMs, long maxBytes) {
        long windowStart = lastTimeMs - lengthMs;
        Segment keep = null;
        for (Segment s : segments) {
            if (s.startMs > windowStart) break;
            if (s.isStart()) keep = s;
        }
        if (keep != null) dropBefore(keep);

        int dropped = 0;
        while (memoryBytesLocked() > maxBytes) {
            Segment next = secondStart();
            if (next == null) break;
            dropBefore(next);
            dropped++;
        }
        return dropped;
    }

    /**
     * Freezes the last {@code lengthMs} as a clip, starting at the newest
     * complete keyframe at or before the window start (or the oldest one
     * when the session is younger than the window). Null when no keyframe is
     * complete yet.
     */
    public synchronized Clip clip(long lengthMs) {
        Segment start = null;
        long from = lastTimeMs - lengthMs;
        for (Segment s : segments) {
            if (!s.isStart()) continue;
            if (start == null || s.startMs <= from) start = s;
        }
        if (start == null) return null;
        closeOpen();
        List<Segment> picked = new ArrayList<>();
        boolean in = false;
        for (Segment s : segments) {
            if (s == start) in = true;
            if (in) picked.add(s);
        }
        return new Clip(header.toByteArray(), List.copyOf(picked), start.startMs, lastTimeMs);
    }

    public synchronized long memoryBytes() {
        return memoryBytesLocked() + header.size();
    }

    public synchronized long lastTimeMs() {
        return lastTimeMs;
    }

    synchronized int segmentCount() {
        return segments.size();
    }

    private long memoryBytesLocked() {
        long total = 0;
        for (Segment s : segments) total += s.memoryBytes();
        return total;
    }

    private Segment secondStart() {
        boolean first = true;
        for (Segment s : segments) {
            if (!s.isStart()) continue;
            if (first) { first = false; continue; }
            return s;
        }
        return null;
    }

    private void dropBefore(Segment keep) {
        while (!segments.isEmpty() && segments.peekFirst() != keep) {
            Segment dropped = segments.removeFirst();
            if (dropped == pendingKeyframe) pendingKeyframe = null;
        }
    }

    private Segment openFor(long timeMs) {
        if (open != null && (open.bytes.size() >= SEGMENT_BYTES || timeMs - open.startMs >= SEGMENT_MS)) {
            closeOpen();
        }
        if (open == null) {
            open = new Segment(timeMs, false);
            segments.addLast(open);
        }
        return open;
    }

    private void closeOpen() {
        Segment segment = open;
        if (segment == null) return;
        open = null;
        byte[] raw = segment.bytes.toByteArray();
        segment.bytes = null;
        segment.raw = raw;
        compressor.execute(() -> {
            byte[] deflated = deflate(raw);
            synchronized (MemoryBuffer.this) {
                segment.deflated = deflated;
                segment.raw = null;
            }
            SegmentListener tap = listener;
            if (tap != null) tap.segment(segment.startMs, segment.keyframeStart, deflated);
        });
    }

    static byte[] deflate(byte[] raw) {
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, raw.length / 3));
            byte[] chunk = new byte[16 * 1024];
            while (!deflater.finished()) {
                int n = deflater.deflate(chunk);
                out.write(chunk, 0, n);
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    static byte[] inflate(byte[] deflated) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(deflated);
            ByteArrayOutputStream out = new ByteArrayOutputStream(deflated.length * 3);
            byte[] chunk = new byte[16 * 1024];
            while (!inflater.finished()) {
                int n = inflater.inflate(chunk);
                if (n == 0 && !inflater.finished() && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new IllegalStateException("truncated Memory segment");
                }
                out.write(chunk, 0, n);
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IllegalStateException("corrupt Memory segment", e);
        } finally {
            inflater.end();
        }
    }

    private static final byte[] EMPTY = new byte[0];

    /** A run of records. Mutable only while it is the open segment, under the buffer's lock. */
    static final class Segment {
        final long startMs;
        final boolean keyframeStart;
        long endMs;
        boolean keyframeComplete;
        MemoryRecords.Bytes bytes = new MemoryRecords.Bytes(64 * 1024);
        byte[] raw;
        byte[] deflated;

        Segment(long startMs, boolean keyframeStart) {
            this.startMs = startMs;
            this.endMs = startMs;
            this.keyframeStart = keyframeStart;
        }

        boolean isStart() { return keyframeStart && keyframeComplete; }

        long memoryBytes() {
            if (bytes != null) return bytes.size();
            if (deflated != null) return deflated.length;
            return raw != null ? raw.length : 0;
        }
    }

    /**
     * A frozen clip: the session header and the closed segments from its
     * starting keyframe on. Reading may wait for a segment's compression.
     */
    public final class Clip implements MemoryClipFile.Segments {
        private final byte[] header;
        private final List<Segment> segments;
        private final long startMs;
        private final long endMs;

        Clip(byte[] header, List<Segment> segments, long startMs, long endMs) {
            this.header = header;
            this.segments = segments;
            this.startMs = startMs;
            this.endMs = endMs;
        }

        public byte[] header() { return header; }
        public long startMs() { return startMs; }
        public long endMs() { return endMs; }
        public long durationMs() { return endMs - startMs; }
        @Override public int segmentCount() { return segments.size(); }

        /** The records of segment {@code i}, decompressed. */
        @Override public byte[] segment(int i) {
            Segment s = segments.get(i);
            byte[] raw;
            byte[] deflated;
            synchronized (MemoryBuffer.this) {
                raw = s.raw;
                deflated = s.deflated;
            }
            return raw != null ? raw : inflate(deflated);
        }
    }
}
