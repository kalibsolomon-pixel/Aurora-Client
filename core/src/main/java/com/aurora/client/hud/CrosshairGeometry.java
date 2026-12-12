package com.aurora.client.hud;

import com.aurora.client.config.AuroraConfig.CrosshairStyle;

/** Logical bounds shared by the settings preview, HUD and cooldown marker. */
public final class CrosshairGeometry {
    private CrosshairGeometry() {}

    /** Longest axis, including blank cells of a custom canvas. */
    public static int span(CrosshairStyle style, int size, int thickness, int gap) {
        size = Math.max(1, size);
        thickness = Math.max(1, thickness);
        return switch (style == null ? CrosshairStyle.CROSS : style) {
            case DOT -> size + thickness - 1;
            case CIRCLE, SQUARE -> size * 2 + 1;
            case CROSS -> Math.max(thickness, 2 * (size + Math.max(0, gap)) + (thickness & 1));
            case CUSTOM -> size * 3;
        };
    }
}
