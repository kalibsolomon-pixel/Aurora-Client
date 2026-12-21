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
    private WatchService watcher;
    private Path root;
    private long total, expires;

    synchronized long bytes(Path dir, long limit) throws IOException {
        try {
            if (watcher != null && root.equals(dir) && System.nanoTime() - expires < 0 && drain())
                return total;
            close();
            root = dir;
            watcher = dir.getFileSystem().newWatchService();
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) throws IOException {
                    path.register(watcher, ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY);
                    return FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()) update(path, attrs.size());
                    return total >= limit ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
                }
            });
            long bytes = total;
            if (bytes >= limit) close(); // incomplete scan
            else expires = System.nanoTime() + 30_000_000_000L;
            return bytes;
        } catch (IOException | RuntimeException unavailable) {
            close();
            // No watch support or an exhausted OS watch limit. Keep the exact scan available.
            return MemoryStorage.measure(dir, limit, 0).total();
        }
    }

    private boolean drain() throws IOException {
        for (WatchKey key; (key = watcher.poll()) != null;) {
            for (var event : key.pollEvents()) {
                if (event.kind() == OVERFLOW) return false;
                Path file = ((Path) key.watchable()).resolve((Path) event.context());
                try {
                    var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!attrs.isRegularFile()) return false;
                    update(file, attrs.size());
                } catch (NoSuchFileException gone) {
                    Long old = sizes.remove(file);
                    if (old == null) return false;
                    total -= old;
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
        sizes.clear();
        total = 0;
    }
}
