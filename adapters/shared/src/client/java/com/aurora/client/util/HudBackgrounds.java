package com.aurora.client.util;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import com.aurora.client.adapter.NativePipelines;
import net.minecraft.resources.Identifier;

/** HUD backdrops resolved through Minecraft's resource-pack GUI atlas. */
public final class HudBackgrounds {
    private HudBackgrounds() {}
    /** The vanilla hotbar texture: 182×22, slot cells on a 20 px pitch starting at x=1. */
    private static final Identifier HOTBAR = Identifier.withDefaultNamespace("hud/hotbar");
    private static final int HOTBAR_SPRITE_W = 182;
    private static final int HOTBAR_SPRITE_H = 22;
    public static final int CELL_PITCH = 20;

    /**
     * One continuous vanilla hotbar strip of {@code cells} slots, drawn
     * 22 px tall at (x, y) and uniformly scaled horizontally by
     * {@code scaleX} (1.0 = native 20 px cells). One blit of the strip's
     * sub-region of the hotbar sprite and its right end cap — the armor HUD's VANILLA backing,
     * replacing the per-piece offhand-slot boxes.
     */
    public static void hotbarStrip(GuiGraphicsExtractor ctx, int x, int y, int cells, float scaleX, float alpha) {
        if (cells <= 0 || alpha <= 0.001f) return;
        int srcW = cells * CELL_PITCH + 2;
        int color = scaleAlpha(0xFFFFFFFF, alpha);
        // Uku's Armor HUD HOTBAR style retains the original right edge instead
        // of ending the crop inside a slot. See THIRD_PARTY_NOTICES.md.
        if (scaleX == 1.0f) {
            ctx.blitSprite(NativePipelines.GUI_TEXTURED, HOTBAR, HOTBAR_SPRITE_W, HOTBAR_SPRITE_H,
                    0, 0, x, y, srcW - 3, HOTBAR_SPRITE_H, color);
            ctx.blitSprite(NativePipelines.GUI_TEXTURED, HOTBAR, HOTBAR_SPRITE_W, HOTBAR_SPRITE_H,
                    HOTBAR_SPRITE_W - 3, 0, x + srcW - 3, y, 3, HOTBAR_SPRITE_H, color);
            return;
        }
        ctx.pose().pushMatrix();
        ctx.pose().translate(x, y);
        ctx.pose().scale(scaleX, 1.0f);
        ctx.blitSprite(NativePipelines.GUI_TEXTURED, HOTBAR, HOTBAR_SPRITE_W, HOTBAR_SPRITE_H,
                0, 0, 0, 0, srcW - 3, HOTBAR_SPRITE_H, color);
        ctx.blitSprite(NativePipelines.GUI_TEXTURED, HOTBAR, HOTBAR_SPRITE_W, HOTBAR_SPRITE_H,
                HOTBAR_SPRITE_W - 3, 0, srcW - 3, 0, 3, HOTBAR_SPRITE_H, color);
        ctx.pose().popMatrix();
    }

    /**
     * The same capped strip turned clockwise, with its long axis vertical.
     */
    public static void hotbarVerticalStrip(GuiGraphicsExtractor ctx, int x, int y, int cells, float alpha) {
        if (cells <= 0 || alpha <= 0.001f) return;
        ctx.pose().pushMatrix();
        ctx.pose().translate(x, y);
        ctx.pose().rotate((float) (Math.PI / 2));
        ctx.pose().translate(0, -HOTBAR_SPRITE_H);
        hotbarStrip(ctx, 0, 0, cells, 1f, alpha);
        ctx.pose().popMatrix();
    }

    public static void draw(GuiGraphicsExtractor ctx, int x, int y, int w, int h,
                            AuroraConfig.HudBackground mode, int color) {
        draw(ctx, x, y, w, h, mode, color, 1);
    }

    public static void draw(GuiGraphicsExtractor ctx, int x, int y, int w, int h,
                            AuroraConfig.HudBackground mode, int color, float alpha) {
        if (mode == null || alpha <= 0.001f) return;
        switch (mode) {
            case SOLID -> ctx.fill(x - 3, y - 3, x + w + 3, y + h + 3, scaleAlpha(color, alpha));
            case NONE, VANILLA -> {} // Armor and Potion draw their own vanilla sprites.
        }
    }

    private static int scaleAlpha(int argb, float scale) {
        return (Math.round((argb >>> 24) * Math.clamp(scale, 0, 1)) << 24) | (argb & 0xffffff);
    }
}
