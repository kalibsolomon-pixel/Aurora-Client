package com.aurora.client.ui.component;

import com.aurora.client.ui.util.WindowMotion;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Window open/close and Genie morph pose transform helper (design language §9).
 *
 * <p>Applies only while animating; settled frames pay zero matrix cost.
 */
public final class WindowPose {
    private WindowPose() {}

    public static boolean push(GuiGraphicsExtractor graphics, float cx, float cy, float progress) {
        if (progress >= 1f) return false;
        return pushScale(graphics, cx, cy, WindowMotion.scale(progress));
    }

    /** Pushes a uniform scale around {@code (cx, cy)} unless already at identity. */
    public static boolean pushScale(GuiGraphicsExtractor graphics, float cx, float cy, float scale) {
        if (Math.abs(scale - 1f) < 1e-4f) return false;
        float clamped = Math.max(0.01f, scale);
        graphics.pose().pushMatrix();
        graphics.pose().translate(cx, cy).scale(clamped, clamped).translate(-cx, -cy);
        return true;
    }

    /**
     * Maps a settled rectangle {@code (targetX, targetY, targetW, targetH)} onto
     * an animated rectangle {@code (curX, curY, curW, curH)} via pure GPU matrix
     * transform (zero cache/template re-rasterization).
     */
    public static boolean pushRect(GuiGraphicsExtractor graphics,
                                   float targetX, float targetY, float targetW, float targetH,
                                   float curX, float curY, float curW, float curH) {
        if (targetW <= 0.5f || targetH <= 0.5f) return false;
        if (Math.abs(curX - targetX) < 0.05f && Math.abs(curY - targetY) < 0.05f
                && Math.abs(curW - targetW) < 0.05f && Math.abs(curH - targetH) < 0.05f) {
            return false;
        }
        float sx = Math.max(0.01f, curW / targetW);
        float sy = Math.max(0.01f, curH / targetH);
        graphics.pose().pushMatrix();
        graphics.pose().translate(curX, curY).scale(sx, sy).translate(-targetX, -targetY);
        return true;
    }
}
