package com.aurora.client.diagnostics;

/** Client-thread ring. A tick closes a correlation window, never attributing cause. */
public final class FrameTrace {
    public static final int SIZE = 60;
    private final int[] micros = new int[SIZE];
    private int cursor, spikes, pending, gc, chunks, reloads;
    private long last, collections = -1;

    public void frame(long now) {
        if (last != 0 && now > last) {
            long us = (now - last) / 1000;
            micros[cursor] = (int) Math.min(1_000_000, us);
            cursor = (cursor + 1) % SIZE;
            if (us >= 50_000) {
                pending++;
                spikes++;
            }
        }
        last = now;
    }

    public int micros(int index) { return micros[(cursor + index) % SIZE]; }

    public void tick(long count, boolean loaded, boolean reloading) {
        if (collections >= 0 && count > collections) gc += pending;
        if (loaded) chunks += pending;
        if (reloading) reloads += pending;
        collections = count;
        pending = 0;
    }

    public String summary() {
        return spikes + " spikes | GC " + gc + " | chunks " + chunks + " | reload " + reloads;
    }
}
