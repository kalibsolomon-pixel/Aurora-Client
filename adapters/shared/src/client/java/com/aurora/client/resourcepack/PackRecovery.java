package com.aurora.client.resourcepack;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.Minecraft;

import java.util.List;

/** Keep only user-selected packs, excluding temporary server packs and required built-ins. */
public final class PackRecovery {
    private PackRecovery() {}
    private static List<String> good = List.of();
    private static boolean recovering, retry, restoring;
    private static Runnable commit, rollback;

    public static void watch(Runnable success, Runnable failure) {
        commit = success;
        rollback = failure;
    }

    public static boolean busy() { return recovering || retry || restoring || commit != null; }

    public static void failed() {
        recovering = true;
        retry = !restoring && !good.isEmpty() && (rollback != null || AuroraConfig.get().resourcepackRestore);
        restoring = false;
        // Wait for vanilla to close failed packs before removing any staged ZIP.
        commit = null;
    }

    public static void loaded(Minecraft mc) {
        if (recovering) {
            recovering = false;
            if (!retry) good = List.of();
            Runnable action = rollback;
            rollback = null;
            if (action != null) action.run();
            return;
        }
        if (retry) return;
        good = List.copyOf(mc.options.resourcePacks);
        restoring = false;
        Runnable action = commit;
        rollback = commit = null;
        if (action != null) action.run();
    }

    public static void tick(Minecraft mc) {
        if (!retry || recovering || NativeUi.overlay(mc) != null || BackgroundReload.inProgress()) return;
        retry = false;
        if (!mc.options.resourcePacks.isEmpty()) return;
        var repo = mc.getResourcePackRepository();
        repo.reload();
        var available = repo.getAvailableIds();
        var previous = good.stream().filter(available::contains).toList();
        if (previous.isEmpty()) return;
        restoring = true;
        repo.setSelected(previous);
        mc.options.updateResourcePacks(repo);
    }
}
