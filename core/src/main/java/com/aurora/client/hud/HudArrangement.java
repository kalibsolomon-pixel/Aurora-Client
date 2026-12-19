package com.aurora.client.hud;

import java.util.ArrayDeque;
import java.util.List;

/** Geometry and gesture history independent of the screen or the live modules. */
public final class HudArrangement<T> {
    private final ArrayDeque<T> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();

    public void commit(T before, T after) {
        if (before.equals(after)) return;
        if (undo.size() == 64) undo.removeFirst();
        undo.addLast(before);
        redo.clear();
    }

    public T undo(T current) { return transfer(current, undo, redo); }
    public T redo(T current) { return transfer(current, redo, undo); }
    private T transfer(T current, ArrayDeque<T> from, ArrayDeque<T> to) {
        if (from.isEmpty()) return current;
        to.addLast(current);
        return from.removeLast();
    }

    public record Span(int start, int size) {}
    /** Sorted input. Preserve both endpoints, spreading rounding error over the gaps. */
    public static int[] distribute(List<Span> spans) {
        if (spans.size() < 3) return new int[0];
        int first = spans.getFirst().start;
        Span last = spans.getLast();
        int free = last.start + last.size - first;
        for (var span : spans) free -= span.size;
        if (free < 0) return new int[0];
        int[] positions = new int[spans.size()];
        for (int i = 0; i < positions.length; i++) {
            positions[i] = first + (int) Math.round((double) free * i / (positions.length - 1));
            first += spans.get(i).size;
        }
        return positions;
    }
}
