package dev.phenomena.gui.ui;

import java.util.Arrays;

/** Scatter plot hit testing in logical pixels. Samples need not arrive in time order. */
public final class PlotPoints {
  private static final int RADIUS = 7;
  private final int[] head, next, y, series, sample;
  private int size;

  public PlotPoints(int width, int capacity) {
    head = new int[width];
    Arrays.fill(head, -1);
    next = new int[capacity];
    y = new int[capacity];
    series = new int[capacity];
    sample = new int[capacity];
  }

  public void add(int column, int row, int group, int index) {
    next[size] = head[column];
    y[size] = row;
    series[size] = group;
    sample[size] = index;
    head[column] = size++;
  }

  /** Trends read by column. In a dense column the latest recording is on top. */
  public int nearestColumn(int x) {
    for (int dx = 0; dx < RADIUS; dx++) {
      int left = x - dx, right = x + dx;
      if (left >= 0 && left < head.length && head[left] >= 0) return head[left];
      if (right >= 0 && right < head.length && head[right] >= 0) return head[right];
    }
    return -1;
  }

  /** Same horizontal emphasis as the trend charts. Earlier samples win exact ties. */
  public int nearest(int x, int row) {
    int best = -1, distance = 2 * RADIUS;
    for (int col = Math.max(0, x - RADIUS + 1); col <= Math.min(head.length - 1, x + RADIUS - 1); col++) {
      int dx = 2 * Math.abs(col - x);
      for (int i = head[col]; i >= 0; i = next[i]) {
        int d = dx + Math.abs(y[i] - row);
        if (d < distance || (d == distance && i < best)) {
          distance = d;
          best = i;
        }
      }
    }
    return best;
  }

  public int series(int point) { return series[point]; }
  public int sample(int point) { return sample[point]; }
}
