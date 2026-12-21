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
        return measure(dir, Long.MAX_VALUE, Files.getFileStore(dir).getUsableSpace());
    }

    static Usage measure(Path dir, long limit, long free) throws IOException {
        Path trash = dir.resolve(TRASH), exports = dir.resolve("exports");
        class Counter extends java.nio.file.SimpleFileVisitor<Path> {
            long clips, pending, exported, deleted;

            @Override public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) {
                if (attrs.isRegularFile()) {
                    if (file.startsWith(trash)) deleted += attrs.size();
                    else if (file.startsWith(exports)) exported += attrs.size();
                    else if (file.toString().endsWith(MemoryRecordingFile.EXTENSION)) pending += attrs.size();
                    else clips += attrs.size();
                }
                return clips + pending + exported + deleted >= limit
                        ? java.nio.file.FileVisitResult.TERMINATE : java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException e) throws IOException {
                if (e instanceof java.nio.file.NoSuchFileException) return java.nio.file.FileVisitResult.CONTINUE;
                throw e;
            }
        }
        Counter sizes = new Counter();
        Files.walkFileTree(dir, sizes);
        return new Usage(sizes.clips, sizes.pending, sizes.exported, sizes.deleted, free);
    }

    private static final MemoryUsageIndex INDEX = new MemoryUsageIndex();

    public static void closeIndex() { INDEX.close(); }

    /** A start threshold, never a reason to discard an in-flight save. Skip the walk without a budget. */
    public static boolean canStart(Path dir, int limitGiB) throws IOException {
        Files.createDirectories(dir);
        long free = Files.getFileStore(dir).getUsableSpace();
        if (free <= RESERVE) return false;
        if (limitGiB <= 0) return true;
        long limit = (long) limitGiB << 30;
        return INDEX.bytes(dir, limit) < limit;
    }

    static boolean hasRoom(long free, long pending) {
        return free > RESERVE && free - RESERVE > pending;
    }

    private static final java.util.concurrent.ScheduledExecutorService MONITOR =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon().name("Aurora-Memory-Reserve").factory());

    /** Sample on a separate worker. Finishing a recording temporarily needs a second copy. */
    public static java.util.concurrent.ScheduledFuture<?> monitor(Path dir,
            java.util.function.Supplier<Path> pending, Runnable lowSpace) {
        return monitorSpace(dir, () -> {
            Path file = pending.get();
            return file == null ? 0 : Files.size(file);
        }, lowSpace);
    }

    @FunctionalInterface interface PendingBytes { long remaining() throws IOException; }

    static java.util.concurrent.ScheduledFuture<?> monitorSpace(Path dir, PendingBytes pending, Runnable lowSpace) {
        return MONITOR.scheduleWithFixedDelay(() -> {
            try {
                if (hasRoom(Files.getFileStore(dir).getUsableSpace(), pending.remaining())) return;
            } catch (IOException | RuntimeException unavailable) {
                // Losing access to the volume should stop new writes too.
            }
            lowSpace.run();
        }, 1, 1, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static final java.util.concurrent.atomic.AtomicLong lastDeletion = new java.util.concurrent.atomic.AtomicLong();

    public static Path trash(Path file) throws IOException {
        Path root = file.getParent().resolve(TRASH);
        if (Files.isSymbolicLink(root) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid clip location");
        Files.createDirectories(root);
        long stamp = lastDeletion.updateAndGet(t -> Math.max(t + 1, System.currentTimeMillis()));
        Path folder = Files.createDirectory(root.resolve(stamp + "-" + UUID.randomUUID()));
        try { return MemoryLibrary.moveClip(file, folder.resolve(file.getFileName())); }
        catch (IOException failure) {
            try { Files.delete(folder); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public static java.util.List<Path> deleted(Path dir) throws IOException {
        Path root = dir.resolve(TRASH);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return java.util.List.of();
        try (var paths = Files.walk(root, 2)) {
            return paths.filter(p -> p.getNameCount() == root.getNameCount() + 2)
                    .filter(p -> p.getFileName().toString().endsWith(MemoryClipFile.EXTENSION))
                    .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .sorted(Comparator.reverseOrder()).toList();
        } catch (java.io.UncheckedIOException e) { throw e.getCause(); }
    }

    public static Path restoreLatest(Path dir) throws IOException {
        var clips = deleted(dir);
        return clips.isEmpty() ? null : restore(dir, clips.getFirst(), "");
    }

    public static Path restore(Path dir, Path clip, String name) throws IOException {
        Path root = dir.resolve(TRASH);
        if (!root.equals(clip.getParent() == null ? null : clip.getParent().getParent())
                || !clip.equals(clip.normalize()) || Files.isSymbolicLink(root)
                || Files.isSymbolicLink(clip.getParent()) || !Files.isRegularFile(clip, LinkOption.NOFOLLOW_LINKS)
                || !clip.getFileName().toString().endsWith(MemoryClipFile.EXTENSION))
            throw new IOException("Invalid deleted clip");
        String target = clip.getFileName().toString();
        if (!name.isBlank()) {
            if (MemoryLibrary.nameProblem(name.strip()) != null) throw new IOException("Invalid clip name");
            target = name.strip() + MemoryClipFile.EXTENSION;
        }
        Path restored = MemoryLibrary.moveClip(clip, dir.resolve(target));
        try { Files.delete(clip.getParent()); } catch (IOException ignored) {}
        return restored;
    }
}
