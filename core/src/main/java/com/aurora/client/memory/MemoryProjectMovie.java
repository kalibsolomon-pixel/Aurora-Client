package com.aurora.client.memory;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Assemble independently rendered shots without mixing replay worlds or re-encoding video. */
final class MemoryProjectMovie {
    private final Path directory;
    private final String stem = "Reel-" + UUID.randomUUID();
    private final int count;
    private final List<Path> finished = new ArrayList<>();
    private record Shape(int width, int height, int fps, boolean audio) {}
    private Shape shape;

    MemoryProjectMovie(Path directory, int count) {
        this.directory = directory;
        this.count = count;
    }

    Path part(int index) { return directory.resolve(stem + "-" + (index + 1) + ".mp4"); }

    // Called on the export writer after the segment has been finalized and muxed.
    boolean add(int index, Path file, int width, int height, int fps, boolean audio, Path ffmpeg) throws IOException {
        var current = new Shape(width, height, fps, audio);
        if (index != finished.size() || !file.equals(part(index)) || shape != null && !shape.equals(current))
            throw new IOException("Reel output settings changed");
        shape = current;
        finished.add(file);
        if (finished.size() < count) return false;
        if (count == 1) return true;

        var movie = new MemoryExportFiles(directory.resolve(stem + ".mp4"), MemoryExportPlan.Format.MP4);
        movie.prepare();
        Path list = directory.resolve(stem + ".ffconcat");
        boolean created = false;
        try {
            StringBuilder lines = new StringBuilder("ffconcat version 1.0\n");
            for (Path path : finished) {
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing shot");
                lines.append("file ").append(path.getFileName()).append('\n');
            }
            Files.writeString(list, lines, StandardOpenOption.CREATE_NEW);
            created = true;
            Process process = new ProcessBuilder(ffmpeg.toString(), "-nostdin", "-n", "-f", "concat", "-safe", "1",
                    "-i", list.toString(), "-c", "copy", "-movflags", "+faststart", movie.output.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            var guard = MemoryStorage.monitor(directory, () -> null, process::destroyForcibly);
            try {
                if (!process.waitFor(10, TimeUnit.MINUTES) || process.exitValue() != 0)
                    throw new IOException("Could not join the reel");
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Reel interrupted", stopped);
            } finally {
                guard.cancel(false);
                if (process.isAlive()) process.destroyForcibly();
            }
            movie.publish();
        } finally {
            if (created) Files.deleteIfExists(list);
            movie.cleanup();
        }
        // On interruption, keep every completed shot. Only remove parts after publication.
        for (Path path : finished) {
            try { Files.deleteIfExists(path); } catch (IOException ignored) {}
        }
        return true;
    }
}
