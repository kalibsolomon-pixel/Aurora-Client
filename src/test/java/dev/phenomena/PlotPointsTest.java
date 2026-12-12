package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.gui.ui.PlotPoints;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PlotPointsTest {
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
