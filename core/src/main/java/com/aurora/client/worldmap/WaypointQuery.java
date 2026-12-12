package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig.Waypoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;

/** Bounded nearest-first selection shared by all marker presentations. No mutation. */
public final class WaypointQuery {
    public static final int MAX_MARKERS = 256;
    private WaypointQuery() {}

    public static double distanceSquared(Waypoint waypoint, double x, double z) {
        double dx = waypoint.x + .5 - x, dz = waypoint.z + .5 - z;
        return dx * dx + dz * dz;
    }

    public static boolean visible(Waypoint w, String dimension, Set<String> hidden) {
        return shown(w, hidden) && dimension.equals(w.dimension);
    }

    public static boolean shown(Waypoint w, Set<String> hidden) {
        return w != null && w.visible && (hidden == null || !hidden.contains(w.group));
    }

    /** Other dimensions have no meaningful distance from the player. */
    public static Comparator<Waypoint> byDistance(String dimension, double x, double z) {
        return Comparator.comparingDouble((Waypoint w) -> dimension.equals(w.dimension)
                        ? distanceSquared(w, x, z) : Double.POSITIVE_INFINITY)
                .thenComparing(w -> w.dimension)
                .thenComparing(w -> w.name, String.CASE_INSENSITIVE_ORDER);
    }

    public static List<Waypoint> select(List<Waypoint> source, String dimension,
            Set<String> hidden, String selectedId, double x, double z, double radius, int cap) {
        if (source.isEmpty()) return List.of();
        double radiusSquared = radius * radius;
        return select(source, dimension, hidden, selectedId, x, z, cap,
                w -> distanceSquared(w, x, z) <= radiusSquared);
    }

    /** Keep the marker budget for the exposed map, including partially visible icons at its edges. */
    public static List<Waypoint> inView(List<Waypoint> source, String dimension, Set<String> hidden,
            String selectedId, MapViewport viewport, int width, int height, int top, int bottom, int margin, int cap) {
        double left = viewport.worldX(-margin, width), right = viewport.worldX(width + margin, width);
        double north = viewport.worldZ(top - margin, height), south = viewport.worldZ(bottom + margin, height);
        return select(source, dimension, hidden, selectedId, viewport.x, viewport.z, cap,
                w -> w.x + .5 >= left && w.x + .5 < right && w.z + .5 >= north && w.z + .5 < south);
    }

    private static List<Waypoint> select(List<Waypoint> source, String dimension,
            Set<String> hidden, String selectedId, double x, double z, int cap, Predicate<Waypoint> inside) {
        if (source.isEmpty()) return List.of();
        int limit = MapTransform.bounded(cap, 1, MAX_MARKERS);
        Comparator<Waypoint> nearest = Comparator
                .comparingInt((Waypoint w) -> w.id != null && w.id.equals(selectedId) ? 0 : 1)
                .thenComparingDouble(w -> distanceSquared(w, x, z))
                .thenComparing(w -> w.id == null ? "" : w.id);
        PriorityQueue<Waypoint> queue = new PriorityQueue<>(limit, nearest.reversed());
        for (Waypoint w : source) {
            if (!visible(w, dimension, hidden) || !inside.test(w)) continue;
            if (queue.size() < limit) queue.add(w);
            else if (nearest.compare(w, queue.peek()) < 0) { queue.poll(); queue.add(w); }
        }
        List<Waypoint> result = new ArrayList<>(queue);
        result.sort(nearest);
        return List.copyOf(result);
    }
}
