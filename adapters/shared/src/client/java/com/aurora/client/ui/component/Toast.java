package com.aurora.client.ui.component;

import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * Transient bottom-center toast ("Switched to X", "Installed Y"). Shared
 * by the profile/waypoint manager screens and the pack browser, which
 * previously carried three copies of the same fade math: alpha holds at
 * 220 for the toast's lifetime and eases out over the final 250 ms; the
 * pill is 18 px tall, 32 px above the screen bottom, with 8 px horizontal
 * padding around the text. The corner radius stays a per-caller decision
 * (the manager screens pin a literal 4; the pack browser follows the
 * theme's small-radius token) so adoption changes no pixels.
 */
public final class Toast {

    private static final long FADE_TAIL_MS = 250L;
    // Opaque while it holds (2026-12-07): over the title screen, with no world behind it, the
    // translucent pill let the menu's buttons show through its text.
    private static final int BASE_ALPHA = 255;
    private static final int BG_ALPHA = 255;

    private String text;
    private long untilMs;

    /** {@code true} while a flashed toast is still visible. */
    public boolean isActive() {
        return text != null && System.currentTimeMillis() < untilMs;
    }

    /** Discard a state message immediately when it no longer describes the current state. */
    public void dismiss() { text = null; }

    /** Show {@code text} for {@code durationMs}, replacing any current toast. */
    public void flash(String text, long durationMs) {
        this.text = text;
        this.untilMs = System.currentTimeMillis() + durationMs;
    }

    /** Draw the toast if one is active; call once per frame after the screen's content. */
    public void render(GuiGraphicsExtractor g, Font font, int screenW, int screenH, int radius) {
        if (text == null || System.currentTimeMillis() >= untilMs) return;
        long remaining = untilMs - System.currentTimeMillis();
        int alpha = (int) Math.min(255, remaining > FADE_TAIL_MS ? BASE_ALPHA : remaining * BASE_ALPHA / FADE_TAIL_MS);
        int textColor = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_OVERLAY), alpha);
        int bgColor = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.OVERLAY_DIM), alpha * BG_ALPHA / 255);
        int maxTextW = Math.max(0, screenW - 32);
        String display = AuroraFontRenderer.ellipsize(font, text, maxTextW, 0);
        int tw = font.width(display) + 16;
        int tx = (screenW - tw) / 2;
        int ty = screenH - 32;
        RenderUtil.drawRoundedRectAA(g, tx, ty, tw, 18, radius, bgColor);
        RenderUtil.drawRoundedOutlineAA(g, tx, ty, tw, 18, radius, 1f,
                ThemeManager.withAlpha(ThemeManager.color(ThemeToken.MATERIAL_BORDER_STRONG), alpha));
        AuroraFontRenderer.drawCentered(g, font, Component.literal(display), screenW / 2,
                AuroraFontRenderer.textY(font, ty, 18), textColor);
    }
}
