package com.aurora.client.ui.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Rows a rounded shape only partly covers (fractional device sizes) used to fall back to
 * full-width spans: a flat line under the shape with square corners, and a short tick inside an
 * outline. Seen on the Keystrokes Space key at a 2.45 HUD density (2026-11-14).
 */
class ShapeRasterizerEdgeTest {
    private static final float GUI = 2f;

    @Test void templateEdgesMirrorAtFractionalMenuScales() {
        for (int quarter = 4; quarter <= 20; quarter++) {
            float scale = quarter / 4f;
            for (int[] size : new int[][]{{42, 18, 4}, {90, 20, 10}, {3, 14, 1}, {120, 34, 7}, {7, 7, 4}}) {
                int w = size[0], h = size[1], r = size[2];
                int start = Math.round(2 * scale);
                int width = Math.round((w + 2) * scale) - start;
                int height = Math.round((h + 2) * scale) - start;
                for (boolean stroke : new boolean[]{true, false}) {
                    int[][] pixels = new int[height][width];
                    com.aurora.client.port.DrawSurface paint = (x, y, right, bottom, color) -> {
                        assertTrue(x >= start && y >= start && right <= start + width && bottom <= start + height,
                                "Span protrudes beyond the snapped bounds");
                        for (int j = y; j < bottom; j++) for (int i = x; i < right; i++) {
                            assertTrue(pixels[j - start][i - start] == 0, "Overlapping edge coverage");
                            pixels[j - start][i - start] = color >>> 24;
                        }
                    };
                    if (stroke) ShapeRasterizer.drawRoundedOutlineAA(paint, scale, 2, 2, w, h, r, 1, -1);
                    else ShapeRasterizer.drawRoundedRectAA(paint, scale, 2, 2, w, h, r, -1);
                    String message = w + "x" + h + " at " + scale + " stroke=" + stroke;
                    for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                        int a = pixels[y][x];
                        assertTrue(a == pixels[height - y - 1][x] && a == pixels[y][width - x - 1], message);
                        if (!stroke && x < width / 2) assertTrue(a <= pixels[y][x + 1], message);
                    }
                    assertTrue(pixels[0][width / 2] > 0, message);
                }
            }
        }
    }

    @Test void translucentGroupPaintsEachInteriorScanlineExactlyOnce() {
        for (float scale : new float[]{1.25f, 1.5f, 1.75f, 2f, 2.25f}) {
            for (int height : new int[]{31, 34, 115, 116}) {
                int[] coverage = new int[(int) Math.ceil(height * scale)];
                int center = Math.round(100 * scale);
                ShapeRasterizer.drawRoundedRectAA((x, y, right, bottom, ink) -> {
                    if (x <= center && center < right) {
                        for (int i = y; i < bottom; i++) coverage[i]++;
                    }
                }, scale, 0, 0, 200, height, 7, 0x10ffffff);
                for (int i = 0; i < coverage.length - 1; i++) {
                    assertTrue(coverage[i] == 1, "height " + height + " scale " + scale + " row " + i);
                }
            }
        }
    }

    @Test void bottomRowsFollowTheArcAtFractionalDensities() {
        for (float density = 2f; density <= 4.01f; density += 0.05f)
            for (int[] size : new int[][]{{72, 16}, {22, 22}}) {
                float f = density / GUI, x = f, y = f, w = size[0] * f, h = size[1] * f, r = 5 * f;
                int cols = Math.round((size[0] + 2) * density) + 2, rows = Math.round((size[1] + 2) * density) + 2;
                int[][] outline = new int[rows][cols], filled = new int[rows][cols];
                ShapeRasterizer.drawRoundedOutlineAA(sink(outline), GUI, x, y, w, h, r, f, 0xFFFFFFFF);
                ShapeRasterizer.drawRoundedRectAA(sink(filled), GUI, x, y, w, h, r, 0xFFFFFFFF);
                int bottom = (int) Math.ceil((y + h) * GUI);
                int corner = (int) Math.floor((x + r * 0.3f) * GUI) - 1;
                String at = "density " + density + " size " + size[0] + "x" + size[1];
                for (int[][] g : new int[][][]{outline, filled}) {
                    for (int row = bottom; row < rows; row++)
                        for (int col = 0; col < cols; col++) assertTrue(g[row][col] == 0, at + ": row " + row + " past the bottom edge");
                    assertTrue(g[bottom - 1][corner] == 0, at + ": square bottom corner");
                }
                // Body rows of the outline carry only its side strips.
                int body0 = (int) Math.ceil((y + r) * GUI) + 1, body1 = (int) Math.floor((y + h - r) * GUI) - 1;
                for (int row = body0; row <= body1; row++)
                    for (int col = cols / 3; col < 2 * cols / 3; col++)
                        assertTrue(outline[row][col] == 0, at + ": stray span in body row " + row);
            }
    }

    private static com.aurora.client.port.DrawSurface sink(int[][] grid) {
        return (x1, y1, x2, y2, argb) -> {
            for (int row = Math.max(0, y1); row < Math.min(grid.length, y2); row++)
                for (int col = Math.max(0, x1); col < Math.min(grid[0].length, x2); col++) grid[row][col]++;
        };
    }
}
