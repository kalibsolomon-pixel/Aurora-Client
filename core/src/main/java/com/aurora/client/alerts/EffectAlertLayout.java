package com.aurora.client.alerts;

import com.aurora.client.hud.HudAnchor;

/** Column-major order keeps the earliest expiry at the top left. All sizes are unscaled. */
public record EffectAlertLayout(int rows, int columns, int rowHeight, int cellWidth, int visible) {
    public static final int GAP = 6;

    public static EffectAlertLayout fit(int count, int textWidth, int width, int height) {
        if (count <= 0) return new EffectAlertLayout(0, 1, 22, 0, 0);
        int pitch = count <= height / 22 ? 22 : 14;
        int capacity = Math.max(1, height / pitch);
        int columns = Math.min(Math.ceilDiv(count, capacity), Math.max(1, (width + GAP) / (60 + GAP)));
        int rows = Math.min(capacity, Math.ceilDiv(count, columns));
        int cell = Math.min(textWidth + pitch + 1, Math.max(1, (width + GAP) / columns - GAP));
        return new EffectAlertLayout(rows, columns, pitch, cell, Math.min(count, rows * columns));
    }

    public int width() { return columns * (cellWidth + GAP) - GAP; }
    public int height() { return rows * rowHeight; }
    public int icon() { return rowHeight - 4; }

    public static int availableWidth(HudAnchor anchor, int width, int dx) {
        return switch (anchor) {
            case TOP_LEFT, MIDDLE_LEFT, BOTTOM_LEFT -> width - dx;
            case TOP_RIGHT, MIDDLE_RIGHT, BOTTOM_RIGHT -> width + dx;
            default -> width - 2 * Math.abs(dx);
        };
    }

    public static int availableHeight(HudAnchor anchor, int height, int dy, int top) {
        return switch (anchor) {
            case TOP_LEFT, TOP_RIGHT, TOP_CENTER -> height - dy;
            case BOTTOM_LEFT, BOTTOM_RIGHT, BOTTOM_CENTER -> height + dy - top;
            default -> Math.min(height - 2 * Math.abs(dy), height + 2 * (dy - top));
        };
    }
}
