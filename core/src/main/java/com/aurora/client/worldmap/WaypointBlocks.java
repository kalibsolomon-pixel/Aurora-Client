package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.config.AuroraConfig.WaypointDisplay;
import java.util.LinkedHashSet;
import java.util.List;

/** Immutable extra floor tiles relative to one navigation anchor. Safe to share with async saves. */
public record WaypointBlocks(List<Offset> offsets) {
    public static final int LIMIT = 64;
    public record Offset(int x, int y, int z) {}

    // Gson uses this constructor too. Bound malformed data before it reaches the renderer.
    public WaypointBlocks {
        var distinct = new LinkedHashSet<Offset>();
        if (offsets != null) for (Offset o : offsets) {
            if (o == null || (o.x == 0 && o.y == 0 && o.z == 0)) continue;
            if (Math.abs((long) o.x) > 60_000_000 || Math.abs((long) o.z) > 60_000_000
                    || Math.abs((long) o.y) > 4096) continue;
            distinct.add(o);
            if (distinct.size() == LIMIT - 1) break;
        }
        offsets = List.copyOf(distinct);
    }

    /** Samples targeted blocks at tick boundaries. Never fill the gaps across jumps or teleports. */
    public static final class Capture {
        private final String dimension;
        private Waypoint point;
        private final LinkedHashSet<Offset> tiles = new LinkedHashSet<>();
        private int lastX, lastY, lastZ;

        public Capture(String dimension) { this.dimension = dimension; }

        public Capture(int x, int y, int z, String dimension) {
            this(dimension);
            visit(x, y, z);
        }

        public void visit(int x, int y, int z) {
            if (tiles.size() == LIMIT - 1 || (point != null && x == lastX && y == lastY && z == lastZ)) return;
            if (point == null) point = new Waypoint("Waypoint", x, y, z, dimension, 0xFFFFAA00);
            lastX = x;
            lastY = y;
            lastZ = z;
            if (x == point.x && y == point.y && z == point.z) return;
            if (tiles.add(new Offset(x - point.x, y - point.y, z - point.z))) {
                point.blocks = new WaypointBlocks(List.copyOf(tiles));
            }
        }

        public Waypoint preview() { return point; }

        public Waypoint finish(WaypointDisplay global) {
            if (point == null) return null; // The key was released without ever targeting a block.
            // An explicitly recorded shape should be visible even with the factory beam setting.
            if (point.blocks != null && global == WaypointDisplay.BEAM) point.display = WaypointDisplay.BOTH;
            return point;
        }
    }
}
