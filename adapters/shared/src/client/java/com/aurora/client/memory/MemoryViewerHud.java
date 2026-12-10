package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.diagnostics.Timed;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/**
 * The timeline along the bottom of the screen while a clip plays: state,
 * time, speed, camera mode and the keys. Draws nothing unless a clip is open.
 */
public final class MemoryViewerHud {
    /** HUD modules' default backdrop. */
    private static final int BACKDROP = 0x90000000;
    private static final int MAX_WIDTH = 340;
    private static final int PAD = 6;

    private MemoryViewerHud() {}

    static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "memory_timeline"),
                Timed.hud((graphics, tickCounter) -> {
                    MemoryViewer.Session s = MemoryViewer.session();
                    Minecraft mc = Minecraft.getInstance();
                    if (s == null || s.listener == null || NativeUi.screen(mc) != null) return;
                    AuroraFontRenderer.setDrawingHud(true);
                    try {
                        render(graphics, mc.font, s, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
                    } finally {
                        AuroraFontRenderer.setDrawingHud(false);
                    }
                }));
    }

    private static void render(GuiGraphicsExtractor g, Font font, MemoryViewer.Session s, int screenW, int screenH) {
        int w = Math.min(MAX_WIDTH, screenW - 2 * PAD);
        int h = PAD + 9 + 5 + 3 + 4 + 9 + PAD;
        int x = (screenW - w) / 2;
        int y = screenH - h - PAD;
        RenderUtil.drawRoundedRectAA(g, x, y, w, h, AuroraTheme.RADIUS_SMALL, BACKDROP);

        int text = ThemeManager.color(ThemeToken.ON_SURFACE);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        int inner = w - 2 * PAD;
        String state = s.loading ? "Loading" : s.playback.paused() ? "Paused" : "Playing";
        String left = state + MemoryText.SEPARATOR + MemoryNotices.duration(s.positionFromStart()) + " / " + MemoryNotices.duration(s.timeline.durationMs());
        String right = s.playback.speedLabel() + "  " + (s.follow ? "Your view" : "Free camera");
        int rightW = font.width(right);
        g.text(font, MemoryText.fitParts(font, left, Math.max(0, inner - rightW - 8)), x + PAD, y + PAD, text, false);
        g.text(font, right, x + w - PAD - rightW, y + PAD, secondary, false);

        int trackY = y + PAD + 9 + 5;
        float progress = s.timeline.durationMs() <= 0 ? 1f
                : Math.max(0f, Math.min(1f, (float) s.positionFromStart() / s.timeline.durationMs()));
        RenderUtil.drawRoundedRectAA(g, x + PAD, trackY, inner, 3, AuroraTheme.RADIUS, ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT));
        if (progress > 0) RenderUtil.drawRoundedRectAA(g, x + PAD, trackY, inner * progress, 3, AuroraTheme.RADIUS, ThemeManager.color(ThemeToken.ACCENT));
        MemoryTimelineMarks.draw(g, s, x + PAD, trackY, inner, 3, 2);

        String keys = "Esc controls · ←/→ 5 s · ↑/↓ speed · Enter pause · I/O range · M marker · [ ] markers";
        g.text(font, MemoryText.fitParts(font, keys, inner), x + PAD, trackY + 3 + 4, secondary, false);
    }
}
