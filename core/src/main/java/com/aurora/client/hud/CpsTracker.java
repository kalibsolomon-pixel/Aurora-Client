package com.aurora.client.hud;

/**
 * Rolling 1-second clicks-per-second tracker.
 *
 * <p>Timestamps live in a fixed ring of primitive longs. Entries older than
 * 1000 ms are evicted on every click as well as every query, so the ring stays
 * bounded when no CPS readout is reading it (before 2026-12-10 an unread
 * tracker kept every click of the session, boxed). A burst faster than
 * {@link #CAPACITY} clicks per second drops the oldest entries, so the reading
 * saturates there.
 */
public class CpsTracker {
    static final int CAPACITY = 256;

    private final long[] clicks = new long[CAPACITY];
    private int head;
    private int size;

    public void click() {
        click(System.currentTimeMillis());
    }

    public int get() {
        return get(System.currentTimeMillis());
    }

    void click(long now) {
        evictBefore(now - 1000L);
        if (size == CAPACITY) {
            head = (head + 1) % CAPACITY;
            size--;
        }
        clicks[(head + size) % CAPACITY] = now;
        size++;
    }

    int get(long now) {
        evictBefore(now - 1000L);
        return size;
    }

    private void evictBefore(long cutoff) {
        while (size > 0 && clicks[head] < cutoff) {
            head = (head + 1) % CAPACITY;
            size--;
        }
    }
}
