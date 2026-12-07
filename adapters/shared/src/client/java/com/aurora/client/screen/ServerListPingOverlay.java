package com.aurora.client.screen;

import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.resources.Identifier;

/**
 * Shared numerical ping label formatting, layout shift, and rendering for
 * {@code MultiplayerServerListWidgetMixin} across all Minecraft adapters.
 */
public final class ServerListPingOverlay {

    public static final int ICON_WIDTH = 10;
    public static final int GAP = 5;
    public static final int ICON_GAP = 4;

    private ServerListPingOverlay() {}

    /** Per-entry frame state reused by the mixin without per-frame allocations. */
    public static final class State {
        public String label;
        public int color;
        public int width;
    }

    /** {@code server_list/ping_N} and {@code server_list/pinging_N} — the bars the label replaces. */
    public static boolean isPingBars(Identifier sprite) {
        return sprite != null && sprite.getNamespace().equals("minecraft")
                && sprite.getPath().startsWith("server_list/ping");
    }

    public static boolean barsHidden(Identifier statusIcon) {
        return statusIcon == null || isPingBars(statusIcon);
    }

    public static int adjustStatusX(int statusX, State state, ServerData serverData, Identifier statusIcon) {
        measure(state, serverData, statusIcon);
        if (state.label == null) return statusX;
        int reserve = state.width + (barsHidden(statusIcon) ? 0 : ICON_WIDTH + ICON_GAP);
        return statusX - (reserve - ICON_WIDTH);
    }

    public static void measure(State state, ServerData serverData, Identifier statusIcon) {
        state.label = null;
        if (serverData == null) return;
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return;

        long ping = serverData.ping;
        if (ping == -2L) {
            state.label = "...";
            state.color = 0xFFAAAAAA;
        } else if (ping <= 0) {
            if (!barsHidden(statusIcon)) return;
            state.label = "?";
            state.color = 0xFF888888;
        } else {
            state.label = ping + "ms";
            state.color = ping < 50 ? 0xFF55FF55 : ping < 150 ? 0xFFFFFF55 : 0xFFFF5555;
        }
        AuroraFontRenderer.setDrawingHud(true);
        try {
            state.width = client.font.width(state.label);
        } finally {
            AuroraFontRenderer.setDrawingHud(false);
        }
    }

    public static void draw(GuiGraphicsExtractor ctx, ServerSelectionList.Entry entry,
                            State state, Identifier statusIcon) {
        if (state.label == null) return;
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return;

        int right = entry.getContentRight() - GAP;
        if (!barsHidden(statusIcon)) right -= ICON_WIDTH + ICON_GAP;
        int textX = right - state.width;
        int textY = entry.getContentY() + 1;
        AuroraFontRenderer.setDrawingHud(true);
        try {
            ctx.text(client.font, state.label, textX, textY, state.color, false);
        } finally {
            AuroraFontRenderer.setDrawingHud(false);
        }
    }
}
