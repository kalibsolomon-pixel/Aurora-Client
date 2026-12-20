package com.aurora.client.config.profile;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.multiplayer.ServerData;

/** Prepare incoming server profiles off-thread and apply only the latest connection change. */
public final class ServerProfileSwitcher {
    private static boolean registered;

    private ServerProfileSwitcher() {}

    public static void register() {
        if (registered) return;
        registered = true;

        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> mc.execute(() -> {
            ServerData server = mc.getCurrentServer();
            ProfileManager.getInstance().serverChanged(server == null ? null : server.ip, mc::execute);
        }));

        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(() ->
                ProfileManager.getInstance().serverChanged(null, mc::execute)));
    }
}
