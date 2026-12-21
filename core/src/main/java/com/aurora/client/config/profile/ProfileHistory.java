package com.aurora.client.config.profile;

import com.aurora.client.config.AtomicJsonWriter;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/** Local activation checkpoints. All history operations run in order off the client thread. */
final class ProfileHistory {
    private static final Gson JSON = new Gson();
    private static final int PER_PROFILE = 8;
    private static final int LIMIT = 32;
    record Entry(String name, long time, Map<String, JsonElement> fields, List<String> packs,
                 Map<String, String> controls) {
        Entry renamed(String target) { return new Entry(target, time, fields, packs, controls); }
    }

    private final Executor executor;
    private final AtomicJsonWriter writer = new AtomicJsonWriter("Aurora-ProfileHistory");
    private final List<Entry> entries = new ArrayList<>();
    private volatile CompletableFuture<?> pending = CompletableFuture.completedFuture(null);
    private Path path;

    ProfileHistory(Executor executor) { this.executor = executor; }

    void load(Path file) {
        submit(() -> {
            entries.clear();
            path = null;
            String queued = writer.latest(file);
            if (queued != null || Files.exists(file)) {
                try {
                    var saved = JSON.fromJson(queued == null ? Files.readString(file) : queued, Entry[].class);
                    for (Entry entry : saved) {
                        if (entry != null && entry.name != null && entry.fields != null) entries.add(entry);
                        if (entries.size() == LIMIT) break;
                    }
                } catch (Exception e) {
                    LoggerFactory.getLogger("Aurora").warn("Profile history unavailable. Preserving the file.", e);
                    entries.clear();
                    return;
                }
            }
            path = file;
        });
    }

    void remember(Profile p) { remember(p, false, System.currentTimeMillis()); }

    /** The profile writer waits for this independent comparison before replacing the backup. */
    CompletableFuture<Boolean> compareSnapshot(Path backup, String queued, Profile primary, String json,
                                               java.util.function.Function<String, Profile> parse) {
        var comparison = CompletableFuture.supplyAsync(() -> {
            try {
                String previous = queued == null ? Files.readString(backup) : queued;
                if (previous.equals(json)) return false;
                if (previous == AtomicJsonWriter.DELETED) return true;
                Profile prior = parse.apply(previous);
                if (!prior.fields.equals(primary.fields) || !java.util.Objects.equals(prior.packs, primary.packs)
                        || !java.util.Objects.equals(prior.controls, primary.controls)) {
                    long time = queued == null ? Files.getLastModifiedTime(backup).toMillis() : System.currentTimeMillis();
                    add(prior, true, time);
                }
            } catch (java.nio.file.NoSuchFileException | com.google.gson.JsonParseException ignored) {
                // A valid primary can repair a missing or broken backup.
            } catch (java.io.IOException unreadable) {
                throw new java.util.concurrent.CompletionException(unreadable);
            }
            return true;
        }, executor);
        pending = comparison;
        return comparison;
    }

    void checkpoint(Profile p, Runnable fill) {
        long time = System.currentTimeMillis();
        submit(() -> {
            fill.run();
            add(p, false, time);
        });
    }

    private void remember(Profile p, boolean archive, long time) {
        submit(() -> add(p, archive, time));
    }

    static boolean sameSettings(Entry entry, Profile profile) {
        if (!java.util.Objects.equals(entry.packs, profile.packs)
                || !java.util.Objects.equals(entry.controls, profile.controls)) return false;
        for (var field : profile.fields.entrySet()) {
            JsonElement previous = entry.fields.get(field.getKey());
            if (previous == null && field.getValue().isJsonNull()) continue;
            if (!field.getValue().equals(previous)
                    && !JSON.toJson(field.getValue()).equals(JSON.toJson(previous))) return false;
        }
        return entry.fields.entrySet().stream().noneMatch(field ->
                !field.getValue().isJsonNull() && !profile.fields.containsKey(field.getKey()));
    }

    private void add(Profile p, boolean archive, long time) {
        // The incoming JSON belongs to this activation. Live fields were decoded into separate objects.
        var entry = new Entry(p.name, time, p.fields,
                p.packs == null ? null : new ArrayList<>(p.packs),
                p.controls == null ? null : new java.util.LinkedHashMap<>(p.controls));
        if (path == null) return;
        for (var old : entries) {
            if (!entry.name.equals(old.name)) continue;
            // A newer config checkpoint uses Java floats and explicit nulls. Compare their
            // persisted form with parsed numbers and omitted nulls from the profile file.
            if (sameSettings(old, p)) return;
            if (!archive) break;
        }
        int position = 0;
        if (archive) while (position < entries.size() && entries.get(position).time >= time) position++;
        entries.add(position, entry);
        int count = 0;
        for (var iterator = entries.iterator(); iterator.hasNext();) {
            if (entry.name.equals(iterator.next().name) && ++count > PER_PROFILE) iterator.remove();
        }
        if (entries.size() > LIMIT) entries.removeLast();
        save();
    }

    void rename(String from, String to) {
        submit(() -> {
            if (path == null || entries.stream().noneMatch(e -> e.name.equals(from))) return;
            if (to == null) entries.removeIf(e -> e.name.equals(from));
            else entries.replaceAll(e -> e.name.equals(from) ? e.renamed(to) : e);
            save();
        });
    }

    CompletableFuture<List<Entry>> revisions(String name) {
        return CompletableFuture.supplyAsync(() -> entries.stream().filter(e -> e.name.equals(name)).toList(), executor);
    }

    private void save() {
        List<Entry> snapshot = List.copyOf(entries);
        writer.submitLazy(path, () -> JSON.toJson(snapshot));
    }

    private void submit(Runnable action) {
        pending = CompletableFuture.runAsync(action, executor);
    }

    boolean flush(long timeout) {
        try {
            pending.get(timeout, TimeUnit.MILLISECONDS);
            return writer.flush(timeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
