package com.aurora.client.memory;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.Minecraft;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;

public final class StorageManager {
    private StorageManager() {}
    private static MemoryStorage.Usage usage;
    private static boolean busy;
    private static java.util.List<java.nio.file.Path> deleted = java.util.List.of();
    private static int selected;
    private static String rename = "";

    public static String selection() {
        if (deleted.isEmpty()) return usage == null ? "Scan to browse" : "Trash is empty";
        String file = deleted.get(selected).getFileName().toString();
        String name = file.substring(0, file.length() - MemoryClipFile.EXTENSION.length());
        return (selected + 1) + "/" + deleted.size() + "  " + MemoryLibrary.displayName(name,
                com.aurora.client.util.StreamerMode.hideOtherNames());
    }

    public static void next() {
        if (busy) return;
        if (deleted.isEmpty()) scan();
        else selected = (selected + 1) % deleted.size();
    }

    public static String rename() { return rename; }
    public static void rename(String name) { rename = name; }

    private record Scan(MemoryStorage.Usage usage, java.util.List<java.nio.file.Path> deleted, String problem) {}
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
        var clip = deleted.isEmpty() ? null : deleted.get(selected);
        String name = rename.strip();
        if (restore && !name.isEmpty() && MemoryLibrary.nameProblem(name) != null) {
            status = MemoryLibrary.nameProblem(name);
            return;
        }
        busy = true;
        status = "Checking storage";
        var dir = MemoryClips.directory();
        CompletableFuture.supplyAsync(() -> {
            try {
                String problem = null;
                if (restore) {
                    try {
                        var target = clip == null ? MemoryStorage.deleted(dir).stream().findFirst().orElse(null) : clip;
                        if (target == null) problem = "Trash is empty";
                        else {
                            var restored = MemoryStorage.restore(dir, target, name);
                            MemoryThumbnails.notifyWritten(restored);
                            MemoryClips.changed();
                        }
                    } catch (java.nio.file.FileAlreadyExistsException conflict) {
                        problem = "Name in use. Enter a new restore name.";
                    } catch (IOException unavailable) {
                        problem = "Check the selected clip and file permissions";
                    }
                }
                return new Scan(MemoryStorage.inspect(dir), MemoryStorage.deleted(dir), problem);
            } catch (IOException e) { throw new java.util.concurrent.CompletionException(e); }
        }, MemoryRecorder.IO_WORKER).whenCompleteAsync((result, error) -> {
            busy = false;
            if (error != null) {
                deleted = java.util.List.of();
                usage = null;
                selected = 0;
                status = "Check file names and permissions";
                return;
            }
            usage = result.usage();
            deleted = result.deleted();
            selected = clip == null ? 0 : Math.max(0, deleted.indexOf(clip));
            if (result.problem() != null) {
                status = result.problem();
                return;
            }
            if (restore && rename.strip().equals(name)) rename = "";
            status = restore ? "Clip restored" : usage.trash() > 0 ? "Choose a deleted clip to restore"
                    : usage.exports() > usage.clips() ? "Review large exports" : "Review clips in the library";
        }, Minecraft.getInstance()::execute);
    }
}
