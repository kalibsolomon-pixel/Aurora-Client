package com.aurora.client.pulsar;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Client-thread ownership of the replay footage offered in chat and on the dashboard.
 * Starting a write reserves the offer. Only a committed file consumes it, and a failed
 * write can retry until the original expiry or eviction, without extending its lifetime.
 */
public final class ClipOffers<T> {
    public static final long LIFETIME_MS = 5 * 60_000L;
    private static final int CAPACITY = 2;

    public enum State { UNAVAILABLE, AVAILABLE, SAVING, SAVED }

    public record Offer<T>(T clip, String name, long expiresAt) {}

    private final LinkedHashMap<String, Offer<T>> offers = new LinkedHashMap<>();
    private final Map<String, Offer<T>> writing = new LinkedHashMap<>();
    private final LinkedHashMap<String, Boolean> saved = new LinkedHashMap<>();
    private final Consumer<T> release;

    public ClipOffers(Consumer<T> release) {
        this.release = release;
    }

    public void add(String id, T clip, String name, long now) {
        if (writing.containsKey(id) || saved.containsKey(id)) {
            release.accept(clip);
            return;
        }
        remove(id);
        offers.put(id, new Offer<>(clip, name, now + LIFETIME_MS));
        if (offers.size() > CAPACITY) remove(offers.firstEntry().getKey());
    }

    private void remove(String id) {
        var removed = offers.remove(id);
        if (removed != null && !writing.containsKey(id)) release.accept(removed.clip());
    }

    public boolean isEmpty() { return offers.isEmpty(); }

    public void expire(long now, boolean disabled) {
        while (!offers.isEmpty()) {
            var oldest = offers.firstEntry();
            if (!disabled && oldest.getValue().expiresAt() > now) break;
            remove(oldest.getKey());
        }
    }

    public State state(String id) {
        if (writing.containsKey(id)) return State.SAVING;
        if (saved.containsKey(id)) return State.SAVED;
        return offers.containsKey(id) ? State.AVAILABLE : State.UNAVAILABLE;
    }

    public Offer<T> available(String id) {
        return writing.containsKey(id) ? null : offers.get(id);
    }

    public Offer<T> begin(String id) {
        var offer = available(id);
        if (offer != null) writing.put(id, offer);
        return offer;
    }

    /** Called on the client thread after the worker has finished using the footage. */
    public void finish(String id, boolean success) {
        var offer = writing.remove(id);
        if (offer == null) return;
        if (success) {
            offers.remove(id);
            saved.put(id, true);
            if (saved.size() > 16) saved.pollFirstEntry();
        } else if (!offers.containsKey(id)) {
            release.accept(offer.clip());
        }
    }
}
