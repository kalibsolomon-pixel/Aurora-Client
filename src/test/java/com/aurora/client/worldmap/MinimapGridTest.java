package com.aurora.client.worldmap;

import com.aurora.client.ui.util.UiLayerCache;
import com.mojang.blaze3d.platform.NativeImage;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MinimapGridTest {
    private static int color(int x, int z) { return 0xFF000000 | ((x * 73856093) ^ (z * 19349663)) & 0xFFFFFF; }

    @Test void movingReusesOverlapAndMatchesAFreshSample() {
        AtomicInteger calls = new AtomicInteger();
        MinimapGrid.Sampler sampler = (x, z) -> { calls.incrementAndGet(); return color(x, z); };
        MinimapGrid moved = new MinimapGrid();
        moved.reset(9, -4, 7, sampler);
        int[][] steps = {{1, 0}, {0, -1}, {-3, 2}, {2, 2}, {0, 0}, {-8, 0}, {20, -20}};
        int ox = -4, oz = 7;
        for (int[] step : steps) {
            ox += step[0]; oz += step[1];
            calls.set(0);
            boolean updated = moved.moveTo(ox, oz, sampler);
            assertEquals(step[0] != 0 || step[1] != 0, updated);
            int dx = Math.abs(step[0]), dz = Math.abs(step[1]);
            int expectedSamples = dx >= 9 || dz >= 9 ? 81 : 81 - (9 - dx) * (9 - dz);
            assertEquals(expectedSamples, calls.get(), "only newly exposed cells are sampled");
            MinimapGrid fresh = new MinimapGrid();
            fresh.reset(9, ox, oz, MinimapGridTest::color);
            assertArrayEquals(fresh.cells(), moved.cells());
        }
    }

    @Test void allOverlappingMovesReuseOneArrayAndSampleInRowOrder() {
        var grid = new MinimapGrid();
        int n = 11;
        for (int dz = 1 - n; dz < n; dz++) {
            for (int dx = 1 - n; dx < n; dx++) {
                grid.reset(n, 0, 0, MinimapGridTest::color);
                int[] storage = grid.cells();
                var visited = new java.util.ArrayList<Integer>();
                grid.moveTo(dx, dz, (x, z) -> {
                    visited.add(color(x, z));
                    return color(x, z);
                });
                assertSame(storage, grid.cells());
                var expected = new java.util.ArrayList<Integer>();
                for (int j = 0; j < n; j++) {
                    for (int i = 0; i < n; i++) {
                        int x = i + dx, z = j + dz;
                        assertEquals(color(x, z), storage[j * n + i]);
                        if (x < 0 || x >= n || z < 0 || z >= n) expected.add(color(x, z));
                    }
                }
                assertEquals(expected, visited);
            }
        }
    }

    @Test void interruptedMoveInvalidatesTheGridAndReleaseDropsItsStorage() {
        var grid = new MinimapGrid();
        grid.reset(9, 0, 0, MinimapGridTest::color);
        assertThrows(IllegalArgumentException.class, () -> grid.moveTo(1, -1, (x, z) -> {
            throw new IllegalArgumentException("failed sample");
        }));
        assertFalse(grid.valid());
        grid.reset(9, 0, 0, MinimapGridTest::color);
        assertTrue(grid.valid());
        grid.invalidate();
        assertFalse(grid.valid());
        assertEquals(0, grid.size());
        assertEquals(0, grid.cells().length);
    }

    @Test void stationaryRefreshOnlyReportsRealChangesAndKeepsTheGridAligned() {
        var grid = new MinimapGrid();
        assertThrows(IllegalStateException.class, () -> grid.refresh(MinimapGridTest::color));
        grid.reset(7, -9, 12, MinimapGridTest::color);
        var storage = grid.cells();
        assertFalse(grid.refresh(MinimapGridTest::color));
        // Identical changes in opposite corners must not cancel each other.
        MinimapGrid.Sampler corners = (x, z) -> color(x, z)
                ^ ((x == -9 && z == 12 || x == -3 && z == 18) ? 0x01000000 : 0);
        assertTrue(grid.refresh(corners));
        var reference = new MinimapGrid();
        reference.reset(7, -9, 12, corners);
        assertArrayEquals(reference.cells(), grid.cells());
        assertSame(storage, grid.cells());
        assertFalse(grid.refresh(corners));
        assertTrue(grid.refresh(MinimapGridTest::color));
        assertThrows(IllegalArgumentException.class, () -> grid.refresh((x, z) -> {
            throw new IllegalArgumentException("failed sample");
        }));
        assertFalse(grid.valid());
    }

    @Test void movingRequiresAnInitialSample() {
        assertThrows(IllegalStateException.class, () -> new MinimapGrid().moveTo(0, 0, MinimapGridTest::color));
    }

    @Test void affineResampleFollowsSubPixelTranslationAndRotation() throws Exception {
        int n = 5;
        int[] grid = new int[n * n];
        for (int i = 0; i < grid.length; i++) grid[i] = 0xFF000000 | i;
        UiLayerCache cache = new UiLayerCache();
        try {
            cache.ensureSize(8, 8);
            double angle = .3, step = .4;
            double cos = Math.cos(angle), sin = Math.sin(angle);
            double u0 = 1.15, v0 = .9;
            cache.writeAffineAbgr(grid, n, u0, v0, step * cos, step * sin, -step * sin, step * cos, 0x80, 0x00ABCDEF);
            var field = UiLayerCache.class.getDeclaredField("image"); field.setAccessible(true);
            int[] out = ((NativeImage) field.get(cache)).getPixelsABGR();
            for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
                double u = u0 + x * step * cos - y * step * sin, v = v0 + x * step * sin + y * step * cos;
                int expected = u < 0 || v < 0 || u >= n || v >= n ? 0x00ABCDEF
                        : grid[(int) Math.floor(v) * n + (int) Math.floor(u)] & 0xFFFFFF;
                assertEquals(0x80000000 | expected, out[y * 8 + x], "pixel " + x + "," + y);
            }
        } finally { cache.dispose(); }
    }

    @Test void rotatedRowsMatchSteppedCoordinatesEvenAtRoundedEndpoints() throws Exception {
        var cache = new UiLayerCache();
        var random = new java.util.Random(411);
        int w = 101, h = 47, n = 89;
        int[] grid = random.ints(n * n).toArray();
        int outside = 0x69123456;
        try {
            cache.ensureSize(w, h);
            var field = UiLayerCache.class.getDeclaredField("image");
            field.setAccessible(true);
            for (int i = 0; i < 120; i++) {
                double u0 = random.nextDouble(-2, n + 2), v0 = random.nextDouble(-2, n + 2);
                double du = random.nextDouble(-1, 1), dv = random.nextDouble(-1, 1);
                // Put an endpoint exactly on or one rounding step from a boundary.
                if (i % 3 == 0) du = (n - u0) / (w - 1);
                if (i % 4 == 0) dv = -v0 / (w - 1);
                if (i % 5 == 0) du = Math.nextUp(du);
                if (i % 7 == 0) dv = Math.nextDown(dv);
                cache.writeAffineAbgr(grid, n, u0, v0, du, dv, -dv, du, 0x69, outside);
                int[] result = ((NativeImage) field.get(cache)).getPixelsABGR();
                for (int y = 0; y < h; y++) {
                    double u = u0 - y * dv, v = v0 + y * du;
                    for (int x = 0; x < w; x++, u += du, v += dv) {
                        int expected = u < 0 || v < 0 || u >= n || v >= n
                                ? outside : 0x69000000 | (grid[(int) v * n + (int) u] & 0xffffff);
                        assertEquals(expected, result[y * w + x]);
                    }
                }
            }
        } finally { cache.dispose(); }
    }

    @Test void northUpRepaintMatchesAffineSteppingAtCellAndGridEdges() throws Exception {
        int[] grid = {1, 2, 3, 4, 5, 6, 7, 8, 9};
        UiLayerCache cache = new UiLayerCache();
        try {
            cache.ensureSize(41, 27);
            var field = UiLayerCache.class.getDeclaredField("image");
            field.setAccessible(true);
            for (double step : new double[]{0.1, 0.25, 1.0, -0.3}) {
                double start = step > 0 ? -0.15 : 3.25;
                cache.writeAffineAbgr(grid, 3, start, start, step, 0, -0.0, step, 137, 42);
                int[] result = ((NativeImage) field.get(cache)).getPixelsABGR();
                for (int y = 0; y < 27; y++) {
                    double v = start + y * step, u = start;
                    for (int x = 0; x < 41; x++, u += step) {
                        int color = u < 0 || v < 0 || u >= 3 || v >= 3 ? 42 : grid[(int)v * 3 + (int)u];
                        assertEquals(137 << 24 | color, result[y * 41 + x]);
                    }
                }
            }
        } finally { cache.dispose(); }
    }
}
