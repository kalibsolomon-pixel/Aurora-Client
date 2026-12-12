package dev.phenomena.gui.ui;

import com.aurora.client.port.DrawSurface;

/** One logical pixel of antialiased trend line, drawn directly into a cached plot at device scale. */
public final class TrendLine {
  private TrendLine() {}

  /** The cache records fills without the GUI pose. Walk the longer axis to keep steep segments solid. */
  public static void draw(DrawSurface pixels, float scale, int x0, int y0, int x1, int y1, int color) {
    boolean vertical = Math.abs(y1 - y0) > Math.abs(x1 - x0);
    double a = ((vertical ? y0 : x0) + .5) * scale;
    double b = ((vertical ? y1 : x1) + .5) * scale;
    double start = ((vertical ? x0 : y0) + .5) * scale;
    double end = ((vertical ? x1 : y1) + .5) * scale;
    if (a == b) return;
    double slope = (end - start) / (b - a);
    double radius = Math.max(1, scale) * .5 * Math.hypot(1, slope);
    int last = (int) Math.floor(Math.max(a, b));
    for (int i = (int) Math.floor(Math.min(a, b)); i <= last; i++) {
      double center = start + (i + .5 - a) * slope;
      double lo = center - radius, hi = center + radius;
      for (int j = (int) Math.floor(lo); j < hi; j++) {
        double coverage = Math.min(j + 1, hi) - Math.max(j, lo);
        int alpha = (int) Math.round((color >>> 24) * coverage);
        if (alpha == 0) continue;
        int x = vertical ? j : i, y = vertical ? i : j;
        pixels.rect(x, y, x + 1, y + 1, alpha << 24 | color & 0xffffff);
      }
    }
  }

  /** Skip missing metrics but keep original recording indices for navigation. */
  public static int step(double[] values, int current, int direction) {
    if (direction == 0) return current;
    int delta = Integer.signum(direction);
    if (current < 0 && delta < 0) current = values.length;
    for (int i = current + delta; i >= 0 && i < values.length; i += delta)
      if (Double.isFinite(values[i])) return i;
    return current == values.length ? -1 : current;
  }
}
