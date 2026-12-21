package com.aurora.client.modrinth;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.resourcepack.BackgroundReload;
import com.aurora.client.resourcepack.PackRecovery;
import com.aurora.client.screen.ResourcePackBrowserScreen;
import com.aurora.client.screen.ResourcePackManagerScreen;
import com.aurora.client.config.ConfigDirectory;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Check only on explicit request or once after startup with local consent. */
public final class PackUpdater {
    private PackUpdater() {}
    private static final PackReplacements REPLACEMENTS =
            PackReplacements.load(ConfigDirectory.get().resolve("aurora-pack-backups"));
    private static boolean busy, started, automatic, archiving;

    private static String status = "Not checked";
    private static Batch ready;
    private record Batch(List<PackUpdate> changes, int errors) {}

    public static PackReplacements replacements() { return REPLACEMENTS; }
    public static boolean archiving() { return archiving; }
    public static String status() { return status; }

    public static void check(boolean auto) {
        if (busy || MixinHealth.failed("PackRecoveryMixin")) return;
        busy = true;
        automatic = auto;
        status = "Checking Modrinth";
        var client = Minecraft.getInstance();
        Path root = client.getResourcePackDirectory();
        var selected = java.util.Set.copyOf(client.getResourcePackRepository().getSelectedIds());
        CompletableFuture.supplyAsync(() -> scan(root, selected), ModrinthApi.IO_EXECUTOR)
                .whenCompleteAsync((batch, error) -> {
                    if (error != null) {
                        busy = false;
                        status = "Check failed";
                        AuroraClient.LOGGER.warn("Resource pack update check failed", error);
                    } else ready = batch;
                }, client);
    }

    private static Batch scan(Path root, java.util.Set<String> selected) {
        var changes = new ArrayList<PackUpdate>();
        int errors = 0;
        var fingerprints = new java.util.LinkedHashMap<String, Path>();
        try (var files = Files.list(root)) {
            for (var file : files.toList()) {
                try {
                    String hash = PackUpdate.fingerprint(file);
                    if (!hash.isEmpty()) {
                        if (selected.contains("file/" + file.getFileName())) fingerprints.put(hash, file);
                        else fingerprints.putIfAbsent(hash, file);
                    }
                } catch (IOException | RuntimeException error) {
                    AuroraClient.LOGGER.warn("Could not fingerprint a resource pack", error);
                    errors++;
                }
            }
        } catch (IOException error) { errors++; }

        var entries = List.copyOf(fingerprints.entrySet());
        for (int start = 0; start < entries.size(); start += 50) {
            var group = entries.subList(start, Math.min(entries.size(), start + 50));
            try {
                var updates = ModrinthApi.updates(group.stream().map(java.util.Map.Entry::getKey).toList());
                for (var entry : group) {
                    var newer = updates.get(entry.getKey());
                    if (newer == null) continue;
                    try {
                        var update = PackUpdate.stage(entry.getValue(), entry.getKey(), newer,
                                () -> ModrinthApi.openDownload(newer.downloadUrl));
                        if (update != null) changes.add(update);
                        else errors++;
                    } catch (IOException | RuntimeException failure) {
                        AuroraClient.LOGGER.warn("Could not stage a resource pack", failure);
                        errors++;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                errors++;
                break;
            } catch (IOException | RuntimeException error) {
                AuroraClient.LOGGER.warn("Could not check resource packs", error);
                errors++;
                break;
            }
        }
        return new Batch(changes, errors);
    }

    public static void tick(Minecraft mc) {
        PackRecovery.tick(mc);
        if (started && ready == null) return;
        if (!mc.isGameLoadFinished() || NativeUi.overlay(mc) != null || BackgroundReload.inProgress()
                || PackRecovery.busy() || NativeUi.screen(mc) instanceof ResourcePackManagerScreen
                || NativeUi.screen(mc) instanceof ResourcePackBrowserScreen
                || NativeUi.screen(mc) instanceof net.minecraft.client.gui.screens.packs.PackSelectionScreen) return;
        if (!started) {
            started = true;
            if (AuroraConfig.get().resourcepackAutoUpdate) check(true);
        }
        if (ready == null) return;
        var batch = ready;
        ready = null;
        var changes = batch.changes();
        if (changes.isEmpty()) {
            status = batch.errors() == 0 ? "No updates found" : "Check incomplete";
            busy = false;
            return;
        }
        var repo = mc.getResourcePackRepository();
        var before = List.copyOf(repo.getSelectedIds());
        var after = PackUpdate.substitute(before, changes);
        // A manager opened during the download may already have scanned every new ZIP.
        var known = java.util.Set.copyOf(repo.getAvailableIds());
        if (changes.stream().anyMatch(change -> !known.contains(change.nextId()))) repo.reload();
        var available = java.util.Set.copyOf(repo.getAvailableIds());
        if ((automatic && !AuroraConfig.get().resourcepackAutoUpdate)
                || changes.stream().anyMatch(change -> !available.contains(change.nextId())
                || before.contains(change.nextId()))) {
            finish(mc, batch, false);
            return;
        }
        if (after.equals(before)) {
            finish(mc, batch, true);
            return;
        }
        status = "Loading updated packs";
        repo.setSelected(after);
        // A different selection can win while a background reload is running.
        PackRecovery.watch(() -> finish(mc, batch, after.equals(List.copyOf(repo.getSelectedIds()))),
                () -> finish(mc, batch, false));
        mc.options.updateResourcePacks(repo);
    }

    private static void finish(Minecraft mc, Batch batch, boolean success) {
        archiving = true;
        var selected = java.util.Set.copyOf(mc.getResourcePackRepository().getSelectedIds());
        CompletableFuture.runAsync(() -> {
            IOException failure = null;
            for (var change : batch.changes()) {
                try {
                    if (!success && selected.contains(change.nextId())) continue;
                    change.finish(REPLACEMENTS, success);
                } catch (IOException error) {
                    AuroraClient.LOGGER.warn("Could not archive a resource pack", error);
                    failure = error;
                }
            }
            if (failure != null) throw new java.util.concurrent.CompletionException(failure);
        }, ModrinthApi.IO_EXECUTOR).whenCompleteAsync((ignored, error) -> {
            // The staging scan still listed the archived ZIPs. Refresh before a profile
            // consults available IDs, including when only some archives succeeded.
            archiving = false;
            busy = false;
            mc.getResourcePackRepository().reload();
            status = !success ? "Update rejected" : batch.changes().size() + " updated"
                    + (batch.errors() > 0 || error != null ? " (partial)" : "");
            NativeUi.addSystemToast(mc, Component.literal("Resource packs"), Component.literal(status));
        }, mc);
    }
}
