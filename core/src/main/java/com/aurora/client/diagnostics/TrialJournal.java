package com.aurora.client.diagnostics;

import com.aurora.client.config.AtomicJsonWriter;
import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/** Persist intent before changing vanilla options, which can be saved by unrelated screens. */
public final class TrialJournal {
    private final Path path;
    private final AtomicJsonWriter writer = new AtomicJsonWriter("Aurora-Trial");
    private static final Gson JSON = new Gson();

    public record Entry(HardwareAdvice.Adjustment adjustment, int original, int temporary) {
        public boolean matches(int current) {
            return current == temporary && original != temporary && original > 0 && temporary > 0;
        }
    }

    public TrialJournal(Path path) { this.path = path; }
    public CompletableFuture<Boolean> arm(Entry entry) { return writer.submitWithResult(path, JSON.toJson(entry)); }
    public void clear() { writer.delete(path); }
    public boolean flush() { return writer.flush(3000); }

    public Entry read() {
        try {
            var entry = JSON.fromJson(Files.readString(path), Entry.class);
            if (entry != null && entry.adjustment != null && entry.adjustment != HardwareAdvice.Adjustment.NONE)
                return entry;
        } catch (IOException | RuntimeException ignored) {}
        return null;
    }
}
