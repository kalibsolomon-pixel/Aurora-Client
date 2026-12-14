package com.aurora.client.worldmap;

/**
 * World-aligned colour grid behind the minimap. One cell is one sample of the
 * map engine; the grid is anchored to whole cells in world space, so moving the
 * player never changes what a cell holds — only which cells are in view.
 *
 * <p>Moving by a few cells reuses the overlap ({@link System#arraycopy}) and
 * samples just the newly exposed strips; the minimap then resamples this grid
 * per frame at device resolution with a sub-pixel affine transform, so terrain
 * glides instead of stepping at the engine sampling cadence.
 */
public final class MinimapGrid {
    /** Colour source for one world-aligned cell. */
    @FunctionalInterface
    public interface Sampler { int sample(int cellX, int cellZ); }

    private static final int[] EMPTY = new int[0];
    private int[] cells = EMPTY;
    private int n, originX, originZ;
    private boolean valid;

    public int size() { return n; }
    public int originX() { return originX; }
    public int originZ() { return originZ; }
    public boolean valid() { return valid; }
    /** Borrowed until the next move, refresh, reset or invalidation. */
    public int[] cells() { return cells; }

    /** Release the sampled terrain when the minimap is disabled or the world closes. */
    public void invalidate() {
        valid = false;
        cells = EMPTY;
        n = 0;
    }

    /** Samples every cell of an {@code n×n} grid whose first cell is {@code (ox, oz)}. */
    public void reset(int n, int ox, int oz, Sampler sampler) {
        if (n <= 0) throw new IllegalArgumentException("Grid size must be positive");
        valid = false;
        if (cells.length != n * n) cells = new int[n * n];
        this.n = n; originX = ox; originZ = oz;
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) cells[j * n + i] = sampler.sample(ox + i, oz + j);
        valid = true;
    }

    /**
     * Resample a stationary grid on a map revision. Distant chunk captures
     * advance the same revision, so only repaint if a sampled colour changed.
     */
    public boolean refresh(Sampler sampler) {
        if (!valid) throw new IllegalStateException("Grid must be reset before refreshing");
        valid = false;
        int difference = 0;
        for (int z = 0, index = 0; z < n; z++) {
            for (int x = 0; x < n; x++, index++) {
                int next = sampler.sample(originX + x, originZ + z);
                difference |= cells[index] ^ next;
                cells[index] = next;
            }
        }
        valid = true;
        return difference != 0;
    }

    /**
     * Re-anchors the grid at {@code (ox, oz)}, keeping overlapping cells.
     * Returns {@code false} when the origin is unchanged (nothing sampled).
     */
    public boolean moveTo(int ox, int oz, Sampler sampler) {
        if (!valid) throw new IllegalStateException("Grid must be reset before it can move");
        if (ox == originX && oz == originZ) return false;
        if (Math.abs((long) ox - originX) >= n || Math.abs((long) oz - originZ) >= n) {
            reset(n, ox, oz, sampler);
            return true;
        }

        // In row-major storage every retained cell moves by the same offset.
        // The copy can cross row boundaries because the exposed strips below
        // overwrite every wrapped cell. Keep the sampler's row-major order.
        valid = false; // A failed sample must not expose a partly shifted grid.
        int dx = ox - originX, dz = oz - originZ;
        int top = Math.max(0, -dz), bottom = Math.min(n, n - dz);
        if (Math.abs(dx) <= n / 4) {
            int shift = dz * n + dx;
            System.arraycopy(cells, Math.max(0, shift), cells, Math.max(0, -shift), cells.length - Math.abs(shift));
        } else {
            // On wide jumps, only move the overlap. Start at the end when the
            // retained rows move down so no destination clobbers a source.
            int start = dz < 0 ? bottom - 1 : top;
            int step = dz < 0 ? -1 : 1;
            int first = Math.max(0, -dx);
            for (int j = start; j >= top && j < bottom; j += step) {
                System.arraycopy(cells, (j + dz) * n + first + dx, cells, j * n + first, n - Math.abs(dx));
            }
        }
        sampleRows(ox, oz, 0, top, 0, n, sampler);
        if (dx != 0) {
            int left = dx > 0 ? n - dx : 0;
            int right = dx > 0 ? n : -dx;
            sampleRows(ox, oz, top, bottom, left, right, sampler);
        }
        sampleRows(ox, oz, bottom, n, 0, n, sampler);
        originX = ox; originZ = oz;
        valid = true;
        return true;
    }

    private void sampleRows(int ox, int oz, int top, int bottom, int left, int right, Sampler sampler) {
        for (int j = top; j < bottom; j++) {
            for (int i = left; i < right; i++) cells[j * n + i] = sampler.sample(ox + i, oz + j);
        }
    }
}
