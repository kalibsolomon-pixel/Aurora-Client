package com.aurora.client.diagnostics;

import com.aurora.client.config.AtomicJsonWriter;
import com.google.gson.Gson;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/** Oldest-first ring of completed diagnostics runs. Reads and writes happen off the client thread. */
public final class DiagnosticsHistory {
    public static final int CAPACITY = 5;
    private static final int SCHEMA_VERSION = 1;
    private static final long MAX_FILE_SIZE = 256 * 1024;
    private static final Gson GSON = new Gson();

    private record FileData(int version, List<DiagnosticsSnapshot> runs) {}

    private final Path path;
    private final AtomicJsonWriter writer = new AtomicJsonWriter("Aurora-DiagnosticsHistory");
    private CompletableFuture<Void> pending = CompletableFuture.completedFuture(null);
    // Accessed only in operations sequenced by pending.
    private List<DiagnosticsSnapshot> runs;
    private boolean writable = true;

    public DiagnosticsHistory(Path path) {
        this.path = path.toAbsolutePath().normalize();
    }

    /** Records the run and returns its comparison with the preceding run, if any. */
    public CompletableFuture<Optional<DiagnosticsDiff>> record(DiagnosticsSnapshot snapshot) {
        return enqueue(() -> {
            List<DiagnosticsSnapshot> history = load();
            Optional<DiagnosticsDiff> comparison = history.isEmpty() ? Optional.empty()
                    : Optional.of(DiagnosticsDiff.between(history.getLast(), snapshot));
            history.add(snapshot);
            if (history.size() > CAPACITY) history.removeFirst();
            if (writable) writer.submit(path, GSON.toJson(new FileData(SCHEMA_VERSION, history)));
            return comparison;
        });
    }

    public CompletableFuture<Optional<DiagnosticsDiff>> latestComparison() {
        return enqueue(() -> {
            List<DiagnosticsSnapshot> history = load();
            int count = history.size();
            return count < 2 ? Optional.empty()
                    : Optional.of(DiagnosticsDiff.between(history.get(count - 2), history.getLast()));
        });
    }

    private synchronized <T> CompletableFuture<T> enqueue(Supplier<T> operation) {
        var result = pending.thenApplyAsync(ignored -> operation.get());
        pending = result.handle((value, error) -> null);
        return result;
    }

    private List<DiagnosticsSnapshot> load() {
        if (runs != null) return runs;
        runs = new ArrayList<>(CAPACITY);
        try {
            if (!Files.exists(path)) return runs;
            if (Files.size(path) > MAX_FILE_SIZE) throw new IOException("history file is too large");
            var data = GSON.fromJson(Files.readString(path), FileData.class);
            if (data == null || data.version() <= 0) throw new IOException("missing history version");
            if (data.version() != SCHEMA_VERSION) {
                writable = false;
                throw new IOException("unsupported history version " + data.version());
            }
            var saved = List.copyOf(data.runs());
            runs.addAll(saved.subList(Math.max(0, saved.size() - CAPACITY), saved.size()));
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger("Aurora").warn("Could not load diagnostics history: {}", e.getMessage());
        }
        return runs;
    }

    /** Waits for already queued work at shutdown. */
    public boolean flush(long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        CompletableFuture<Void> queued;
        synchronized (this) { queued = pending; }
        try {
            queued.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException e) {
            return false;
        }
        return writer.flush(Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
    }
}
