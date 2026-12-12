package com.aurora.client.modrinth;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Client-thread search and cache. Only the latest request can publish results or errors. */
public final class PackSearch {
    @FunctionalInterface
    public interface Source {
        CompletableFuture<List<ModrinthProject>> fetch(String query, String category);
    }

    public record Result(List<ModrinthProject> projects, boolean failed) {}
    private record Key(String query, String category) {}

    private final Source source;
    private final LinkedHashMap<Key, List<ModrinthProject>> cache = new LinkedHashMap<>(32, 0.75f, true);
    private Key key;
    private CompletableFuture<List<ModrinthProject>> active;

    public PackSearch(Source source) {
        this.source = source;
    }

    public void submit(String query, String category) {
        key = new Key(query.trim(), category);
        var cached = cache.get(key);
        active = cached != null ? CompletableFuture.completedFuture(cached) : source.fetch(key.query(), category);
    }

    /** Consume a finished request once. Calling this immediately after submit also serves cache hits. */
    public Result poll() {
        var request = active;
        if (request == null || !request.isDone()) return null;
        active = null;
        try {
            var response = request.getNow(null);
            List<ModrinthProject> projects = response == null ? List.of() : List.copyOf(response);
            cache.put(key, projects);
            if (cache.size() > 32) cache.pollFirstEntry();
            return new Result(projects, false);
        } catch (CancellationException | CompletionException failure) {
            return new Result(List.of(), true);
        }
    }
}
