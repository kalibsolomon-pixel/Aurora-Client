package com.aurora.client.memory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * One viewer's edits file. File access stays on the ordered Memory worker. Only immutable edits
 * cross the queue, and a slow old write cannot acknowledge a newer change.
 */
public final class MemoryEditStore {
    static final int MAX_BYTES = 16 * 1024 * 1024;

    public enum Status { CLEAN, DAMAGED, UNREADABLE, SAVING, SAVED, BACKED_UP, CONFLICT, FAILED }
    public record Opened(MemoryEdits edits, MemoryEditStore store) {}

    private final Path file;
    private byte[] expected;
    private boolean damaged, backedUp;
    private volatile Status status = Status.CLEAN;
    private long revision;
    private String pending;

    private MemoryEditStore(Path clip) {
        file = MemoryEdits.pathFor(clip);
    }

    public Status status() { return status; }

    static Opened detached(Path clip, String snapshot) {
        return new Opened(MemoryEdits.parse(snapshot), new MemoryEditStore(clip));
    }

    public static Opened open(Path clip) {
        var store = new MemoryEditStore(clip);
        try {
            store.expected = read(store.file);
            if (store.expected != null) {
                var json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(store.expected));
                return new Opened(MemoryEdits.parse(json.toString()), store);
            }
        } catch (IOException | RuntimeException e) {
            store.damaged = store.expected != null;
            store.status = store.damaged ? Status.DAMAGED : Status.UNREADABLE;
        }
        return new Opened(new MemoryEdits(), store);
    }

    private static byte[] read(Path file) throws IOException {
        try {
            var attrs = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile() || attrs.size() > MAX_BYTES) throw new IOException("Unsupported edits file");
            try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) throw new IOException("Edits file too large");
                return bytes;
            }
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    static byte[] encode(String json) throws IOException {
        if (json == null) return null;
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("Edits file too large");
        return bytes;
    }

    public void save(String snapshot, Executor worker, Consumer<Exception> failure) {
        enqueue(snapshot, worker, failure, false);
    }

    /** The player explicitly chose to preserve the disk copy and publish the viewer's edits. */
    public void saveWithBackup(String snapshot, Executor worker, Consumer<Exception> failure) {
        enqueue(snapshot, worker, failure, true);
    }

    private void enqueue(String snapshot, Executor worker, Consumer<Exception> failure, boolean keepBoth) {
        long request;
        synchronized (this) {
            request = ++revision;
            pending = snapshot;
            status = Status.SAVING;
        }
        worker.execute(() -> {
            // Rapid edits can overtake a queued snapshot. Only the newest needs to hit disk.
            String latest;
            synchronized (this) {
                if (request != revision) return;
                latest = pending;
                pending = null;
            }
            Status result;
            Exception problem = null;
            try {
                result = persist(latest, keepBoth);
            } catch (IOException | RuntimeException e) {
                result = Status.FAILED;
                problem = e;
            }
            synchronized (this) {
                if (request != revision) return;
                status = result;
            }
            if (problem != null) failure.accept(problem);
        });
    }

    private Status persist(String snapshot, boolean keepBoth) throws IOException {
        byte[] bytes = encode(snapshot);
        byte[] current = read(file);
        boolean changed = !Arrays.equals(expected, current);
        if (changed && !keepBoth) return Status.CONFLICT;
        if (current != null && (changed || damaged)) {
            // Preserve the original bytes even when they are not valid UTF-8. Never replace a backup.
            String name = file.getFileName().toString();
            Path backup = Files.createTempFile(file.getParent(), name.length() < 64 ? name + "." : "memory-edits-", ".bak");
            try {
                Files.write(backup, current, LinkOption.NOFOLLOW_LINKS);
            } catch (IOException ex) {
                Files.deleteIfExists(backup);
                throw ex;
            }
            backedUp = true;
            if (!Arrays.equals(current, read(file))) return Status.CONFLICT;
        }
        expected = current;
        damaged = false;
        if (!Arrays.equals(bytes, current)) MemoryEdits.write(file, bytes);
        expected = bytes;
        return backedUp ? Status.BACKED_UP : Status.SAVED;
    }
}
