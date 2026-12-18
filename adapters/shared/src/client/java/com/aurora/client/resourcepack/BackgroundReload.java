package com.aurora.client.resourcepack;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.diagnostics.Timed;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.gui.screens.Overlay;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ReloadInstance;

/** Client-thread ownership of one in-progress reload, even across a setting or screen change. */
public final class BackgroundReload {
    private static LoadingOverlay active;
    private static ReloadInstance task;

    private BackgroundReload() {}

    public static void register() {
        if (MixinHealth.stoodDown("BackgroundReloadMixin") || MixinHealth.failed("BackgroundReloadMixin")) return;
        ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(client -> finishIfReady()));
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) ->
                NativeGui.afterExtract(screen, (s, g, mx, my, partial) -> progress(g)));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("aurora", "pack_reload"),
                Timed.hud((g, delta) -> {
                    if (task != null && NativeUi.screen(Minecraft.getInstance()) == null) progress(g);
                }));
    }

    public static boolean canStart(Minecraft client) {
        return active == null && client.isGameLoadFinished() && NativeUi.overlay(client) == null
                && AuroraConfig.get().resourcepackBackgroundReload && !MixinHealth.failed("BackgroundReloadMixin");
    }

    public static void begin(LoadingOverlay overlay, ReloadInstance reload) {
        active = overlay;
        task = reload;
    }

    public static boolean owns(Overlay overlay) {
        return active != null && active == overlay;
    }

    public static boolean inProgress() {
        return active != null;
    }

    private static void finishIfReady() {
        if (task == null || !task.isDone()) return;
        try {
            // Vanilla checks exceptions, runs the exact original completion or rollback
            // callback and reinitializes whichever screen is now open.
            active.tick();
        } finally {
            active = null;
            task = null;
        }
    }

    private static void progress(GuiGraphicsExtractor graphics) {
        if (task == null) return;
        int width = graphics.guiWidth();
        int filled = Math.clamp(Math.round(width * task.getActualProgress()), 1, width);
        graphics.nextStratum();
        graphics.fill(0, 0, width, 2, ThemeManager.color(ThemeToken.SURFACE_INSET));
        graphics.fill(0, 0, filled, 2, ThemeManager.color(ThemeToken.ACCENT));
    }
}
