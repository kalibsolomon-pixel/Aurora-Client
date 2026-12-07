package com.aurora.client.ui.util;

/**
 * Pure row-major grid/list keyboard arrow stepping math (ADR 0003 core-only).
 *
 * <p>Handles 1D lists ({@code cols == 1}) and 2D grids ({@code cols > 1}),
 * including partial bottom rows (pressing Down from a row above a partial
 * last row lands on the last available item rather than stalling).
 */
public final class GridNav {

    private GridNav() {}

    /**
     * Computes the next item index after pressing an arrow key in a grid of
     * {@code count} items laid out in {@code cols} columns.
     *
     * @param current current focused index, or {@code < 0} if none
     * @param count   total item count
     * @param cols    columns per row ({@code >= 1})
     * @param dx      horizontal delta ({@code -1}, {@code 0}, {@code +1})
     * @param dy      vertical delta ({@code -1}, {@code 0}, {@code +1})
     * @return target index in {@code [0, count - 1]}, or {@code -1} when {@code count <= 0}
     */
    public static int step(int current, int count, int cols, int dx, int dy) {
        if (count <= 0) return -1;
        int c = Math.max(1, cols);
        if (current < 0 || current >= count) return 0;

        if (dx != 0) {
            return Math.max(0, Math.min(count - 1, current + dx));
        }
        if (dy < 0) {
            int next = current - c;
            return next >= 0 ? next : current;
        }
        if (dy > 0) {
            int next = current + c;
            if (next < count) return next;
            int currentRow = current / c;
            int lastRow = (count - 1) / c;
            return currentRow < lastRow ? count - 1 : current;
        }
        return current;
    }

    /**
     * Computes the scroll offset required to keep item {@code index} fully
     * inside a viewport of height {@code viewH} with {@code margin} px of
     * breathing room.
     */
    public static double revealItem(int index, int cols, int itemHeight, int rowGap,
                                    double currentScroll, double maxScroll, int viewH, int margin) {
        if (index < 0 || maxScroll <= 0 || viewH <= 0) return Math.max(0, Math.min(maxScroll, currentScroll));
        int row = index / Math.max(1, cols);
        int pitch = itemHeight + rowGap;
        double top = row * (double) pitch;
        double bottom = top + itemHeight;
        double target = currentScroll;
        if (top - margin < target) {
            target = top - margin;
        } else if (bottom + margin > target + viewH) {
            target = bottom + margin - viewH;
        }
        return Math.max(0, Math.min(maxScroll, target));
    }
}
