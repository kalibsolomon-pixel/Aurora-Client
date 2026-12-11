package com.aurora.client.pulsar;

import com.aurora.client.memory.MemoryClipFile;
import com.aurora.client.memory.MemoryLibrary;
import java.util.List;

/** Finds the saved Memory clip that shows a Pulsar recording, and where in it the fight begins. */
public final class PulsarMemory {
    /** Playback starts this long before the fight so its opening is on screen. */
    static final long LEAD_IN_MS = 3_000;

    /** The clip to open and the time into it, from its first frame, to start at. */
    public record Match<T extends MemoryLibrary.Item>(T item, long offsetMs) {}

    private PulsarMemory() {}

    /**
     * How far back a clip cut at {@code nowMillis} reaches for a fight that began at {@code
     * fightStartMillis}: the whole fight and the same lead-in Watch in Memory starts from. Memory
     * caps it at what its buffer still holds.
     */
    public static long fightClipMs(long fightStartMillis, long nowMillis) {
        return Math.max(0, nowMillis - fightStartMillis) + LEAD_IN_MS;
    }

    /**
     * The wall-clock span {@code meta} covers, or null when it cannot be placed in time. A clip
     * saved from the buffer ends when it was saved; a recording (and each of its parts) starts then.
     * A trimmed copy keeps its source's time, so where its own content falls is unknown.
     */
    static long[] span(MemoryClipFile.Meta meta) {
        if (meta == null || meta.recordedAt() == null || meta.startMs() > 0 || meta.durationMs() <= 0) return null;
        long at = meta.recordedAt().toEpochMilli();
        return MemoryClipFile.KIND_RECORDING.equals(meta.kind())
                ? new long[] {at, at + meta.durationMs()}
                : new long[] {at - meta.durationMs(), at};
    }

    /**
     * The item that shows most of the fight from {@code fromMillis} to {@code toMillis} (the newest
     * on a tie), or null when none overlaps it.
     */
    public static <T extends MemoryLibrary.Item> Match<T> find(List<T> items, long fromMillis, long toMillis) {
        T best = null;
        long bestOverlap = 0, bestStart = 0;
        for (T item : items) {
            long[] span = span(item.meta());
            if (span == null) continue;
            long overlap = Math.min(span[1], Math.max(toMillis, fromMillis + 1)) - Math.max(span[0], fromMillis);
            if (overlap <= 0) continue;
            if (best == null || overlap > bestOverlap
                    || overlap == bestOverlap && item.meta().recordedAt().isAfter(best.meta().recordedAt())) {
                best = item;
                bestOverlap = overlap;
                bestStart = span[0];
            }
        }
        if (best == null) return null;
        long offset = Math.max(0, Math.min(best.meta().durationMs(), fromMillis - LEAD_IN_MS - bestStart));
        return new Match<>(best, offset);
    }
}
