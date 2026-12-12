package com.aurora.client.ui.component;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.ConfigRecoveryNotices;
import com.aurora.client.diagnostics.Timed;
import com.aurora.client.memory.MemoryExport;
import com.aurora.client.memory.MemoryNotices;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.util.AuroraTheme;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/**
 * Renders queued {@link ConfigRecoveryNotices}, then {@link MemoryNotices}, using
 * Aurora's own {@link Toast} pill (~2.5 s visible with a 250 ms fade tail).
 *
 * <p>Hooked into both {@link ScreenEvents#afterExtract} (so boot-time recovery
 * notices appear on {@code AuroraTitleScreen} or vanilla {@code TitleScreen},
 * and runtime profile-switch notices appear on {@code ProfileManagerScreen})
 * and a {@link Timed#hud} HUD layer (for in-game hotkey or per-server profile
 * switches and quick-play launches that skip the title screen). When no notice
 * is queued or active, both hooks return immediately with zero allocations and
 * zero submitted fills.
 */
public final class RecoveryToastOverlay {
    /** 2.5 s full visibility plus {@link Toast}'s 250 ms fade-out tail. */
    static final long DISPLAY_DURATION_MS = 2750L;

    private static final Toast TOAST = new Toast();
    private static boolean registered;
    private static boolean showingStatus;
    private static MemoryNotices.Status shown;

    private RecoveryToastOverlay() {}

    public static void register() {
        if (registered) return;
        registered = true;

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) ->
                ScreenEvents.afterExtract(screen).register((s, graphics, mouseX, mouseY, tickDelta) ->
                        renderOnScreen(client, graphics)));

        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "recovery_toast"),
                Timed.hud((graphics, tickCounter) -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc == null || NativeUi.screen(mc) != null) return;
                    if (!hasPendingOrActive()) return;
                    AuroraFontRenderer.setDrawingHud(true);
                    try {
                        renderActive(mc, graphics,
                                mc.getWindow().getGuiScaledWidth(),
                                mc.getWindow().getGuiScaledHeight());
                    } finally {
                        AuroraFontRenderer.setDrawingHud(false);
                    }
                }));
    }

    private static boolean hasPendingOrActive() {
        return !MemoryExport.interfaceExport() && (TOAST.isActive() || shown != MemoryNotices.recordingStatus()
                || !ConfigRecoveryNotices.isEmpty() || !MemoryNotices.isEmpty());
    }

    private static void renderOnScreen(Minecraft mc, GuiGraphicsExtractor graphics) {
        if (mc == null || !hasPendingOrActive()) return;
        // Fabric calls afterExtract outside the menu transform. Screen dimensions may be in Aurora units.
        graphics.nextStratum();
        renderActive(mc, graphics, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
    }

    private static void renderActive(Minecraft mc, GuiGraphicsExtractor graphics, int screenW, int screenH) {
        var status = MemoryNotices.recordingStatus();
        if (showingStatus && shown != status) TOAST.dismiss();
        if (status == null) shown = null;
        if (!TOAST.isActive()) {
            String next = ConfigRecoveryNotices.poll();
            if (next == null) next = MemoryNotices.poll();
            showingStatus = next == null && status != null && shown != status;
            if (showingStatus) {
                shown = status;
                next = status.text();
            }
            if (next == null) return;
            TOAST.flash(next, DISPLAY_DURATION_MS);
        }
        // Leave room for armor, health and the hotbar in play, or the timeline in the viewer.
        int reserve = NativeUi.screen(mc) == null && !MemoryViewer.watching()
                ? Math.clamp(screenH / 2 - 44, 0, 54) : MemoryViewer.bottomReserve(mc, screenH);
        TOAST.render(graphics, mc.font, screenW, screenH - reserve,
                Math.round(AuroraTheme.RADIUS_SMALL));
    }
}
