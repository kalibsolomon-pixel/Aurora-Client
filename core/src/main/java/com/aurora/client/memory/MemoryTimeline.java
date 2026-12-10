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

    private final byte[] stream;
    private final byte[] kinds;
    private final long[] times;
    private final int[] offsets;
    private final int[] lengths;
    private final List<Keyframe> keyframes;

    private MemoryTimeline(byte[] stream, byte[] kinds, long[] times, int[] offsets, int[] lengths, List<Keyframe> keyframes) {
        this.stream = stream;
        this.kinds = kinds;
        this.times = times;
        this.offsets = offsets;
        this.lengths = lengths;
        this.keyframes = List.copyOf(keyframes);
    }

    /** Indexes {@code stream}; throws {@link IllegalArgumentException} when it has no complete keyframe. */
    public static MemoryTimeline index(byte[] stream) {
        int capacity = 1024;
        byte[] kinds = new byte[capacity];
        long[] times = new long[capacity];
        int[] offsets = new int[capacity];
        int[] lengths = new int[capacity];
        List<Keyframe> keyframes = new ArrayList<>();
        int n = 0;
        int openBegin = -1;
        MemoryRecords.Reader reader = new MemoryRecords.Reader(stream);
        while (reader.hasNext()) {
            MemoryRecords.Record r = reader.next();
            if (n == kinds.length) {
                capacity *= 2;
                kinds = java.util.Arrays.copyOf(kinds, capacity);
                times = java.util.Arrays.copyOf(times, capacity);
                offsets = java.util.Arrays.copyOf(offsets, capacity);
                lengths = java.util.Arrays.copyOf(lengths, capacity);
            }
            kinds[n] = r.kind();
            times[n] = r.timeMs();
            offsets[n] = r.offset();
            lengths[n] = r.length();
            if (r.kind() == MemoryRecordKind.KEYFRAME_BEGIN) {
                openBegin = n;
            } else if (r.kind() == MemoryRecordKind.KEYFRAME_END && openBegin >= 0) {
                keyframes.add(new Keyframe(openBegin, n, times[openBegin], r.timeMs()));
                openBegin = -1;
            }
            n++;
        }
        if (keyframes.isEmpty()) throw new IllegalArgumentException("the clip has no complete keyframe");
        return new MemoryTimeline(stream, java.util.Arrays.copyOf(kinds, n), java.util.Arrays.copyOf(times, n),
                java.util.Arrays.copyOf(offsets, n), java.util.Arrays.copyOf(lengths, n), keyframes);
    }

    public int size() { return kinds.length; }
    public byte kind(int i) { return kinds[i]; }
    public long time(int i) { return times[i]; }
    public byte[] array() { return stream; }
    public int offset(int i) { return offsets[i]; }
    public int length(int i) { return lengths[i]; }
    public List<Keyframe> keyframes() { return keyframes; }

    /** Recorded time at playback position 0. */
    public long startMs() { return keyframes.get(0).endMs(); }

    public long endMs() { return Math.max(startMs(), times[times.length - 1]); }

    /** Playback length in ms. */
    public long durationMs() { return endMs() - startMs(); }

    /** The newest complete keyframe that is in place by recorded time {@code timeMs}; the first one before it. */
    public Keyframe keyframeFor(long timeMs) {
        Keyframe best = keyframes.get(0);
        for (Keyframe k : keyframes) {
            if (k.endMs() <= timeMs) best = k;
            else break;
        }
        return best;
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
