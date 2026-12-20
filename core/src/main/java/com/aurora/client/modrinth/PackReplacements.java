package com.aurora.client.modrinth;

import com.aurora.client.config.AtomicJsonWriter;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Resolve old pack names on selection, including profiles restored from a backup. */
public final class PackReplacements {
    private static final Gson JSON = new Gson();
    private static final AtomicJsonWriter WRITER = new AtomicJsonWriter("Aurora-PackReplacements");
    private final Path directory;
    private volatile Map<String, String> replacements;

    private PackReplacements(Path directory, Map<String, String> replacements) {
        this.directory = directory;
        this.replacements = replacements;
    }

    private static Path index(Path directory) { return directory.resolve("replacements.json"); }

    public static PackReplacements load(Path directory) {
        Path file = index(directory);
        try {
            if (Files.notExists(file)) return new PackReplacements(directory, Map.of());
            var names = JSON.fromJson(Files.readString(file), new TypeToken<Map<String, String>>() {});
            return new PackReplacements(directory, Map.copyOf(names));
        } catch (IOException | RuntimeException error) {
            LoggerFactory.getLogger("Aurora").warn("Could not read pack replacements", error);
            // Keep the existing file and original ZIPs until the index is readable.
            return new PackReplacements(directory, null);
        }
    }

    /** Called on the pack I/O worker only, after a successful reload and fingerprint checks. */
    void archive(PackUpdate update) throws IOException {
        if (replacements == null) throw new IOException("Pack replacement history unavailable");
        Path target = directory.resolve(update.before() + ".zip");
        if (Files.exists(target)) throw new java.nio.file.FileAlreadyExistsException(target.toString());
        var next = new HashMap<>(replacements);
        next.put(update.previousId(), update.nextId());
        // Make the mapping durable first. An original that still exists always takes precedence.
        if (!WRITER.submitWithResult(index(directory), JSON.toJson(next)).join())
            throw new IOException("Could not save pack replacements");
        replacements = Map.copyOf(next);
        Files.move(update.original(), target);
    }

    public List<String> resolve(List<String> saved, Collection<String> available) {
        var history = replacements;
        if (history == null || history.isEmpty() || available.containsAll(saved)) return saved;
        return saved.stream().map(id -> {
            String candidate = id;
            // Bound traversal even if an update reuses a previous filename.
            for (int i = 0; i <= history.size() && candidate != null; i++) {
                if (available.contains(candidate)) return candidate;
                candidate = history.get(candidate);
            }
            return id;
        }).distinct().toList();
    }
}
