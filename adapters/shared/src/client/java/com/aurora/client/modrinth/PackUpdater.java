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
        CompletableFuture.supplyAsync(() -> scan(root), ModrinthApi.IO_EXECUTOR)
                .whenCompleteAsync((batch, error) -> {
                    if (error != null) {
                        busy = false;
                        status = "Check failed";
                        AuroraClient.LOGGER.warn("Resource pack update check failed", error);
                    } else ready = batch;
                }, client);
    }

    private static Batch scan(Path root) {
        var changes = new ArrayList<PackUpdate>();
        int errors = 0;
        try (var files = Files.list(root)) {
            for (var file : files.toList()) {
                try {
                    String hash = PackUpdate.fingerprint(file);
                    if (hash.isEmpty()) continue;
                    var newer = ModrinthApi.updateFor(hash);
                    if (newer.isEmpty()) continue;
                    var update = PackUpdate.stage(file, hash, newer.get(),
                            () -> ModrinthApi.openDownload(newer.get().downloadUrl));
                    if (update != null) changes.add(update);
                    else errors++;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    errors++;
                    break;
                } catch (IOException | RuntimeException error) {
                    AuroraClient.LOGGER.warn("Could not check a resource pack", error);
                    if (++errors >= 3) break;
                }
            }
        } catch (IOException error) {
            errors++;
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
        repo.reload();
        var available = repo.getAvailableIds();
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
