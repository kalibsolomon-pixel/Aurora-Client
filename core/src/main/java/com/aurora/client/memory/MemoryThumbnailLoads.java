package com.aurora.client.memory;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Admission and invalidation for thumbnail work, from dispatch through upload. Caller holds the decode lock. */
final class MemoryThumbnailLoads {
    static final class Request {
        final Path file;
        private boolean invalidated;

        private Request(Path file) { this.file = file; }
    }

    private final int limit;
    private final Map<Path, Request> pending = new HashMap<>();
    private final Set<Path> missing = new HashSet<>();

    MemoryThumbnailLoads(int limit) { this.limit = limit; }

    Request begin(Path file) {
        if (pending.size() >= limit || pending.containsKey(file) || missing.contains(file)) return null;
        var request = new Request(file);
        pending.put(file, request);
        return request;
    }

    /** Closing and reopening a screen can start a different request for the same path. */
    boolean current(Request request) {
        return pending.get(request.file) == request;
    }

    /** Keep stale requests in the budget until their worker or upload releases them. */
    void invalidate(Path file) {
        missing.remove(file);
        var request = pending.get(file);
        if (request != null) request.invalidated = true;
    }

    /** A stale decode may neither populate the texture cache nor suppress a retry as missing. */
    boolean finish(Request request, boolean decoded) {
        if (!pending.remove(request.file, request) || request.invalidated) return false;
        if (!decoded) missing.add(request.file);
        return decoded;
    }

    void clear() {
        pending.clear();
        missing.clear();
    }
}
