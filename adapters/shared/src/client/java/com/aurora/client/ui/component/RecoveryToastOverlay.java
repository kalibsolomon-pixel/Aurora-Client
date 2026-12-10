package com.aurora.client.ui.component;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.ConfigRecoveryNotices;
import com.aurora.client.diagnostics.Timed;
import com.aurora.client.memory.MemoryNotices;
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

    private RecoveryToastOverlay() {}

    public static void register() {
        if (registered) return;
        registered = true;

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) ->
                ScreenEvents.afterExtract(screen).register((s, graphics, mouseX, mouseY, tickDelta) ->
                        renderOnScreen(client, graphics, s.width, s.height)));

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
        return TOAST.isActive() || !ConfigRecoveryNotices.isEmpty() || !MemoryNotices.isEmpty();
    }

    private static void renderOnScreen(Minecraft mc, GuiGraphicsExtractor graphics, int screenW, int screenH) {
        if (mc == null || !hasPendingOrActive()) return;
        graphics.nextStratum();
        renderActive(mc, graphics, screenW, screenH);
    }

    private static void renderActive(Minecraft mc, GuiGraphicsExtractor graphics, int screenW, int screenH) {
        if (!TOAST.isActive()) {
            String next = ConfigRecoveryNotices.poll();
            if (next == null) next = MemoryNotices.poll();
            if (next == null) return;
            TOAST.flash(next, DISPLAY_DURATION_MS);
        }
        // Above the Memory viewer's timeline bar or controls, which own the bottom of the screen.
        TOAST.render(graphics, mc.font, screenW, screenH - com.aurora.client.memory.MemoryViewer.bottomReserve(mc, screenH),
                Math.round(AuroraTheme.RADIUS_SMALL));
    }
}
