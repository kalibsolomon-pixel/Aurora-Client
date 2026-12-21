package com.aurora.client.screenshot;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.function.Consumer;

/** Slots cover decoding through upload. Ticket identity protects a reopened image from an old worker. */
final class ScreenshotDecodes<T> {
    private static final int THUMBNAILS = 6;
    record Ticket(String key, boolean preview) {}
    private record Ready<T>(Ticket ticket, T value) {}

    private final Consumer<T> dispose;
    private final HashMap<String, Ticket> slots = new HashMap<>();
    private final HashSet<String> failures = new HashSet<>();
    private final ArrayDeque<Ready<T>> ready = new ArrayDeque<>();
    private HashSet<String> requested = new HashSet<>(), previous = new HashSet<>();
    private boolean previewHeld;

    ScreenshotDecodes(Consumer<T> dispose) { this.dispose = dispose; }

    synchronized Ticket request(String key, boolean preview) {
        if (failures.contains(key)) return null;
        if (slots.containsKey(key)) {
            requested.add(key);
            return null;
        }
        if (preview ? previewHeld : slots.size() >= THUMBNAILS + (previewHeld ? 1 : 0)) return null;
        Ticket ticket = new Ticket(key, preview);
        slots.put(key, ticket);
        if (preview) previewHeld = true;
        requested.add(key);
        return ticket;
    }

    private void release(Ticket ticket) {
        slots.remove(ticket.key);
        if (ticket.preview) previewHeld = false;
    }

    synchronized boolean wanted(Ticket ticket) {
        if (slots.get(ticket.key) != ticket) return false;
        if (requested.contains(ticket.key) || previous.contains(ticket.key)) return true;
        release(ticket);
        return false;
    }

    synchronized boolean fail(Ticket ticket) {
        if (!wanted(ticket)) return false;
        release(ticket);
        failures.add(ticket.key);
        return true;
    }

    synchronized boolean failed(String key) { return failures.contains(key); }

    synchronized void complete(Ticket ticket, T value) {
        if (!wanted(ticket)) {
            dispose.accept(value);
            return;
        }
        var item = new Ready<>(ticket, value);
        if (ticket.preview) ready.addFirst(item);
        else ready.addLast(item);
    }

    synchronized void finishFrame() {
        var reusable = previous;
        previous = requested;
        requested = reusable;
        requested.clear();
        for (var entries = ready.iterator(); entries.hasNext();) {
            var item = entries.next();
            if (previous.contains(item.ticket.key)) continue;
            entries.remove();
            release(item.ticket);
            dispose.accept(item.value);
        }
    }

    synchronized T poll() {
        var item = ready.pollFirst();
        if (item == null) return null;
        release(item.ticket);
        return item.value;
    }

    synchronized void invalidate(boolean clearFailures) {
        slots.clear();
        previewHeld = false;
        requested.clear();
        previous.clear();
        if (clearFailures) failures.clear();
        while (!ready.isEmpty()) dispose.accept(ready.removeFirst().value);
    }
}
