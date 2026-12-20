package com.aurora.client.memory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;

/** Disk operations run on storage workers. Never follow links or automatically purge clips. */
public final class MemoryStorage {
    private MemoryStorage() {}
    private static final long RESERVE = 256L << 20;
    private static final String TRASH = ".trash";

    public record Usage(long clips, long recordings, long exports, long trash, long free) {
        public long total() { return clips + recordings + exports + trash; }

        public long allowance(int limitGiB) {
            long available = Math.max(0, free - RESERVE);
            return limitGiB <= 0 ? available : Math.min(available, Math.max(0, ((long) limitGiB << 30) - total()));
        }
    }

    public static Usage inspect(Path dir) throws IOException {
        Files.createDirectories(dir);
        long clips = 0, recordings = 0, exports = 0, trash = 0;
        try (var paths = Files.walk(dir)) {
            var it = paths.iterator();
            while (it.hasNext()) {
                Path file = it.next();
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                long size;
                try { size = Files.size(file); }
                catch (java.nio.file.NoSuchFileException moved) { continue; }
                if (file.startsWith(dir.resolve(TRASH))) trash += size;
                else if (file.startsWith(dir.resolve("exports"))) exports += size;
                else if (file.toString().endsWith(MemoryRecordingFile.EXTENSION)) recordings += size;
                else clips += size;
            }
        }
        return new Usage(clips, recordings, exports, trash, Files.getFileStore(dir).getUsableSpace());
    }

    /** A start threshold, never a reason to discard an in-flight save. Skip the walk without a budget. */
    public static boolean canStart(Path dir, int limitGiB) throws IOException {
        Files.createDirectories(dir);
        if (limitGiB <= 0) return Files.getFileStore(dir).getUsableSpace() > RESERVE;
        return inspect(dir).allowance(limitGiB) > 0;
    }

    public static Path trash(Path file) throws IOException {
        Path root = file.getParent().resolve(TRASH);
        if (Files.isSymbolicLink(root) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid clip location");
        Files.createDirectories(root);
        Path folder = Files.createDirectory(root.resolve(System.currentTimeMillis() + "-" + UUID.randomUUID()));
        return MemoryLibrary.moveClip(file, folder.resolve(file.getFileName()));
    }

    public static Path restoreLatest(Path dir) throws IOException {
        Path root = dir.resolve(TRASH);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var paths = Files.walk(root, 2)) {
            Path clip = paths.filter(p -> p.getNameCount() == root.getNameCount() + 2)
                    .filter(p -> p.getFileName().toString().endsWith(MemoryClipFile.EXTENSION))
                    .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .max(Comparator.naturalOrder()).orElse(null);
            if (clip == null) return null;
            Path restored = MemoryLibrary.moveClip(clip, dir.resolve(clip.getFileName()));
            try { Files.delete(clip.getParent()); } catch (IOException ignored) {}
            return restored;
        }
    }
}
