package com.aurora.client.memory;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class MemorySearchCursorTest {
    private final MemorySearchCursor cursor = new MemorySearchCursor(48, 6);

    @Test void resizingKeepsTheHighlightedResultAndEnterTarget() {
        cursor.select(5);
        int top = cursor.reveal(0, 120);
        assertEquals(198, top);
        assertEquals(top, cursor.move(8, top, 120, 0, false));
        assertEquals(5, cursor.index());
        assertEquals(top, cursor.reveal(top, 360));
        assertEquals(270, cursor.reveal(300, 30));
        cursor.follow(8, 270, 30);
        assertEquals(5, cursor.index());
    }

    @Test void arrowsRevealOnlyTheMissingPartAndStopAtTheEnds() {
        assertEquals(0, cursor.move(3, 0, 120, -1, false));
        assertEquals(0, cursor.move(3, 0, 120, 1, false));
        assertEquals(1, cursor.index());
        assertEquals(36, cursor.move(3, 0, 120, 1, false));
        assertEquals(36, cursor.move(3, 36, 120, 1, false));
        assertEquals(2, cursor.index());
        assertEquals(36, cursor.move(3, 36, 120, -1, false));
        assertEquals(0, cursor.move(3, 36, 120, -1, false));
    }

    @Test void pageIncludesTheLastWholeRowAndFollowsManualScrolling() {
        assertEquals(54, cursor.move(80, 0, 156, 1, true));
        assertEquals(3, cursor.index());
        cursor.follow(80, 225, 156);
        assertEquals(5, cursor.index());
        assertEquals(108, cursor.move(80, 225, 156, -1, true));
        assertEquals(2, cursor.index());
        cursor.follow(2, 225, 156);
        assertEquals(1, cursor.index());
        assertEquals(0, cursor.move(0, 225, 156, 1, true));
        assertEquals(0, cursor.index());
    }

    @Test void verySmallWindowsStillHaveOneTarget() {
        cursor.follow(5, 36, 30);
        assertEquals(1, cursor.index());
        assertEquals(108, cursor.move(5, 36, 30, 1, true));
        cursor.select(4);
        cursor.follow(5, 156, 108);
        assertEquals(4, cursor.index());
        cursor.select(-1);
        assertEquals(0, cursor.index());
    }
}
