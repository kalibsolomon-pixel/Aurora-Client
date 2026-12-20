package com.aurora.client.memory;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.Minecraft;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;

public final class StorageManager {
    private StorageManager() {}
    private static MemoryStorage.Usage usage;
    private static boolean busy;
    private static String status = "Scan to see usage";

    public static String summary() {
        if (usage == null) return "Not scanned";
        return MemoryLibrary.formatSize(usage.total()) + " used / " + MemoryLibrary.formatSize(usage.free()) + " free";
    }

    public static String breakdown() {
        if (usage == null) return "Not scanned";
        return MemoryLibrary.formatSize(usage.clips()) + " / " + MemoryLibrary.formatSize(usage.recordings())
                + " / " + MemoryLibrary.formatSize(usage.exports()) + " / " + MemoryLibrary.formatSize(usage.trash());
    }

    public static String budget() {
        int limit = AuroraConfig.get().memoryStorageGiB;
        return limit <= 0 ? "Free space only" : limit + " GiB";
    }

    public static void cycle() {
        var cfg = AuroraConfig.get();
        cfg.memoryStorageGiB = switch (cfg.memoryStorageGiB) {
            case 0 -> 5;
            case 5 -> 10;
            case 10 -> 25;
            case 25 -> 50;
            case 50 -> 100;
            default -> 0;
        };
        AuroraConfig.save();
    }

    public static String status() { return status; }
    public static void scan() { run(false); }
    public static void restore() { run(true); }
    public static void open() {
        MemoryClips.openFolder(com.aurora.client.adapter.NativeUi.screen(Minecraft.getInstance()),
                MemoryClips.directory(), () -> status = "Could not open folder");
    }

    private static void run(boolean restore) {
        if (busy) return;
        busy = true;
        status = "Checking storage";
        var dir = MemoryClips.directory();
        CompletableFuture.supplyAsync(() -> {
            try {
                if (restore) {
                    var restored = MemoryStorage.restoreLatest(dir);
                    if (restored == null) return null;
                    MemoryThumbnails.notifyWritten(restored);
                    MemoryClips.changed();
                }
                return MemoryStorage.inspect(dir);
            } catch (IOException e) { throw new java.util.concurrent.CompletionException(e); }
        }, MemoryRecorder.IO_WORKER).whenCompleteAsync((result, error) -> {
            busy = false;
            if (error != null) {
                status = error.getCause() instanceof java.nio.file.FileAlreadyExistsException
                        ? "Name in use. Rename that clip first." : "Check file names and permissions";
                return;
            }
            if (result == null) { status = "Trash is empty"; return; }
            usage = result;
            status = restore ? "Clip restored" : usage.trash() > 0 ? "Review .trash in the folder"
                    : usage.exports() > usage.clips() ? "Review large exports" : "Review clips in the library";
        }, Minecraft.getInstance()::execute);
    }
}
