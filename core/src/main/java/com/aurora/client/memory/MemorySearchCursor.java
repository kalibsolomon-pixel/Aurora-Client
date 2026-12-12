package com.aurora.client.memory;

/** Keep a search result in view as the library scrolls, without walking the list. */
public final class MemorySearchCursor {
    private final int height;
    private final int pitch;
    private int index;

    public MemorySearchCursor(int height, int gap) {
        this.height = height;
        pitch = height + gap;
    }

    public void select(int result) { index = Math.max(0, result); }
    public int index() { return index; }

    /** Follow wheel or scrollbar movement only when the current result leaves the visible rows. */
    public void follow(int count, int top, int viewport) {
        if (count == 0) {
            select(0);
            return;
        }
        int first = Math.ceilDiv(top, pitch);
        int last = Math.floorDiv(top + viewport - height, pitch);
        if (last < first) {
            // No whole row fits. Prefer the row closest to the viewport centre.
            index = Math.clamp(Math.round((top + (viewport - height) * 0.5) / pitch), 0, count - 1);
        } else {
            index = Math.clamp(index, Math.min(first, count - 1), Math.min(last, count - 1));
        }
    }

    /** Move by row or by a page of whole rows and return the smallest scroll that reveals it. */
    public int move(int count, int top, int viewport, int direction, boolean page) {
        follow(count, top, viewport);
        if (count == 0) return 0;
        int step = page ? Math.max(1, (viewport + pitch - height) / pitch) : 1;
        index = Math.clamp(index + direction * step, 0, count - 1);
        return reveal(top, viewport);
    }

    /** After a resize, move the viewport to the result before wheel-follow can change the target. */
    public int reveal(int top, int viewport) {
        int start = index * pitch;
        return Math.clamp(top, start - Math.max(0, viewport - height), start);
    }
}
