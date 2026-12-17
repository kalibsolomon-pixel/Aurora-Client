package com.aurora.client.ui.util;

/** Device-pixel geometry shared by both ends of a capsule switch. */
public final class SwitchGeometry {
    private SwitchGeometry() {}

    // Rounding the gap once (never the diameter) preserves the parity of the track height.
    public static int inset(int height, boolean focused) {
        int margin = Math.round(height / 7f);
        return Math.max(2, focused ? margin - 1 : margin);
    }

    public static int travel(int width, int height, float progress) {
        return Math.round((width - height) * Math.clamp(progress, 0f, 1f));
    }

    /** Symmetric coverage sampled at pixel centers. Equal dimensions give the thumb disk. */
    public static int mask(int width, int height, int x, int y) {
        double radius = Math.min(width, height) * .5;
        double dx = Math.max(0, Math.abs(x + .5 - width * .5) - (width * .5 - radius));
        double dy = Math.max(0, Math.abs(y + .5 - height * .5) - (height * .5 - radius));
        double coverage = Math.clamp(radius + .5 - Math.hypot(dx, dy), 0, 1);
        return ((int) Math.round(255 * coverage) << 24) | 0xffffff;
    }
}
