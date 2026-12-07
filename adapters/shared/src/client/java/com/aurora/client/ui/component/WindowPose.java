package com.aurora.client.ui.component;

import com.aurora.client.ui.util.WindowMotion;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Window open/close pose transform helper (design language §9).
 *
 * <p>Applies only when {@code progress < 1f}, scaling around the window center
 * {@code (cx, cy)} from {@code 0.96 -> 1.0}. Glass passes stay outside this
 * pose so backdrop blur never scales; settled frames pay zero matrix cost.
 */
public final class WindowPose {
    private WindowPose() {}

    public static boolean push(GuiGraphicsExtractor graphics, float cx, float cy, float progress) {
        if (progress >= 1f) return false;
        graphics.pose().pushMatrix();
        float scale = WindowMotion.scale(progress);
        graphics.pose().translate(cx, cy).scale(scale, scale).translate(-cx, -cy);
        return true;
    }
}
