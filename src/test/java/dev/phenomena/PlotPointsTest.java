package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.gui.ui.PlotPoints;
import dev.phenomena.gui.ui.TrendLine;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PlotPointsTest {
  @Test void trendSelectionPreservesIndicesAcrossGapsAndDenseColumns() {
    double[] values = {Double.NaN, 1, Double.NaN, 4, Double.NaN};
    assertEquals(1, TrendLine.step(values, -1, 1));
    assertEquals(3, TrendLine.step(values, -1, -1));
    assertEquals(3, TrendLine.step(values, 1, 1));
    assertEquals(1, TrendLine.step(values, 3, -1));
    assertEquals(3, TrendLine.step(values, 3, 1));
    assertEquals(-1, TrendLine.step(new double[]{Double.NaN}, -1, -1));
    var points = new PlotPoints(120, 3);
    points.add(15, 42, 0, 1);
    points.add(16, 38, 0, 3);
    points.add(16, 22, 0, 4);
    assertEquals(4, points.sample(points.nearestColumn(16)));
    assertEquals(1, points.sample(points.nearestColumn(14)));
    assertEquals(-1, points.nearestColumn(23));
  }

  @Test void cachedLinesHaveContinuousCoverageAtBothScales() {
    for (float scale : new float[]{1.5f, 2f}) {
      for (boolean steep : new boolean[]{true, false}) {
        for (boolean rising : new boolean[]{true, false}) {
          var covered = new java.util.BitSet();
          int from = rising ? 10 : 48, to = rising ? 48 : 10;
          TrendLine.draw((x, y, x2, y2, color) -> {
            assertTrue((color >>> 24) > 0);
            assertEquals(0x345678, color & 0xffffff);
            covered.set(steep ? y : x);
          }, scale, steep ? from : 8, steep ? 8 : from, steep ? to : 80, steep ? 80 : to, 0xff345678);
          assertTrue(covered.nextClearBit((int) (9 * scale)) >= 80 * scale);
        }
      }
    }
  }

  @Test void sparseAndUnsortedSamplesMatchAnExhaustiveSearch() {
    var points = new PlotPoints(140, 800);
    assertEquals(-1, points.nearest(0, 0));
    var random = new Random(42);
    int[] xs = new int[800], ys = new int[800];
    for (int i = 0; i < xs.length; i++) {
      xs[i] = random.nextInt(140);
      ys[i] = random.nextInt(75);
      points.add(xs[i], ys[i], i / 400, i % 400);
    }
    for (int x = 0; x < 140; x++) {
      for (int y = 0; y < 75; y += 5) {
        int expected = -1, best = 14;
        for (int i = 0; i < xs.length; i++) {
          int d = 2 * Math.abs(xs[i] - x) + Math.abs(ys[i] - y);
          if (d < best) {
            best = d;
            expected = i;
          }
        }
        int point = points.nearest(x, y);
        assertEquals(expected, point);
        if (point >= 0) {
          assertEquals(expected / 400, points.series(point));
          assertEquals(expected % 400, points.sample(point));
        }
      }
    }
  }

  @Test void overlappingPointsKeepTheirOriginalPriorityAndHoverIsBounded() {
    var points = new PlotPoints(80, 2);
    points.add(2, 3, 0, 1);
    points.add(2, 3, 1, 0);
    assertEquals(0, points.nearest(2, 3));
    assertEquals(-1, points.nearest(9, 3));
    assertEquals(-1, points.nearest(2, 17));
  }
}
