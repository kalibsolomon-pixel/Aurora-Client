package com.aurora.client.resourcepack;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.diagnostics.Timed;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import java.util.List;

/** Use the same user selection that vanilla saves. Defer across reloads and coalesce rapid switches. */
public final class ProfilePacks implements ProfileManager.PackBridge {
    private volatile List<String> requested;
    private List<String> missing, fallback;

    public static void register() {
        var bridge = new ProfilePacks();
        ProfileManager.getInstance().setPackBridge(bridge);
        ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(bridge::tick));
    }

    public List<String> capture() {
        var pending = requested;
        if (pending != null) return pending;
        var active = Minecraft.getInstance().options.resourcePacks;
        if (missing != null && active.equals(fallback)) return missing;
        return List.copyOf(active);
    }

    public void select(List<String> packs) {
        missing = fallback = null;
        requested = packs == null || packs.stream().anyMatch(java.util.Objects::isNull) ? null : List.copyOf(packs);
    }

    private void tick(Minecraft client) {
        if (requested == null) return;
        if (!AuroraConfig.get().profilesOwnPacks) { requested = null; return; }
        if (!client.isGameLoadFinished() || NativeUi.overlay(client) != null
                || BackgroundReload.inProgress() || PackRecovery.busy()) return;
        var packs = requested;
        requested = null;
        if (packs.equals(client.options.resourcePacks)) return;
        var repo = client.getResourcePackRepository();
        if (!repo.getAvailableIds().containsAll(packs)) {
            // Retain the intended selection for a later switch if the player reinstalls the missing pack.
            missing = packs;
            fallback = List.copyOf(client.options.resourcePacks);
            NativeUi.addSystemToast(client, net.minecraft.network.chat.Component.literal("Profile packs"),
                    net.minecraft.network.chat.Component.literal("Missing packs. Kept current selection."));
            return;
        }
        repo.setSelected(packs);
        client.options.updateResourcePacks(repo);
    }
}
