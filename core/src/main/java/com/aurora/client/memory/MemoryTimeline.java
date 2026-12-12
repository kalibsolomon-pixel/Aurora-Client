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

    public enum Cue { RECORDED, HIT, EMPTY, UNCONFIRMED, BLOCKED }

    /** Recorded flags and read-only review cues share navigation but never the edit history. */
    public record Marker(long timeMs, String label, Cue cue) {
        public Marker(long timeMs, String label) { this(timeMs, label, Cue.RECORDED); }
    }

    /** Open interval between the final frame before a pause and the first complete frame after it. */
    public record Gap(long beforeMs, long afterMs) {}

    private final byte[] stream;
    private final byte[] kinds;
    private final long[] times;
    private final int[] offsets;
    private final int[] lengths;
    private final List<Keyframe> keyframes;
    private final List<Marker> markers;
    private final List<Gap> gaps;
    private final long[] pausedMs;
    private final long startMs;

    private MemoryTimeline(byte[] stream, byte[] kinds, long[] times, int[] offsets, int[] lengths, List<Keyframe> keyframes,
                           List<Marker> markers, List<Gap> gaps, long startMs) {
        this.stream = stream;
        this.kinds = kinds;
        this.times = times;
        this.offsets = offsets;
        this.lengths = lengths;
        this.keyframes = List.copyOf(keyframes);
        this.markers = List.copyOf(markers);
        this.gaps = List.copyOf(gaps);
        pausedMs = new long[gaps.size() + 1];
        for (int i = 0; i < gaps.size(); i++) {
            var gap = gaps.get(i);
            pausedMs[i + 1] = pausedMs[i] + (gap.afterMs() - gap.beforeMs());
        }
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
        List<Gap> gaps = new ArrayList<>();
        int pendingCut = -1;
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
                if (pendingCut >= 0) {
                    gaps.add(new Gap(times[pendingCut - 1], time));
                    pendingCut = -1;
                }
                keyframes.add(new Keyframe(openBegin, n, times[openBegin], time));
                openBegin = -1;
            } else if (kind == MemoryRecordKind.MARKER && pendingCut < 0) {
                markers.add(new Marker(time, new String(stream, offset, length, java.nio.charset.StandardCharsets.UTF_8)));
            } else if (kind == MemoryRecordKind.CUT) {
                // CUT is stamped at resume, not at the moment the player paused.
                // Multiple interrupted resumes form one gap until a whole keyframe arrives.
                if (!keyframes.isEmpty() && pendingCut < 0) pendingCut = n;
                openBegin = -1;
            }
            n++;
        }
        if (keyframes.isEmpty()) throw new IllegalArgumentException("the clip has no complete keyframe");
        // Stopping during resume must not leave the player waiting for a world that never finished.
        if (pendingCut >= 0) n = pendingCut;
        long last = Math.max(keyframes.getFirst().endMs(), times[n - 1]);
        long requested = Math.min(Math.max(keyframes.getFirst().endMs(), notBeforeMs), last);
        long start = snap(gaps, requested, true);
        // Earlier records are required to rebuild the world, but their markers cannot be reached.
        markers.removeIf(marker -> marker.timeMs() < start);
        gaps.removeIf(gap -> gap.afterMs() <= start);
        return new MemoryTimeline(stream, java.util.Arrays.copyOf(kinds, n), java.util.Arrays.copyOf(times, n),
                java.util.Arrays.copyOf(offsets, n), java.util.Arrays.copyOf(lengths, n), keyframes, markers, gaps, start);
    }

    public int size() { return kinds.length; }
    public byte kind(int i) { return kinds[i]; }
    public long time(int i) { return times[i]; }
    public byte[] array() { return stream; }
    public int offset(int i) { return offsets[i]; }
    /** The record header begins immediately after the previous payload. */
    int recordStart(int i) { return i == 0 ? 0 : offsets[i - 1] + lengths[i - 1]; }
    public int length(int i) { return lengths[i]; }
    public List<Keyframe> keyframes() { return keyframes; }
    public List<Marker> markers() { return markers; }
    public List<Gap> gaps() { return gaps; }

    /** Overlay clip-relative cues on this viewing session only. The packet stream stays untouched. */
    public MemoryTimeline withReviewMarkers(List<Marker> cues) {
        if (cues.isEmpty()) return this;
        var combined = new ArrayList<>(markers);
        for (Marker cue : cues) {
            if (cue.cue() == Cue.RECORDED || cue.timeMs() < 0 || cue.timeMs() > durationMs()) continue;
            long at = startMs + cue.timeMs();
            if (gapAt(at) == null) combined.add(new Marker(at, cue.label(), cue.cue()));
        }
        if (combined.size() == markers.size()) return this;
        combined.sort(java.util.Comparator.comparingLong(Marker::timeMs));
        return new MemoryTimeline(stream, kinds, times, offsets, lengths, keyframes, combined, gaps, startMs);
    }

    /** First gap that might be visible, including one spanning the entire zoom window. */
    public int firstGapAfter(long timeMs) { return firstGapAfter(gaps, timeMs); }

    static int firstGapAfter(List<Gap> gaps, long timeMs) {
        int lo = 0, hi = gaps.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (gaps.get(mid).afterMs() <= timeMs) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    public Gap gapAt(long timeMs) { return gapAt(gaps, timeMs); }

    private static Gap gapAt(List<Gap> gaps, long timeMs) {
        int index = firstGapAfter(gaps, timeMs);
        if (index == gaps.size()) return null;
        Gap gap = gaps.get(index);
        return gap.beforeMs() < timeMs ? gap : null;
    }

    private static long snap(List<Gap> gaps, long timeMs, boolean forward) {
        Gap gap = gapAt(gaps, timeMs);
        return gap == null ? timeMs : forward ? gap.afterMs() : gap.beforeMs();
    }

    /** A step back across a pause must reach the earlier frame, not restart the same keyframe. */
    public long playableTime(long timeMs, boolean forward) {
        return snap(gaps, Math.clamp(timeMs, startMs, endMs()), forward);
    }

    /** The same playable boundaries for preview, trim and video export. */
    public record Range(long inMs, long outMs) {}

    /** Missing handles use the clip edges. A selection containing only a pause has no range. */
    public Range range(long inMs, long outMs) {
        long from = inMs < 0 ? startMs() : playableTime(inMs, true);
        long to = outMs < 0 ? endMs() : playableTime(outMs, false);
        return hasFootage(from, to) ? new Range(from, to) : null;
    }

    /** The nearest selectable frame under the cursor, respecting the opposite range handle. */
    public long nearestPlayable(long timeMs, long minMs, long maxMs) {
        long target = Math.clamp(timeMs, minMs, maxMs);
        Gap gap = gapAt(target);
        if (gap == null) return target;
        if (gap.beforeMs() < minMs) return gap.afterMs();
        if (gap.afterMs() > maxMs) return gap.beforeMs();
        return target - gap.beforeMs() <= gap.afterMs() - target ? gap.beforeMs() : gap.afterMs();
    }

    /** Playback duration excluding pauses. The orbit camera also samples this on every tick. */
    public long footageMs(long fromMs, long toMs) {
        return Math.max(0, (toMs - fromMs) - (pausedBefore(toMs) - pausedBefore(fromMs)));
    }

    private long pausedBefore(long timeMs) {
        int index = firstGapAfter(timeMs);
        long partial = index < gaps.size() ? Math.max(0, timeMs - gaps.get(index).beforeMs()) : 0;
        return pausedMs[index] + partial;
    }

    /** A range exactly spanning a pause has no footage between its handles. */
    public boolean hasFootage(long fromMs, long toMs) {
        if (toMs <= fromMs) return false;
        var gap = gapAt(fromMs + 1);
        return gap == null || gap.afterMs() < toMs;
    }

    /** Advance a cut immediately after the last live record, without waiting for its resume timestamp. */
    public boolean due(int index, long positionMs) {
        if (kinds[index] == MemoryRecordKind.CUT && index > 0) return positionMs > times[index - 1];
        return times[index] <= positionMs;
    }

    /** Recorded time at playback position 0: the first moment the whole world is in place, or a trimmed clip's in point. */
    public long startMs() { return startMs; }

    public long endMs() { return Math.max(startMs(), times[times.length - 1]); }

    /** Playback length in ms. */
    public long durationMs() { return endMs() - startMs(); }

    /** First complete keyframe after a cut. Interrupted resume attempts may span several segments. */
    public Keyframe keyframeAfter(int index) {
        int lo = 0, hi = keyframes.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (keyframes.get(mid).beginIndex() <= index) lo = mid + 1;
            else hi = mid;
        }
        return lo == keyframes.size() ? null : keyframes.get(lo);
    }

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
