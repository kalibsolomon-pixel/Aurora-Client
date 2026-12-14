package com.aurora.client.util;

import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.ScreenArea;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * GUI Layering (ADR 0009): a {@code GuiRenderState} layer list that also
 * tracks the union of its elements' bounds. Queries outside the union can
 * skip the entire layer. Within the union, the first four elements use their
 * existing rectangles and additional elements use packed coordinates.
 *
 * <p>Bounds are read once, when an element is appended. Any other change to
 * the list stops the index, and {@link #indexed()} sends the caller back to
 * vanilla's own scan, so the answer is always the one vanilla would give.
 */
public final class GuiAreaList<E extends ScreenArea> extends ArrayList<E> {
    // Keep small layers inside the list object. On the usual compressed-oops
    // layout, using a count sentinel leaves room for four existing rectangles
    // without growing the object. Larger layers retain a flat, full-width scan.
    private static final int UNINDEXED = -1;
    private static final int INLINE = 4;
    private static final int COORDS = 4;
    private ScreenRectangle first, second, third, fourth;
    private int[] rects;
    private int count;
    private int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;

    public GuiAreaList() { super(INLINE); }

    @Override public boolean add(E element) {
        super.add(element);
        if (indexed()) record(element.bounds());
        return true;
    }

    private void record(ScreenRectangle bounds) {
        if (bounds == null) return;
        int l = bounds.left(), t = bounds.top(), r = bounds.right(), b = bounds.bottom();
        if (count == 0) {
            first = bounds;
            left = l; top = t; right = r; bottom = b;
            count = 1;
            return;
        }
        if (count == 1) second = bounds;
        else if (count == 2) third = bounds;
        else if (count == 3) fourth = bounds;
        else {
            int i = (count - INLINE) * COORDS;
            if (rects == null) rects = new int[8 * COORDS];
            else if (i == rects.length) rects = java.util.Arrays.copyOf(rects, i * 2);
            rects[i] = l; rects[i + 1] = t; rects[i + 2] = r; rects[i + 3] = b;
        }
        count++;
        left = Math.min(left, l); top = Math.min(top, t);
        right = Math.max(right, r); bottom = Math.max(bottom, b);
    }

    /** Whether {@link #intersects} still describes every element. */
    public boolean indexed() { return count != UNINDEXED; }

    /** {@code ScreenRectangle.intersects} against each element's bounds, as vanilla's scan tests them. */
    public boolean intersects(ScreenRectangle query) {
        int ql = query.left(), qt = query.top(), qr = query.right(), qb = query.bottom();
        if (left >= qr || right <= ql || top >= qb || bottom <= qt) return false;
        if (count == 1) return true; // The union is the only rectangle.
        // Newest first: an element usually lands on or next to what was just drawn.
        for (int i = (count - INLINE - 1) * COORDS; i >= 0; i -= COORDS) {
            if (rects[i] < qr && rects[i + 2] > ql && rects[i + 1] < qb && rects[i + 3] > qt) return true;
        }
        return (count >= 4 && fourth.intersects(query)) || (count >= 3 && third.intersects(query))
                || second.intersects(query) || first.intersects(query);
    }

    // Anything but appending (or reordering) makes the index stale.
    @Override public void add(int index, E element) { count = UNINDEXED; super.add(index, element); }
    @Override public boolean addAll(Collection<? extends E> c) { count = UNINDEXED; return super.addAll(c); }
    @Override public boolean addAll(int index, Collection<? extends E> c) { count = UNINDEXED; return super.addAll(index, c); }
    @Override public E set(int index, E element) { count = UNINDEXED; return super.set(index, element); }
    @Override public E remove(int index) { count = UNINDEXED; return super.remove(index); }
    @Override public boolean remove(Object o) { count = UNINDEXED; return super.remove(o); }
    @Override public boolean removeAll(Collection<?> c) { count = UNINDEXED; return super.removeAll(c); }
    @Override public boolean retainAll(Collection<?> c) { count = UNINDEXED; return super.retainAll(c); }
    @Override public boolean removeIf(Predicate<? super E> filter) { count = UNINDEXED; return super.removeIf(filter); }
    @Override public void replaceAll(UnaryOperator<E> operator) { count = UNINDEXED; super.replaceAll(operator); }
    @Override protected void removeRange(int from, int to) { count = UNINDEXED; super.removeRange(from, to); }
    @Override public List<E> subList(int from, int to) { count = UNINDEXED; return super.subList(from, to); }
    @Override public E removeFirst() { count = UNINDEXED; return super.removeFirst(); }
    @Override public E removeLast() { count = UNINDEXED; return super.removeLast(); }
    @Override public void addFirst(E element) { count = UNINDEXED; super.addFirst(element); }
    @Override public void addLast(E element) { count = UNINDEXED; super.addLast(element); }
    /** A copy gets its own bounds array, so later changes to either list stay apart. */
    @Override public Object clone() {
        GuiAreaList<?> copy = (GuiAreaList<?>) super.clone();
        if (rects != null) copy.rects = rects.clone();
        return copy;
    }
    @Override public void clear() {
        super.clear();
        first = second = third = fourth = null;
        count = 0;
        left = top = Integer.MAX_VALUE;
        right = bottom = Integer.MIN_VALUE;
    }
}
