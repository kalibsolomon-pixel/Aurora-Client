package com.aurora.client.memory;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/** A time packet may update just one clock, or only game time. Keep each clock's last sync independently. */
public final class MemoryClocks<C> {
    public record Reading(long gameTime, long ticks, float fraction, float rate) {
        public Reading at(long now) {
            if (now == gameTime) return this;
            double elapsed = fraction + (now - gameTime) * (double) rate;
            long whole = (long) Math.floor(elapsed);
            return new Reading(now, ticks + whole, (float) (elapsed - whole), rate);
        }
    }

    private final Map<C, Reading> recorded = new HashMap<>();
    private C frozen;
    private long shown = -1;

    public void clear() {
        recorded.clear();
        frozen = null;
    }

    /** Vanilla applies the new value too, so a matching override must be reapplied after this packet. */
    public void sync(C clock, Reading reading) {
        recorded.put(clock, reading);
        if (clock.equals(frozen)) frozen = null;
    }

    /** Older clips may lack the initial sync. Anchor them to the sky currently visible in the client. */
    private Reading anchor(C clock, long now, long visible) {
        Reading prior = recorded.get(clock);
        if (prior != null) prior = prior.at(now);
        Reading current = prior == null ? new Reading(now, visible, 0, 1)
                : new Reading(now, visible, prior.fraction, prior.rate);
        recorded.put(clock, current);
        return current;
    }

    /** A new keyframe needs all known clocks, including paused clocks in other dimensions. */
    public void snapshot(long now, C active, long visible, BiConsumer<C, Reading> sink) {
        if (active != null) anchor(active, now, visible);
        recorded.forEach((clock, reading) -> sink.accept(clock, reading.at(now)));
    }

    /** Freeze only the active sky. Restore the old clock at current game time on exit or dimension change. */
    public void show(long now, C active, long visible, long desired, BiConsumer<C, Reading> sink) {
        if (frozen != null && (desired < 0 || !frozen.equals(active))) {
            sink.accept(frozen, recorded.get(frozen).at(now));
            frozen = null;
        }
        if (desired < 0 || active == null || frozen != null && shown == desired) return;
        if (frozen == null) anchor(active, now, visible);
        frozen = active;
        shown = desired;
        long day = Math.floorDiv(visible, MemoryKeyTrack.DAY) * MemoryKeyTrack.DAY;
        sink.accept(active, new Reading(now, day + desired, 0, 0));
    }

    public boolean overridden() {
        return frozen != null;
    }
}
