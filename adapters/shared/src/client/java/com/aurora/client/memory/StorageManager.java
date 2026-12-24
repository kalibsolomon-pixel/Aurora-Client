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
    public static void settings() {
        var mc = Minecraft.getInstance();
        var group = com.aurora.client.screen.FeatureRegistry.settingsPages().stream()
                .flatMap(page -> page.entries().stream())
                .filter(entry -> entry.id.equals("settings_page.memory_storage")).findFirst().orElseThrow();
        scan();
        com.aurora.client.adapter.NativeUi.setScreen(mc, new com.aurora.client.screen.FeatureDetailScreen(
                com.aurora.client.adapter.NativeUi.screen(mc), group));
    }

    public static void openTrash() {
        var mc = Minecraft.getInstance();
        com.aurora.client.adapter.NativeUi.setScreen(mc,
                new MemoryLibraryScreen(com.aurora.client.adapter.NativeUi.screen(mc)).trash());
    }

    public static void open() {
        MemoryClips.openFolder(com.aurora.client.adapter.NativeUi.screen(Minecraft.getInstance()),
                MemoryClips.directory(), () -> status = "Could not open folder");
    }

    public static void scan() {
        if (busy) return;
        busy = true;
        status = "Checking storage";
        var dir = MemoryClips.directory();
        CompletableFuture.supplyAsync(() -> {
            try { return MemoryStorage.inspect(dir); }
            catch (IOException e) { throw new java.util.concurrent.CompletionException(e); }
        }, MemoryRecorder.IO_WORKER).whenCompleteAsync((result, error) -> {
            busy = false;
            usage = result;
            status = error != null ? "Check file names and permissions"
                    : usage.trash() > 0 ? "Review Trash in Memory Library"
                    : usage.exports() > usage.clips() ? "Review large exports" : "Review clips in Memory Library";
        }, Minecraft.getInstance()::execute);
    }
}
