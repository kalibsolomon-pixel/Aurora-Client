package com.aurora.client.config.profile;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.multiplayer.ServerData;

/** Prepare incoming server profiles off-thread and apply only the latest connection change. */
public final class ServerProfileSwitcher {
    private static boolean registered;
    private static long generation;
    private static net.minecraft.client.multiplayer.ClientPacketListener joined;

    public static boolean ready(net.minecraft.client.Minecraft mc) {
        return joined != null && mc != null && joined == mc.getConnection();
    }

    private ServerProfileSwitcher() {}

    public static void register() {
        if (registered) return;
        registered = true;

        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> {
            if (mc.getConnection() != handler) return;
            ServerData server = mc.getCurrentServer();
            long ticket = ++generation;
            joined = null;
            var profiles = ProfileManager.getInstance();
            String address = server == null ? null : server.ip;
            // Fabric dispatches JOIN on the client. The no-switch path must accept login chat immediately.
            profiles.joinServer(address, mc::execute).whenComplete((settled, error) -> {
                if (ticket != generation || mc.getConnection() != handler) return;
                boolean ready = error == null && Boolean.TRUE.equals(settled);
                com.aurora.client.memory.MemoryRecorder.profileReady(mc, ready);
                if (ready) {
                    joined = handler;
                    com.aurora.client.chat.ChatSuite.onWorldJoin(mc);
                }
            });
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            generation++;
            joined = null;
            mc.execute(() -> ProfileManager.getInstance().serverChanged(null, mc::execute));
        });
    }
}
