package com.aurora.client.worldmap;

import com.aurora.client.worldmap.WaypointBlocks.Offset;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;

/** Draft-only voxel strokes. The waypoint origin is fixed and never counts as an extra. */
public final class WaypointPaint {
    public enum Plane {
        FLOOR, FRONT, SIDE;

        public Offset offset(int u, int v, int layer) {
            return switch (this) {
                case FLOOR -> new Offset(u, layer, v);
                case FRONT -> new Offset(u, -v, layer);
                case SIDE -> new Offset(layer, -v, u);
            };
        }
        public int u(Offset o) { return this == SIDE ? o.z() : o.x(); }
        public int v(Offset o) { return this == FLOOR ? o.z() : -o.y(); }
        public int layer(Offset o) { return this == FLOOR ? o.y() : this == FRONT ? o.z() : o.x(); }
    }

    private final LinkedHashSet<Offset> extras = new LinkedHashSet<>();
    private final ArrayDeque<List<Offset>> history = new ArrayDeque<>();
    private List<Offset> before;
    private int lastU, lastV;

    public WaypointPaint(WaypointBlocks blocks) {
        if (blocks != null) extras.addAll(blocks.offsets());
    }

    public int count() { return 1 + extras.size(); }
    public WaypointBlocks result() { return extras.isEmpty() ? null : new WaypointBlocks(List.copyOf(extras)); }

    public void begin(int u, int v) {
        before = List.copyOf(extras);
        lastU = u;
        lastV = v;
    }

    /** Interpolate skipped mouse events in grid space, with a single undo entry per drag. */
    public void stroke(Plane plane, int layer, int u, int v, boolean erase) {
        int du = u - lastU, dv = v - lastV;
        int steps = Math.max(1, Math.max(Math.abs(du), Math.abs(dv)));
        for (int i = 1; i <= steps; i++) {
            var cell = plane.offset(lastU + Math.round((float) du * i / steps),
                    lastV + Math.round((float) dv * i / steps), layer);
            if (cell.x() == 0 && cell.y() == 0 && cell.z() == 0) continue;
            if (erase) extras.remove(cell);
            else if (count() < WaypointBlocks.LIMIT) extras.add(cell);
        }
        lastU = u;
        lastV = v;
        if (before != null && (before.size() != extras.size() || !extras.containsAll(before))) {
            remember(before);
            before = null;
        }
    }

    public void clear() {
        if (extras.isEmpty()) return;
        remember(List.copyOf(extras));
        extras.clear();
    }

    private void remember(List<Offset> old) {
        if (history.size() == 64) history.removeFirst();
        history.addLast(old);
    }

    public boolean canUndo() { return !history.isEmpty(); }

    public void undo() {
        if (!canUndo()) return;
        extras.clear();
        extras.addAll(history.removeLast());
    }
}
