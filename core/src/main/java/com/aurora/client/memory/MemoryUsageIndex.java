package com.aurora.client.memory;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.Map;
import static java.nio.file.StandardWatchEventKinds.*;

/**
 * Lazy budget accounting. Drain file notifications only on a storage worker.
 * Unknown directory changes, lost events and periodic reconciliation rebuild
 * from disk. A budget-free installation never opens a watcher.
 */
final class MemoryUsageIndex implements AutoCloseable {
    private final Map<Path, Long> sizes = new HashMap<>();
    private final java.util.Set<Path> directories = new java.util.HashSet<>();
    private WatchService watcher;
    private int builds;

    synchronized int builds() { return builds; }
    private Path root;
    private long total, expires;

    synchronized long bytes(Path dir, long limit) throws IOException {
        try {
            if (watcher != null && root.equals(dir) && System.nanoTime() - expires < 0 && drain())
                return total;
            close();
            root = dir;
            watcher = dir.getFileSystem().newWatchService();
            builds++;
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) throws IOException {
                    directories.add(path);
                    path.register(watcher, ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY);
                    return FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFileFailed(Path file, IOException error) throws IOException {
                    if (error instanceof NoSuchFileException) return FileVisitResult.CONTINUE;
                    throw error;
                }

                @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()) update(path, attrs.size());
                    return total >= limit ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
                }
            });
            long bytes = total;
            if (bytes >= limit) close(); // incomplete scan
            else {
                expires = System.nanoTime() + 30_000_000_000L;
                int generation = builds;
                java.util.concurrent.CompletableFuture.delayedExecutor(30, java.util.concurrent.TimeUnit.SECONDS)
                        .execute(() -> expire(generation));
            }
            return bytes;
        } catch (IOException | RuntimeException unavailable) {
            close();
            // No watch support or an exhausted OS watch limit. Keep the exact scan available.
            return MemoryStorage.measure(dir, limit, 0).total();
        }
    }

    private synchronized void expire(int generation) {
        if (builds == generation) close();
    }

    private boolean drain() throws IOException {
        for (WatchKey key; (key = watcher.poll()) != null;) {
            for (var event : key.pollEvents()) {
                if (event.kind() == OVERFLOW) return false;
                Path file = ((Path) key.watchable()).resolve((Path) event.context());
                try {
                    var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    // Windows also reports a write to the parent directory.
                    if (attrs.isDirectory() && event.kind() == ENTRY_MODIFY && directories.contains(file)) continue;
                    if (!attrs.isRegularFile() || directories.contains(file)) return false;
                    update(file, attrs.size());
                } catch (NoSuchFileException gone) {
                    Long old = sizes.remove(file);
                    // A create and rename can both be queued before this drain. Only
                    // a watched directory can have unaccounted descendants.
                    if (directories.contains(file)) return false;
                    if (old != null) total -= old;
                }
            }
            if (!key.reset()) return false;
        }
        return true;
    }

    private void update(Path file, long size) {
        Long previous = sizes.put(file, size);
        total += size - (previous == null ? 0 : previous);
    }

    @Override public synchronized void close() {
        if (watcher != null) {
            try { watcher.close(); } catch (IOException ignored) {}
            watcher = null;
        }
        directories.clear();
        sizes.clear();
        total = 0;
    }
}
