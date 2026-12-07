package com.aurora.client.screen;

import com.aurora.client.ui.util.DragReorder;

/**
 * Hands a vanilla list's drag-to-reorder motion from the screen that owns the drag
 * ({@code ServerListDragReorderMixin}) to the per-row hook in {@code SelectionListDragOffsetMixin},
 * which shifts parting rows and leaves out the row the floating card stands in for. One list at
 * a time, render thread only. A row's index comes from its own top and the uniform pitch, so the
 * lookup is O(1) per row.
 */
public final class ListDragHook {
    private static Object owner;
    private static DragReorder drag;
    private static float firstTop, pitch;
    private static int count;

    private ListDragHook() {}

    /** Publishes this frame's geometry: row 0's top (GUI px) and the uniform row pitch. */
    public static void attach(Object list, DragReorder motion, float rowZeroTop, float rowPitch, int rows) {
        owner = list;
        drag = motion;
        firstTop = rowZeroTop;
        pitch = rowPitch;
        count = rows;
    }

    public static void detach(Object list) {
        if (owner == list) { owner = null; drag = null; }
    }

    public static boolean owns(Object list) {
        return list == owner && drag != null && drag.active() && pitch > 0;
    }

    /** The reorderable row a list entry at {@code entryTop} is, or -1 (headers and LAN rows below). */
    public static int index(int entryTop) {
        int i = Math.round((entryTop - firstTop) / pitch);
        return i >= 0 && i < count ? i : -1;
    }

    public static boolean hides(int index) { return index >= 0 && drag.hides(index); }

    public static float offset(int index) { return index < 0 ? 0f : drag.offset(index); }
}
