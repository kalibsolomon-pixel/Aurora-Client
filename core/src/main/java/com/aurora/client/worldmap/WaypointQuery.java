package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig.Waypoint;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Bounded nearest-first selection shared by all marker presentations. No mutation. */
public final class WaypointQuery {
    public static final int MAX_MARKERS = 256;
    private static final ThreadLocal<double[]> SCRATCH_DISTS = ThreadLocal.withInitial(() -> new double[MAX_MARKERS]);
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
        return selectBounded(source, dimension, hidden, selectedId, x, z, cap,
                true, radius * radius, 0, 0, 0, 0);
    }

    /** Keep the marker budget for the exposed map, including partially visible icons at its edges. */
    public static List<Waypoint> inView(List<Waypoint> source, String dimension, Set<String> hidden,
            String selectedId, MapViewport viewport, int width, int height, int top, int bottom, int margin, int cap) {
        if (source.isEmpty()) return List.of();
        double left = viewport.worldX(-margin, width), right = viewport.worldX(width + margin, width);
        double north = viewport.worldZ(top - margin, height), south = viewport.worldZ(bottom + margin, height);
        return selectBounded(source, dimension, hidden, selectedId, viewport.x, viewport.z, cap,
                false, 0, left, right, north, south);
    }

    private static List<Waypoint> selectBounded(List<Waypoint> source, String dimension,
            Set<String> hidden, String selectedId, double x, double z, int cap,
            boolean radial, double radiusSquared, double left, double right, double north, double south) {
        int n = source.size();
        int limit = MapTransform.bounded(cap, 1, MAX_MARKERS);
        int capacity = Math.min(n, limit);
        boolean checkHidden = hidden != null && !hidden.isEmpty();
        boolean hideEmptyGroup = checkHidden && hidden.contains("");

        Waypoint first = null;
        double firstScore = 0;
        Waypoint[] heap = null;
        double[] scores = null;
        int count = 0;
        boolean heapified = false;

        for (int i = 0; i < n; i++) {
            Waypoint w = source.get(i);
            if (w == null || !w.visible || !dimension.equals(w.dimension)) continue;
            if (checkHidden) {
                String g = w.group;
                if (g == null || g.isEmpty()) {
                    if (hideEmptyGroup) continue;
                } else if (hidden.contains(g)) {
                    continue;
                }
            }
            double wx = w.x + .5, wz = w.z + .5;
            double dx = wx - x, dz = wz - z;
            double d2 = dx * dx + dz * dz;
            if (radial) {
                if (d2 > radiusSquared) continue;
            } else {
                if (wx < left || wx >= right || wz < north || wz >= south) continue;
            }
            // Pinned destination sorts before every non-negative squared distance without per-compare String.equals.
            double score = (selectedId != null && selectedId.equals(w.id)) ? -1.0 : d2;
            if (count == 0) {
                first = w;
                firstScore = score;
                count = 1;
                if (limit == 1) heapified = true;
            } else if (count < limit) {
                if (heap == null) {
                    heap = new Waypoint[capacity];
                    scores = SCRATCH_DISTS.get();
                    heap[0] = first;
                    scores[0] = firstScore;
                }
                heap[count] = w;
                scores[count] = score;
                count++;
                if (count == limit && i + 1 < n) {
                    buildMaxHeap(heap, scores, count, x, z);
                    heapified = true;
                }
            } else if (limit == 1) {
                if (isWorse(first, firstScore, w, score, x, z)) {
                    first = w;
                    firstScore = score;
                }
            } else {
                if (score > scores[0]) continue;
                if (isWorse(heap[0], scores[0], w, score, x, z)) {
                    heap[0] = w;
                    scores[0] = score;
                    siftDownMax(heap, scores, 0, count, x, z);
                }
            }
        }

        if (count == 0) return List.of();
        if (count == 1) return List.of(first);

        if (heapified) {
            // In-place heapsort from the already-built max-heap yields ascending nearest-first order.
            for (int end = count - 1; end > 0; end--) {
                Waypoint tw = heap[0]; heap[0] = heap[end]; heap[end] = tw;
                double td = scores[0]; scores[0] = scores[end]; scores[end] = td;
                siftDownMax(heap, scores, 0, end, x, z);
            }
        } else if (count <= 24) {
            for (int i = 1; i < count; i++) {
                Waypoint kw = heap[i];
                double kd = scores[i];
                int j = i - 1;
                while (j >= 0 && isWorse(heap[j], scores[j], kw, kd, x, z)) {
                    heap[j + 1] = heap[j];
                    scores[j + 1] = scores[j];
                    j--;
                }
                heap[j + 1] = kw;
                scores[j + 1] = kd;
            }
        } else {
            buildMaxHeap(heap, scores, count, x, z);
            for (int end = count - 1; end > 0; end--) {
                Waypoint tw = heap[0]; heap[0] = heap[end]; heap[end] = tw;
                double td = scores[0]; scores[0] = scores[end]; scores[end] = td;
                siftDownMax(heap, scores, 0, end, x, z);
            }
        }

        Waypoint[] out = count == heap.length ? heap : Arrays.copyOf(heap, count);
        return Collections.unmodifiableList(Arrays.asList(out));
    }

    private static void buildMaxHeap(Waypoint[] heap, double[] scores, int size, double x, double z) {
        for (int i = (size >>> 1) - 1; i >= 0; i--) {
            siftDownMax(heap, scores, i, size, x, z);
        }
    }

    private static void siftDownMax(Waypoint[] heap, double[] scores, int i, int size, double x, double z) {
        Waypoint w = heap[i];
        double d = scores[i];
        int half = size >>> 1;
        while (i < half) {
            int child = (i << 1) + 1;
            int right = child + 1;
            if (right < size && isWorse(heap[right], scores[right], heap[child], scores[child], x, z)) {
                child = right;
            }
            if (!isWorse(heap[child], scores[child], w, d, x, z)) break;
            heap[i] = heap[child];
            scores[i] = scores[child];
            i = child;
        }
        heap[i] = w;
        scores[i] = d;
    }

    /** True iff {@code a} ranks strictly after {@code b} (i.e. {@code b} is closer / higher priority). */
    private static boolean isWorse(Waypoint a, double sa, Waypoint b, double sb, double x, double z) {
        if (sa != sb) return sa > sb;
        if (sa < 0.0) {
            // Two waypoints sharing the pinned ID (should not occur in valid data): tie-break by true distance.
            int order = Double.compare(distanceSquared(a, x, z), distanceSquared(b, x, z));
            if (order != 0) return order > 0;
        }
        String ia = a.id == null ? "" : a.id;
        String ib = b.id == null ? "" : b.id;
        return ia.compareTo(ib) > 0;
    }
}
