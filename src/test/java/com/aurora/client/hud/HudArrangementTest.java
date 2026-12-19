package com.aurora.client.hud;

import org.junit.jupiter.api.Test;
import java.util.List;
import static com.aurora.client.hud.HudArrangement.Span;
import static org.junit.jupiter.api.Assertions.*;

class HudArrangementTest {
    @Test void keepsOuterEdgesAndDistributesSpaceBetweenDifferentSizes() {
        assertArrayEquals(new int[]{10, 28, 50}, HudArrangement.distribute(
                List.of(new Span(10, 10), new Span(15, 15), new Span(50, 20))));
        assertEquals(0, HudArrangement.distribute(
                List.of(new Span(0, 30), new Span(1, 15), new Span(20, 20))).length);
    }

    @Test void oneGestureOneUndoAndNewEditsInvalidateRedo() {
        var history = new HudArrangement<Integer>();
        history.commit(1, 2);
        history.commit(2, 2);
        assertEquals(1, history.undo(2));
        assertEquals(2, history.redo(1));
        assertEquals(1, history.undo(2));
        history.commit(1, 3);
        assertEquals(3, history.redo(3));
    }
}
