package com.aurora.client.ui.util;

/**
 * Drag-to-reorder motion for a uniform-pitch list (resource packs, the server list; owner,
 * 2026-12-07). Pure core: positions are in the list's content space, where row {@code i}'s top
 * is {@code i * pitch}; callers add their own origin and scroll.
 *
 * <ul>
 *   <li><b>Lift</b>: the grabbed card follows the pointer 1:1 (keeping the grab point) while
 *       {@link Motion#SPRING_LIFT} raises it ({@link #lift()} drives scale and shadow).</li>
 *   <li><b>Part</b>: the rows between the card's slot and its target slide a full pitch on
 *       {@link Motion#SPRING_PART}, opening the gap it will land in. No insertion line.</li>
 *   <li><b>Drop</b>: {@link #release} returns the target for the caller to commit, then rebases
 *       every row's displacement into the committed order so nothing jumps on screen; the card
 *       settles on {@link Motion#SPRING_DROP} while the lift relaxes.</li>
 *   <li><b>Cancel</b> (Esc) springs everything home.</li>
 * </ul>
 *
 * <p>Frame-rate independent through {@link DampedSpring}; Reduced Motion snaps. Arrays are sized
 * once per drag, so a frame allocates nothing.
 */
public final class DragReorder {
    public enum Phase { IDLE, DRAGGING, SETTLING }

    private Phase phase = Phase.IDLE;
    private int count, from = -1, target = -1, lo, hi, cardIndex = -1;
    private float pitch, grab, cardY;
    private DampedSpring[] rows = new DampedSpring[0];
    private final DampedSpring lift = new DampedSpring(Motion.SPRING_LIFT, 0f);
    private final DampedSpring drop = new DampedSpring(Motion.SPRING_DROP, 0f);

    /**
     * Starts a drag of row {@code from} among {@code count} rows. The card may land anywhere in
     * {@code [lo, hi]} (rows outside are fixed in place, such as a required pack).
     */
    public void begin(int count, int from, int lo, int hi, float pitch, float pointerY, long nowNs) {
        this.count = count;
        this.from = from;
        this.target = from;
        this.cardIndex = from;
        this.lo = Math.max(0, Math.min(lo, from));
        this.hi = Math.min(count - 1, Math.max(hi, from));
        this.pitch = pitch;
        this.grab = pointerY - from * pitch;
        this.cardY = from * pitch;
        if (rows.length < count) rows = new DampedSpring[count];
        for (int i = 0; i < count; i++) {
            if (rows[i] == null) rows[i] = new DampedSpring(Motion.SPRING_PART, 0f);
            rows[i].snap(0f);
            rows[i].resetClock();
        }
        lift.snap(0f);
        lift.resetClock();
        phase = Phase.DRAGGING;
    }

    /** Follows the pointer (content space) and advances every spring. */
    public void drag(float pointerY, long nowNs, boolean reduced) {
        if (phase != Phase.DRAGGING) return;
        cardY = Math.clamp(pointerY - grab, lo * pitch, hi * pitch);
        target = Math.clamp(Math.round(cardY / pitch), lo, hi);
        lift.update(1f, nowNs, reduced);
        for (int i = 0; i < count; i++) rows[i].update(partTarget(i), nowNs, reduced);
    }

    /** Where row {@code i} rests while the card hovers over {@link #target()}. */
    private float partTarget(int i) {
        if (i == from) return 0f;
        if (from < target && i > from && i <= target) return -pitch;
        if (target < from && i >= target && i < from) return pitch;
        return 0f;
    }

    /**
     * Ends the drag. Returns the slot to commit ({@link #from()} when nothing moves); the caller
     * moves its item before the next frame. Row displacements are rebased into the committed order.
     */
    public int release(long nowNs) {
        if (phase != Phase.DRAGGING) return from;
        int to = target;
        if (to != from) {
            DampedSpring moved = rows[from];
            if (from < to) {
                for (int i = from + 1; i <= to; i++) { rows[i].shift(pitch); rows[i - 1] = rows[i]; }
            } else {
                for (int i = from - 1; i >= to; i--) { rows[i].shift(-pitch); rows[i + 1] = rows[i]; }
            }
            rows[to] = moved;
        }
        cardIndex = to;
        drop.snap(cardY);
        drop.resetClock();
        phase = Phase.SETTLING;
        return to;
    }

    /** Esc: the card and every row spring back; nothing is committed. */
    public void cancel(long nowNs) {
        if (phase != Phase.DRAGGING) return;
        target = from;
        release(nowNs);
    }

    /** Advances the drop and relaxation; returns to idle once everything has settled. */
    public void settle(long nowNs, boolean reduced) {
        if (phase != Phase.SETTLING) return;
        cardY = drop.update(cardIndex * pitch, nowNs, reduced);
        lift.update(0f, nowNs, reduced);
        boolean rowsSettled = true;
        for (int i = 0; i < count; i++) {
            rows[i].update(0f, nowNs, reduced);
            rowsSettled &= rows[i].isSettled();
        }
        if (rowsSettled && drop.isSettled() && lift.isSettled()) phase = Phase.IDLE;
    }

    public Phase phase() { return phase; }
    public boolean active() { return phase != Phase.IDLE; }
    public boolean dragging() { return phase == Phase.DRAGGING; }
    public int from() { return from; }
    public int target() { return target; }
    /** The slot the floating card belongs to: {@link #from()} while dragging, the committed slot while settling. */
    public int cardIndex() { return cardIndex; }

    /** Drops all motion at once, e.g. when the list changed under the drag. */
    public void reset() { phase = Phase.IDLE; }

    /** Content-space top of the floating card. */
    public float cardY() { return cardY; }

    /** Lift 0..1 (a little past 1 for a moment as it lands); drives scale and shadow. */
    public float lift() { return phase == Phase.IDLE ? 0f : lift.value(); }

    /** Card scale for the current lift. */
    public float scale() { return 1f + (Motion.DRAG_LIFT_SCALE - 1f) * lift(); }

    /** Row {@code i}'s displacement from its layout slot (dragging: pre-commit order; settling: committed order). */
    public float offset(int i) {
        return phase == Phase.IDLE || i < 0 || i >= count ? 0f : rows[i].value();
    }

    /** True for the slot the floating card occupies: draw the card there instead of the row. */
    public boolean hides(int i) {
        return phase != Phase.IDLE && i == cardIndex;
    }

    /** Drop-in range for {@code from}: the movable run between fixed rows. */
    public static int[] range(int count, int from, java.util.function.IntPredicate fixed) {
        int lo = from, hi = from;
        while (lo > 0 && !fixed.test(lo - 1)) lo--;
        while (hi < count - 1 && !fixed.test(hi + 1)) hi++;
        return new int[]{lo, hi};
    }
}
