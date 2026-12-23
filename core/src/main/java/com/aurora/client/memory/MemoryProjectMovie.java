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
    private final Path destination;
    private final List<Integer> frames = new ArrayList<>();
    record Shape(int width, int height, int fps, boolean audio,
                 MemoryFfmpegPlan.VideoEncoder encoder, MemoryExportPlan.Quality quality) {}
    private Shape shape;

    /** Every shot is made with these, so later changes in the export window cannot split a reel. */
    final MemoryExportSettings settings;

    MemoryProjectMovie(Path directory, int count, String name) {
        this(directory, count, name, new MemoryExportSettings(MemoryExportPlan.Format.MP4, MemoryVideoCodec.H264, "",
                MemoryExportPlan.Quality.HIGH, 0, MemoryExportPlan.Resolution.WINDOW, 0, 0, 60, 1, false, false,
                true, true, true, 100, MemoryAudioCodec.AAC, 192, false));
    }

    MemoryProjectMovie(Path directory, int count, String name, MemoryExportSettings settings) {
        this.settings = settings.forReel();
        this.directory = directory;
        this.count = count;
        String safe = name.replaceAll("[^\\p{L}\\p{N} _-]", "_").strip();
        var stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss"));
        destination = directory.resolve("Reel " + safe + " " + stamp + ".mp4");
    }

    Path part(int index) {
        return count == 1 ? destination : directory.resolve(stem + "-" + (index + 1) + ".mp4");
    }

    // Called on the export writer after the segment has been finalized and muxed.
    boolean add(int index, Path file, Shape current, int captured, Path ffmpeg,
                MemoryExportProcess encoder) throws IOException {
        if (index != finished.size() || (count > 1 && !file.equals(part(index)))
                || captured <= 0 || shape != null && !shape.equals(current))
            throw new IOException("Reel output settings changed");
        shape = current;
        finished.add(file);
        frames.add(captured);
        if (finished.size() < count) return false;
        if (count == 1) return true;

        var movie = new MemoryExportFiles(destination, MemoryExportPlan.Format.MP4);
        movie.prepare();
        Path list = directory.resolve(stem + ".ffconcat");
        Path log = movie.output.resolveSibling("join.log");
        boolean created = false;
        try {
            StringBuilder lines = new StringBuilder("ffconcat version 1.0\n");
            long bytes = 0;
            for (int i = 0; i < finished.size(); i++) {
                Path path = finished.get(i);
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing shot");
                bytes = Math.addExact(bytes, Files.size(path));
                // Align the next shot to video time. AAC padding is not part of the timeline.
                lines.append("file ").append(path.getFileName()).append('\n')
                        .append("duration ").append(frames.get(i) / (double) shape.fps()).append('\n');
            }
            encoder.reserve(bytes, movie.output);
            Files.writeString(list, lines, StandardOpenOption.CREATE_NEW);
            created = true;
            var guard = MemoryStorage.monitorSpace(directory, encoder::remaining, encoder::stop);
            try {
                var command = new ArrayList<>(List.of(ffmpeg.toString(), "-nostdin", "-n",
                        "-loglevel", "error", "-copyts", "-f", "concat", "-safe", "1", "-i", list.toString(), "-c:v", "copy"));
                if (shape.audio()) {
                    // Each AAC stream has its own encoder delay. Reconcile overlapping
                    // samples at each splice and encode one continuous audio track.
                    long samples = Math.round(frames.stream().mapToLong(Integer::longValue).sum()
                            * (double) MemoryExportAudioPlan.SAMPLE_RATE / shape.fps());
                    command.addAll(List.of("-af", "aresample=async=1:min_hard_comp=0.001:first_pts=0,apad,atrim=end_sample="
                            + samples, "-c:a", "aac", "-b:a", settings.audioKbps() + "k"));
                }
                if (shape.encoder() != null && shape.encoder().codec == MemoryVideoCodec.HEVC) command.addAll(List.of("-tag:v", "hvc1"));
                command.addAll(List.of("-movflags", "+faststart", movie.output.toString()));
                Process process = encoder.start(new ProcessBuilder(command)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(log.toFile()));
                try {
                    if (!process.waitFor(10, TimeUnit.MINUTES)) throw new IOException("Reel join timed out");
                    if (process.exitValue() != 0 || encoder.stopped())
                        throw new IOException("Reel join failed: " + diagnostic(log));
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Reel interrupted", stopped);
                } finally {
                    if (process.isAlive()) process.destroyForcibly().onExit().join();
                }
            } finally {
                guard.cancel(false);
            }
            if (encoder.stopped()) throw new IOException("Reel cancelled");
            movie.publish();
        } finally {
            try {
                Files.deleteIfExists(log);
                if (created) Files.deleteIfExists(list);
            } finally {
                movie.cleanup();
            }
        }
        // On interruption, keep every completed shot. Only remove parts after publication.
        for (Path path : finished) {
            try { Files.deleteIfExists(path); } catch (IOException ignored) {}
        }
        return true;
    }

    private static String diagnostic(Path log) throws IOException {
        try (var in = Files.newInputStream(log)) {
            in.skipNBytes(Math.max(0, Files.size(log) - 2048));
            return new String(in.readNBytes(2048), java.nio.charset.StandardCharsets.UTF_8).strip();
        }
    }
}
