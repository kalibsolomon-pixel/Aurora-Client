package com.aurora.client.diagnostics;

import com.aurora.client.config.AtomicJsonWriter;
import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/** Bounded local history. No player, world, coordinates or server identifiers. */
public final class GameplayHistory {
    public record Run(long time, double fps, double low, double p95, int width, int height,
                      int distance, int simulation, int limit, boolean vsync, String spikes) {
        public String comparison(Run before) {
            if (width != before.width || height != before.height) return "Different resolution";
            return String.format(Locale.ROOT, "%+.1f FPS, %+.1f low, %+.2f ms p95",
                    fps - before.fps, low - before.low, p95 - before.p95);
        }

        public String label() {
            return String.format(Locale.ROOT, "%1$tm/%1$td %1$tR  %2$.0f / %3$.0f FPS  %4$.1f ms", time, fps, low, p95);
        }

        public String settings() {
            return width + "x" + height + " | view " + distance + " | sim " + simulation
                    + " | cap " + limit + (vsync ? " | VSync" : "");
        }
    }

    private static final Gson JSON = new Gson();
    private final AtomicJsonWriter writer = new AtomicJsonWriter("Aurora-GameplayHistory");
    private final Path path;
    private volatile List<Run> runs = List.of();
    private CompletableFuture<Void> pending;

    public GameplayHistory(Path path) {
        this.path = path;
        var initial = CompletableFuture.supplyAsync(() -> {
            try {
                if (Files.exists(path) && Files.size(path) <= 65536) {
                    List<Run> all = List.of(JSON.fromJson(Files.readString(path), Run[].class));
                    return List.copyOf(all.subList(0, Math.min(10, all.size())));
                }
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger("Aurora").warn("Cannot read gameplay history", e);
            }
            return List.<Run>of();
        });
        pending = initial.thenAccept(list -> runs = list);
    }

    /** Shutdown only. */
    public synchronized void flush() {
        try {
            pending.get(5, java.util.concurrent.TimeUnit.SECONDS);
            writer.flush(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            org.slf4j.LoggerFactory.getLogger("Aurora").warn("Gameplay history was not confirmed saved", e);
        }
    }

    public List<Run> runs() { return runs; }

    public synchronized CompletableFuture<Void> add(Run run) {
        pending = pending.thenRunAsync(() -> {
            var list = new ArrayList<>(runs);
            list.addFirst(run);
            if (list.size() > 10) list.removeLast();
            runs = List.copyOf(list);
            writer.submitLazy(path, () -> JSON.toJson(list));
        });
        return pending;
    }
}
