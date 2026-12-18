package com.aurora.client.ui.util;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Drag-to-reorder motion shared by the pack manager and the server list (owner, 2026-12-07). */
class DragReorderTest {
    private static final float PITCH = 44f;
    private static final long MS = 1_000_000L;

    /** Visual top of every row (layout + offset), with the floating card standing in for its slot. */
    private static float[] visual(DragReorder d, int count) {
        float[] out = new float[count];
        for (int i = 0; i < count; i++) out[i] = d.hides(i) ? d.cardY() : i * PITCH + d.offset(i);
        return out;
    }

    private static void run(DragReorder d, float pointer, long from, long to, long stepNs) {
        for (long t = from; t <= to; t += stepNs) d.drag(pointer, t, false);
    }

    @Test void theCardFollowsThePointerAndNeighboursPartToOpenTheGap() {
        var d = new DragReorder();
        d.begin(6, 1, 0, 5, PITCH, 1 * PITCH + 10, 0);
        run(d, 3 * PITCH + 10, 0, 600 * MS, 4 * MS);
        assertEquals(3 * PITCH, d.cardY(), 1e-3, "1:1 with the grab point kept");
        assertEquals(3, d.target());
        assertEquals(0f, d.offset(0), 1e-3);
        assertEquals(-PITCH, d.offset(2), .1);
        assertEquals(-PITCH, d.offset(3), .1);
        assertEquals(0f, d.offset(4), 1e-3);
        assertTrue(d.hides(1) && !d.hides(3));
        assertTrue(d.lift() > .95f && d.scale() > 1.02f);
    }

    @Test void dropCommitsWithoutAnyRowJumpingThenEverythingSettles() {
        var d = new DragReorder();
        d.begin(6, 4, 0, 5, PITCH, 4 * PITCH + 5, 0);
        run(d, 1 * PITCH + 5, 0, 120 * MS, 4 * MS); // mid-flight: neighbours still moving
        float card = d.cardY();
        float[] before = visual(d, 6);
        int to = d.release(120 * MS);
        assertEquals(1, to);
        // Committed order: the card is now row 1, old rows 1..3 are rows 2..4.
        float[] after = visual(d, 6);
        assertEquals(card, after[1], 1e-3);
        assertEquals(before[0], after[0], 1e-3);
        for (int old = 1; old <= 3; old++) assertEquals(before[old], after[old + 1], 1e-3, "row " + old);
        assertEquals(before[5], after[5], 1e-3);
        for (long t = 120 * MS; t <= 2000 * MS && d.active(); t += 4 * MS) d.settle(t, false);
        assertFalse(d.active());
        for (int i = 0; i < 6; i++) assertEquals(0f, d.offset(i));
    }

    @Test void escapeSpringsEverythingHomeWithoutMoving() {
        var d = new DragReorder();
        d.begin(5, 0, 0, 4, PITCH, 5, 0);
        run(d, 3 * PITCH, 0, 300 * MS, 4 * MS);
        d.cancel(300 * MS);
        assertEquals(0, d.cardIndex());
        for (long t = 300 * MS; t <= 2500 * MS && d.active(); t += 4 * MS) d.settle(t, false);
        assertFalse(d.active());
        assertEquals(0f, d.cardY(), .1);
    }

    @Test void fixedRowsBoundTheDropRange() {
        boolean[] fixed = {false, false, false, true};
        int[] range = DragReorder.range(4, 1, i -> fixed[i]);
        assertArrayEquals(new int[]{0, 2}, range);
        var d = new DragReorder();
        d.begin(4, 1, range[0], range[1], PITCH, PITCH, 0);
        run(d, 10 * PITCH, 0, 300 * MS, 4 * MS);
        assertEquals(2, d.target(), "never past the required pack");
        assertEquals(2 * PITCH, d.cardY(), 1e-3);
    }

    @Test void reducedMotionSnapsAndFrameRateDoesNotChangeTheMotion() {
        var reduced = new DragReorder();
        reduced.begin(4, 0, 0, 3, PITCH, 0, 0);
        reduced.drag(2 * PITCH, 1, true);
        assertEquals(-PITCH, reduced.offset(1));
        assertEquals(1f, reduced.lift());

        float[] at = new float[2];
        long[] steps = {16_666_667L, 4_166_667L};
        for (int k = 0; k < 2; k++) {
            var d = new DragReorder();
            d.begin(4, 0, 0, 3, PITCH, 0, 0);
            for (long t = 0; t <= 150 * MS; t += steps[k]) d.drag(2 * PITCH, t, false);
            d.drag(2 * PITCH, 150 * MS, false);
            at[k] = d.offset(1);
        }
        assertEquals(at[0], at[1], .5f, "60 Hz and 240 Hz part the rows alike");
    }

    @Test void bothListsUseTheSharedMotionAndNoInsertionLine() {
        String packs = SourceTree.read("screen/ResourcePackManagerScreen.java");
        assertTrue(packs.contains("new com.aurora.client.ui.util.DragReorder()"));
        assertTrue(packs.contains("i -> selectedEntries.get(i).isFixedPosition()"));
        assertTrue(packs.contains("if (packDrag.hides(i)) continue;"));
        String servers = SourceTree.read("mixin/ServerListDragReorderMixin.java");
        assertTrue(servers.contains("private final DragReorder aurora$drag = new DragReorder();"));
        assertTrue(servers.contains(com.aurora.client.SourceTree.ADAPTER.endsWith("26.4")
                ? "ctx.extractWithoutMouse(() -> entry.extractContent(ctx, false));" : "entry.extractContent(ctx, -1, -1, false, delta);"), "the card is the real row");
        assertFalse(servers.contains("aurora$lineY"), "the gap opens by parting rows, not an insertion line");
        String rows = SourceTree.read("mixin/SelectionListDragOffsetMixin.java");
        assertTrue(rows.contains("if (ListDragHook.hides(index)) { ci.cancel(); return; }"));
    }
}
