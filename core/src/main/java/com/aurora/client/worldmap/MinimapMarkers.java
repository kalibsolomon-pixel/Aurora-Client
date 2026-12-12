package com.aurora.client.worldmap;

import java.util.Arrays;

/** Reused, map-local geometry. Offer pins in navigation/nearest order, paint in reverse. */
public final class MinimapMarkers {
    private static final int CELL = 8, STRIDE = 256 / CELL;
    private final int[] rim = new int[STRIDE * STRIDE];
    private final int[] x = new int[WaypointQuery.MAX_MARKERS], y = new int[WaypointQuery.MAX_MARKERS];
    private final int[] distance = new int[WaypointQuery.MAX_MARKERS];
    private final MarkerLabelLayout labels = new MarkerLabelLayout();
    private int size;
    private int destination;
    private boolean circle;

    public void reset(int size, boolean circle, boolean arrow) {
        this.size = size;
        this.circle = circle;
        destination = -1;
        Arrays.fill(rim, 0);
        labels.reset();
        if (arrow) labels.reserve(size / 2f - 6, size / 2f - 6, 12, 12);
    }

    public int x(int i) { return x[i]; }
    public int y(int i) { return y[i]; }
    public int distance(int i) { return distance[i]; }
    public boolean shown(int i) { return distance[i] >= 0; }

    /** Negative distance marks a duplicate rim pin, zero is an in-view icon. */
    public void project(int i, double sx, double sy, double blocksPerPixel, boolean selected) {
        if (selected) destination = i;
        double clamp = MapTransform.clampScale(sx, sy, size * .5 - (selected ? 7 : 6), circle);
        int px = x[i] = (int) Math.round(size * .5 + sx * clamp);
        int py = y[i] = (int) Math.round(size * .5 + sy * clamp);
        distance[i] = 0;
        if (clamp < 1) {
            if (nearPin(px, py)) {
                distance[i] = -1;
                return;
            }
            rim[py / CELL * STRIDE + px / CELL] = i + 1;
            distance[i] = (int) Math.round(Math.hypot(sx, sy) * blocksPerPixel);
        }
        int r = selected ? 6 : 4;
        labels.reserve(px - r, py - r, 2 * r, 2 * r);
    }

    /** Only adjacent cells can overlap. The first pin in each cell owns it. */
    public boolean nearPin(int px, int py) {
        int cx = px / CELL, cy = py / CELL;
        for (int row = Math.max(0, cy - 1); row <= Math.min(STRIDE - 1, cy + 1); row++) {
            for (int col = Math.max(0, cx - 1); col <= Math.min(STRIDE - 1, cx + 1); col++) {
                int i = rim[row * STRIDE + col] - 1;
                if (i >= 0 && Math.abs(x[i] - px) < CELL && Math.abs(y[i] - py) < CELL) return true;
            }
        }
        return false;
    }

    public void reserveCompass(int cx, int cy, int width, int height) {
        labels.reserve(cx - width * .5f - 2, cy - 6, width + 4, height + 4);
    }

    public boolean compassBlocked(int cx, int cy) {
        return nearPin(cx, cy) || (destination >= 0
                && Math.abs(x[destination] - cx) < 11 && Math.abs(y[destination] - cy) < 11);
    }

    /** Walk inward along the bearing, testing the entire text box against the mask and overlays. */
    public boolean placeDistance(int i, int width, int height) {
        float half = size * .5f, dx = x[i] - half, dy = y[i] - half;
        float length = (float) Math.hypot(dx, dy);
        float w = width + 4, h = height + 2;
        for (float inset = 10; inset < length && inset <= 44; inset += 4) {
            float cx = half + dx * (1 - inset / length), cy = half + dy * (1 - inset / length);
            if (tryLabel(cx, cy, w, h)) return true;
        }
        // A compass letter may fill the entire gap between a pin and the player.
        // Try either side of that letter without moving the actual pin.
        for (int side = -1; side <= 1; side += 2) {
            float cx = x[i] - Math.signum(dx) * (w / 2 + 4);
            float cy = y[i] - Math.signum(dy) * (h / 2 + 4);
            if (Math.abs(dx) > Math.abs(dy)) cy += side * (h + 5);
            else cx += side * (w / 2 + 10);
            if (tryLabel(cx, cy, w, h)) return true;
        }
        return false;
    }

    private boolean tryLabel(float cx, float cy, float w, float h) {
        float half = size * .5f;
        float farX = Math.abs(cx - half) + w / 2, farY = Math.abs(cy - half) + h / 2;
        if (circle && farX * farX + farY * farY > (half - 2) * (half - 2)) return false;
        return labels.place(cx, cy + h / 2, w, h, size, size);
    }

    public float labelX() { return labels.centerX(); }
    public float labelBottom() { return labels.bottomY() - 1; }
}
