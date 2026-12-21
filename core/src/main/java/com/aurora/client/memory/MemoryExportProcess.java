package com.aurora.client.memory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/** One cancellation scope for all encoder passes, including processes started during shutdown. */
final class MemoryExportProcess {
    private record Copy(long bytes, Path output) {
        long remaining() throws IOException {
            try { return Math.max(0, bytes - Files.size(output)); }
            catch (NoSuchFileException pending) { return bytes; }
        }
    }

    private volatile Copy copy;
    private volatile Process active;
    private volatile boolean stopped;

    long remaining() throws IOException {
        var pending = copy;
        return pending == null ? 0 : pending.remaining();
    }

    void reserve(long bytes, Path output) throws IOException {
        if (stopped || !MemoryStorage.hasRoom(Files.getFileStore(output.getParent()).getUsableSpace(), bytes))
            throw new IOException("Insufficient space or export stopped");
        copy = new Copy(bytes, output);
    }

    Process start(ProcessBuilder command) throws IOException {
        if (stopped) throw new IOException("Export stopped");
        Process child = command.start();
        active = child;
        if (stopped) {
            child.destroyForcibly();
            throw new IOException("Export stopped");
        }
        return child;
    }

    void stop() {
        stopped = true;
        Process child = active;
        if (child != null && child.isAlive()) child.destroyForcibly();
    }

    boolean stopped() { return stopped; }
}
