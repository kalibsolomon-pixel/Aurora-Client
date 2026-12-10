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
    static final int PAD = 6;
    /** The bar while playing: state, time and progress. */
    private static final int PLAYING_HEIGHT = PAD + 9 + 5 + 3 + PAD;
    /** Paused, it also lists the keys. */
    private static final int PAUSED_HEIGHT = PLAYING_HEIGHT + 4 + 9;

    /** The bar's height now; it only spells out the keys while paused or exporting, to cover less of the clip. */
    static int height(MemoryViewer.Session s) {
        return s.playback.paused() || MemoryExport.active() ? PAUSED_HEIGHT : PLAYING_HEIGHT;
    }

    private MemoryViewerHud() {}

    static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "memory_timeline"),
                Timed.hud((graphics, tickCounter) -> {
                    MemoryViewer.Session s = MemoryViewer.session();
                    Minecraft mc = Minecraft.getInstance();
                    if (s == null || s.listener == null) return;
                    if (MemoryVisuals.guides()) guides(graphics, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
                    if (NativeUi.screen(mc) != null) return;
                    AuroraFontRenderer.setDrawingHud(true);
                    try {
                        render(graphics, mc.font, s, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
                    } finally {
                        AuroraFontRenderer.setDrawingHud(false);
                    }
                }));
    }

    /**
     * Rule-of-thirds lines and a centre mark for framing shots. Part of the
     * interface, so drawn after an export reads its frame and never in a video.
     */
    private static void guides(GuiGraphicsExtractor g, int w, int h) {
        int line = 0x55FFFFFF;
        for (int i = 1; i <= 2; i++) {
            int x = w * i / 3, y = h * i / 3;
            RenderUtil.fillLogical(g, x, 0, x + 1, h, line);
            RenderUtil.fillLogical(g, 0, y, w, y + 1, line);
        }
        int cx = w / 2, cy = h / 2;
        RenderUtil.fillLogical(g, cx - 4, cy, cx + 5, cy + 1, line);
        RenderUtil.fillLogical(g, cx, cy - 4, cx + 1, cy + 5, line);
    }

    private static void render(GuiGraphicsExtractor g, Font font, MemoryViewer.Session s, int screenW, int screenH) {
        int w = Math.min(MAX_WIDTH, screenW - 2 * PAD);
        int h = height(s);
        int x = (screenW - w) / 2;
        int y = screenH - h - PAD;
        RenderUtil.drawRoundedRectAA(g, x, y, w, h, AuroraTheme.RADIUS_SMALL, BACKDROP);

        int text = ThemeManager.color(ThemeToken.ON_SURFACE);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        int inner = w - 2 * PAD;
        String state = MemoryExport.active() ? MemoryExport.status()
                : s.loading ? "Loading" : s.playback.paused() ? "Paused" : "Playing";
        String left = state + MemoryText.SEPARATOR + MemoryNotices.duration(s.positionFromStart()) + " / " + MemoryNotices.duration(s.timeline.durationMs());
        String lens = MemoryCamera.lensLabel(s);
        String right = s.playback.speedLabel() + "  " + MemoryCamera.label(Minecraft.getInstance(), s)
                + (lens.isEmpty() ? "" : "  " + lens);
        int rightW = font.width(right);
        g.text(font, MemoryText.fitParts(font, left, Math.max(0, inner - rightW - 8)), x + PAD, y + PAD, text, false);
        g.text(font, right, x + w - PAD - rightW, y + PAD, secondary, false);

        int trackY = y + PAD + 9 + 5;
        float progress = s.timeline.durationMs() <= 0 ? 1f
                : Math.max(0f, Math.min(1f, (float) s.positionFromStart() / s.timeline.durationMs()));
        RenderUtil.drawRoundedRectAA(g, x + PAD, trackY, inner, 3, AuroraTheme.RADIUS, ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT));
        if (progress > 0) RenderUtil.drawRoundedRectAA(g, x + PAD, trackY, inner * progress, 3, AuroraTheme.RADIUS, ThemeManager.color(ThemeToken.ACCENT));
        MemoryTimelineMarks.draw(g, s, x + PAD, trackY, inner, 3, 2);

        if (MemoryExport.active()) {
            // The bar is drawn over the frame after it is recorded, so it never shows in the video.
            g.text(font, MemoryText.fitParts(font, "Esc cancels" + MemoryText.SEPARATOR + "The game runs slower while exporting", inner),
                    x + PAD, trackY + 3 + 4, secondary, false);
            return;
        }
        if (!s.playback.paused()) return;
        String keys = "Esc controls · ←/→ 5 s · ↑/↓ speed · Enter play · C camera · P players · K keyframe · −/= zoom · Z/X roll · R level · ,/. frame · I/O range · M marker · [ ] markers";
        g.text(font, MemoryText.fitParts(font, keys, inner), x + PAD, trackY + 3 + 4, secondary, false);
    }
}
