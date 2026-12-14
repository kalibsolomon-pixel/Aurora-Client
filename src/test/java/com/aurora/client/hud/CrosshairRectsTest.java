package com.aurora.client.hud;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CrosshairRectsTest {
    private static int[] coverage(int[] rects, int w, int h) {
        int[] covered = new int[w * h];
        for (int i = 0; i < rects.length; i += 4) {
            for (int y = rects[i + 1]; y < rects[i + 3]; y++)
                for (int x = rects[i]; x < rects[i + 2]; x++) covered[y * w + x]++;
        }
        return covered;
    }

    private static boolean[] grid(String... rows) {
        boolean[] pixels = new boolean[rows.length * rows[0].length()];
        for (int y = 0; y < rows.length; y++)
            for (int x = 0; x < rows[y].length(); x++) pixels[y * rows[0].length() + x] = rows[y].charAt(x) == '#';
        return pixels;
    }

    /** An inverting blend flips a pixel per cover, so every lit cell must be covered exactly once. */
    @Test void rectanglesCoverEachLitCellOnce() {
        Random random = new Random(5);
        for (int round = 0; round < 3000; round++) {
            int w = random.nextInt(1, 34), h = random.nextInt(1, 34);
            boolean[] pixels = new boolean[w * h];
            double density = random.nextDouble();
            for (int i = 0; i < pixels.length; i++) pixels[i] = random.nextDouble() < density;
            int[] covered = coverage(CrosshairRenderer.customRects(pixels, w, h), w, h);
            for (int i = 0; i < pixels.length; i++) assertEquals(pixels[i] ? 1 : 0, covered[i], "round " + round + " cell " + i);
        }
    }

    @Test void translucentCrossesCoverEveryJointOnlyOnceAndKeepTheChosenGap() {
        for (int thick = 1; thick <= 6; thick++) {
            for (int size : new int[]{1, 5, 20}) {
                for (int gap = 0; gap <= 10; gap++) {
                    int[] rects = CrosshairRenderer.crossRects(size, thick, gap);
                    int span = CrosshairGeometry.span(null, size, thick, gap);
                    for (int i = 0; i < rects.length; i++) {
                        rects[i] += span / 2;
                        assertTrue(rects[i] >= 0 && rects[i] <= span);
                    }
                    int[] pixels = coverage(rects, span, span);
                    for (int y = 0; y < span; y++) {
                        for (int x = 0; x < span; x++) {
                            assertTrue(pixels[y * span + x] <= 1);
                            assertEquals(pixels[y * span + x], pixels[x * span + y]);
                            assertEquals(pixels[y * span + x], pixels[y * span + span - 1 - x]);
                        }
                    }
                    assertEquals(gap == 0 ? 1 : 0, pixels[(span / 2) * span + span / 2]);
                    int armTop = span / 2 - size - gap;
                    assertEquals(1, pixels[armTop * span + span / 2]);
                }
            }
        }
    }

    @Test void thinArmsAndSingleCellsSurviveReductionAcrossPixelSeams() {
        int[] arms = CrosshairRenderer.crossRects(20, 1, 10);
        var runs = CrosshairRaster.downsample(arms, 0.5, 0.5, 0.5);
        assertEquals(80 * 0.25, runs.stream().mapToInt(r -> r.width() * r.height() * r.alpha()).sum() / 255.0, 0.2);
        var single = CrosshairRaster.downsample(new int[]{5, 5, 6, 6}, 5.5, 5.5, 0.5);
        assertEquals(1, single.size());
        for (var run : single) {
            assertEquals(-1, run.y());
            assertEquals(2, run.height());
            assertEquals(-1, run.x());
            assertEquals(2, run.width());
            assertEquals(16, run.alpha());
        }
    }

    @Test void theOwnersCrosshairsNeedFewerFills() {
        boolean[] plus = grid(".............", ".............", "......#......", "......#......", "......#......",
                "......#......", "..#########..", "......#......", "......#......", "......#......", "......#......",
                ".............", ".............");
        assertEquals(3 * 4, CrosshairRenderer.customRects(plus, 13, 13).length, "two arms and the bar");
        boolean[] indicator = grid(".............", ".............", "......#......", "...##.#.##...", "...#..#..#...",
                "......#......", "..#########..", "......#......", "...#..#..#...", "...##.#.##...", "......#......",
                ".............", ".............");
        int fills = CrosshairRenderer.customRects(indicator, 13, 13).length / 4;
        assertTrue(fills < 17, "fewer fills than the 17 row runs: " + fills);
    }
}
