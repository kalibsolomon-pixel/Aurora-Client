package com.aurora.client.memory;

import java.util.List;

/**
 * A keyframed value over recorded time (ADR 0012): playback speed for
 * speed ramps and timelapses, time of day for day-night sweeps, after
 * Flashback's speed and time keyframes. Values ease between keys
 * (smoothstep) and hold before the first key and after the last.
 */
public final class MemoryKeyTrack {
    /** Ticks in a Minecraft day. */
    public static final long DAY = 24_000L;

    private MemoryKeyTrack() {}

    /** One key: a value at a recorded time. */
    public static final class Key {
        public long timeMs;
        public double value;

        public Key() {}

        public Key(long timeMs, double value) {
            this.timeMs = timeMs;
            this.value = value;
        }
    }

    /** The value at {@code timeMs}, or NaN with no keys. */
    public static double sample(List<Key> keys, long timeMs) {
        if (keys.isEmpty()) return Double.NaN;
        Key first = keys.get(0);
        if (timeMs <= first.timeMs) return first.value;
        int i = MemoryEdits.bound(keys, timeMs, false, k -> k.timeMs);
        if (i == keys.size()) return keys.getLast().value;
        Key a = keys.get(i - 1), b = keys.get(i);
        double t = smooth((double) (timeMs - a.timeMs) / Math.max(1, b.timeMs - a.timeMs));
        return a.value + (b.value - a.value) * t;
    }

    /**
     * Time of day at {@code timeMs}, in ticks within a day. Keys hold a time
     * of day each, and the sky always turns forwards from one to the next:
     * noon to sunrise goes on through the night, not back through the morning.
     */
    public static long sampleDayTime(List<Key> keys, long timeMs) {
        if (keys.isEmpty()) return -1;
        Key first = keys.get(0);
        if (timeMs <= first.timeMs) return Math.floorMod((long) first.value, DAY);
        int i = MemoryEdits.bound(keys, timeMs, false, k -> k.timeMs);
        if (i == keys.size()) return Math.floorMod((long) keys.getLast().value, DAY);
        Key a = keys.get(i - 1), b = keys.get(i);
        double from = Math.floorMod((long) a.value, DAY);
        double to = Math.floorMod((long) b.value, DAY);
        if (to < from) to += DAY;
        double t = smooth((double) (timeMs - a.timeMs) / Math.max(1, b.timeMs - a.timeMs));
        return Math.floorMod(Math.round(from + (to - from) * t), DAY);
    }

    /** Adds a key, replacing any within {@code snapMs}; keeps the list in time order. */
    public static void put(List<Key> keys, Key key, long snapMs) {
        MemoryEdits.putKey(keys, key, snapMs, k -> k.timeMs);
    }

    /** Removes the key nearest {@code timeMs} within {@code windowMs}; false when there is none. */
    public static boolean removeNear(List<Key> keys, long timeMs, long windowMs) {
        return removeAt(keys, MemoryEdits.nearest(keys, timeMs, windowMs, k -> k.timeMs));
    }

    /** Moves the key and returns its new index, or -1 if out of range. */
    public static int move(List<Key> keys, int index, long newTimeMs) {
        int to = MemoryEdits.relocate(keys, index, newTimeMs, k -> k.timeMs);
        if (to >= 0) keys.get(to).timeMs = newTimeMs;
        return to;
    }

    /** Removes the key at {@code index}; false when out of range. */
    public static boolean removeAt(List<Key> keys, int index) {
        if (index < 0 || index >= keys.size()) return false;
        keys.remove(index);
        return true;
    }

    private static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }
}
