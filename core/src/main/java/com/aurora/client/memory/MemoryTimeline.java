package com.aurora.client.memory;

import java.util.ArrayList;
import java.util.List;

/**
 * An index over a clip's {@code stream.bin} for playback (ADR 0012): where each
 * record is, which keyframes are complete, and which records apply when
 * playback starts at a given keyframe.
 *
 * <p>Playback time runs from the end of the first complete keyframe, the first
 * moment the whole world is in place, to the last record.
 */
public final class MemoryTimeline {
    /** A complete keyframe: record indices of its markers and their times. */
    public record Keyframe(int beginIndex, int endIndex, long beginMs, long endMs) {}

    /** A marker placed while recording: its recorded time and label. */
    public record Marker(long timeMs, String label) {}

    private final byte[] stream;
    private final byte[] kinds;
    private final long[] times;
    private final int[] offsets;
    private final int[] lengths;
    private final List<Keyframe> keyframes;
    private final List<Marker> markers;
    private final List<Long> cuts;
    private final long startMs;

    private MemoryTimeline(byte[] stream, byte[] kinds, long[] times, int[] offsets, int[] lengths, List<Keyframe> keyframes,
                           List<Marker> markers, List<Long> cuts, long startMs) {
        this.stream = stream;
        this.kinds = kinds;
        this.times = times;
        this.offsets = offsets;
        this.lengths = lengths;
        this.keyframes = List.copyOf(keyframes);
        this.markers = List.copyOf(markers);
        this.cuts = List.copyOf(cuts);
        this.startMs = startMs;
    }

    /** Indexes {@code stream}; throws {@link IllegalArgumentException} when it has no complete keyframe. */
    public static MemoryTimeline index(byte[] stream) {
        return index(stream, 0);
    }

    /**
     * As {@link #index(byte[])}, with playback starting no earlier than
     * recorded time {@code notBeforeMs} (a trimmed clip's in point).
     */
    public static MemoryTimeline index(byte[] stream, long notBeforeMs) {
        int capacity = 1024;
        byte[] kinds = new byte[capacity];
        long[] times = new long[capacity];
        int[] offsets = new int[capacity];
        int[] lengths = new int[capacity];
        List<Keyframe> keyframes = new ArrayList<>();
        List<Marker> markers = new ArrayList<>();
        List<Long> cuts = new ArrayList<>();
        int n = 0;
        int openBegin = -1;
        MemoryRecords.Cursor cursor = new MemoryRecords.Cursor(stream);
        while (cursor.next()) {
            if (n == kinds.length) {
                capacity *= 2;
                kinds = java.util.Arrays.copyOf(kinds, capacity);
                times = java.util.Arrays.copyOf(times, capacity);
                offsets = java.util.Arrays.copyOf(offsets, capacity);
                lengths = java.util.Arrays.copyOf(lengths, capacity);
            }
            byte kind = cursor.kind();
            long time = cursor.timeMs();
            int offset = cursor.offset();
            int length = cursor.length();
            kinds[n] = kind;
            times[n] = time;
            offsets[n] = offset;
            lengths[n] = length;
            if (kind == MemoryRecordKind.KEYFRAME_BEGIN) {
                openBegin = n;
            } else if (kind == MemoryRecordKind.KEYFRAME_END && openBegin >= 0) {
                keyframes.add(new Keyframe(openBegin, n, times[openBegin], time));
                openBegin = -1;
            } else if (kind == MemoryRecordKind.MARKER) {
                markers.add(new Marker(time, new String(stream, offset, length, java.nio.charset.StandardCharsets.UTF_8)));
            } else if (kind == MemoryRecordKind.CUT) {
                cuts.add(time);
            }
            n++;
        }
        if (keyframes.isEmpty()) throw new IllegalArgumentException("the clip has no complete keyframe");
        long last = n == 0 ? 0 : times[n - 1];
        long start = Math.min(Math.max(keyframes.get(0).endMs(), notBeforeMs), Math.max(keyframes.get(0).endMs(), last));
        // Earlier records are required to rebuild the world, but their markers cannot be reached.
        markers.removeIf(marker -> marker.timeMs() < start);
        cuts.removeIf(time -> time < start);
        return new MemoryTimeline(stream, java.util.Arrays.copyOf(kinds, n), java.util.Arrays.copyOf(times, n),
                java.util.Arrays.copyOf(offsets, n), java.util.Arrays.copyOf(lengths, n), keyframes, markers, cuts, start);
    }

    public int size() { return kinds.length; }
    public byte kind(int i) { return kinds[i]; }
    public long time(int i) { return times[i]; }
    public byte[] array() { return stream; }
    public int offset(int i) { return offsets[i]; }
    public int length(int i) { return lengths[i]; }
    public List<Keyframe> keyframes() { return keyframes; }
    public List<Marker> markers() { return markers; }
    /** Where a recording was paused; playback jumps from each to the keyframe after it. */
    public List<Long> cuts() { return cuts; }

    /** Recorded time at playback position 0: the first moment the whole world is in place, or a trimmed clip's in point. */
    public long startMs() { return startMs; }

    public long endMs() { return Math.max(startMs(), times[times.length - 1]); }

    /** Playback length in ms. */
    public long durationMs() { return endMs() - startMs(); }

    /** The newest complete keyframe that is in place by recorded time {@code timeMs}; the first one before it. */
    public Keyframe keyframeFor(long timeMs) {
        int lo = 0, hi = keyframes.size() - 1;
        int best = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (keyframes.get(mid).endMs() <= timeMs) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return keyframes.get(best);
    }

    /**
     * Whether record {@code i} is fed to the client when playback started at
     * {@code start}. Markers never are; a keyframe's own state only for the
     * keyframe playback started at, since another keyframe's state would
     * reload the world mid-clip.
     */
    public boolean applies(int i, Keyframe start) {
        if (i <= start.beginIndex()) return false;
        return switch (kinds[i]) {
            case MemoryRecordKind.PACKET, MemoryRecordKind.LOCAL -> true;
            // State records only ever sit between their own keyframe's markers.
            case MemoryRecordKind.STATE -> i < start.endIndex();
            default -> false;
        };
    }
}
