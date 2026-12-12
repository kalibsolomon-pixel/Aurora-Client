package com.aurora.client.memory;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Private output for a single export. Constructing the paths needs no disk access, so the sound
 * engine can prepare on the client thread. The export writer owns all filesystem operations.
 */
final class MemoryExportFiles {
    private final Path destination, work;
    private final MemoryExportPlan.Format format;
    private boolean owned;
    final Path output;

    MemoryExportFiles(Path destination, MemoryExportPlan.Format format) {
        this.destination = destination;
        this.format = format;
        work = destination.resolveSibling(".memory-" + UUID.randomUUID());
        output = work.resolve("export" + format.extension);
    }

    void prepare() throws IOException {
        Files.createDirectories(work.getParent());
        Files.createDirectory(work);
        owned = true;
        if (format == MemoryExportPlan.Format.PNG) Files.createDirectory(output);
    }

    boolean ownsWork() { return owned; }

    /** Move a finished file or the whole frame sequence. Never merge with an earlier export. */
    Path publish() throws IOException {
        if (!owned) throw new IllegalStateException("No export in progress");
        String name = destination.getFileName().toString();
        String stem = name.substring(0, name.length() - format.extension.length());
        for (int n = 1; ; n++) {
            Path target = n == 1 ? destination : destination.resolveSibling(stem + " (" + n + ")" + format.extension);
            try {
                // No REPLACE_EXISTING. ATOMIC_MOVE can overwrite a target on some file systems.
                return Files.move(output, target);
            } catch (FileAlreadyExistsException | DirectoryNotEmptyException collision) {
                // Another export already owns this name.
            }
        }
    }

    /** Called after closing the encoder and audio. Never recurse or remove unrelated files. */
    void cleanup() throws IOException {
        if (!owned) return;
        if (format == MemoryExportPlan.Format.PNG && Files.isDirectory(output, LinkOption.NOFOLLOW_LINKS)) {
            try (var frames = Files.newDirectoryStream(output, "frame_*.png")) {
                for (Path frame : frames) Files.deleteIfExists(frame);
            }
        }
        Files.deleteIfExists(output);
        Files.deleteIfExists(work);
        owned = false;
    }
}
