package dev.phenomena.analytics;

import java.util.Arrays;

/** Pooled eligible reach. Each hit keeps the target window in force when it was recorded. */
public final class ReachDistribution {
  public static final double LOW = 2, HIGH = 4, STEP = .05;
  public static final int BINS = (int) Math.round((HIGH - LOW) / STEP) + 2;

  private final int[] counts = new int[BINS], inWindow = new int[BINS];
  private int count, within;
  private double mean, m2, absoluteError, max = Double.NaN;
  private double target = Double.NaN, tolerance = Double.NaN;
  private boolean mixed;

  ReachDistribution() {}

  // Called only while assembling an Aggregate. No per-hit objects are retained here.
  void add(double value, double center, double radius) {
    if (!Double.isFinite(value) || value < 0) return;
    if (count == 0) {
      target = center;
      tolerance = radius;
      max = value;
    } else if (center != target || radius != tolerance) mixed = true;
    int bin = bin(value);
    counts[bin]++;
    double error = Math.abs(value - center);
    if (FightAnalytics.inWindow(value, center, radius)) {
      inWindow[bin]++;
      within++;
    }
    absoluteError += error;
    max = Math.max(max, value);
    double delta = value - mean;
    mean += delta / ++count;
    m2 += delta * (value - mean);
  }

  public static int bin(double value) {
    if (value < LOW) return 0;
    if (value >= HIGH) return BINS - 1;
    return Math.min(BINS - 2, 1 + (int) Math.floor((value - LOW) / STEP + 1e-9));
  }

  public int count() { return count; }
  public int within() { return within; }
  public int count(int i) { return counts[i]; }
  public int within(int i) { return inWindow[i]; }
  public int peak() { return Arrays.stream(counts).max().orElse(0); }
  public double withinPercent() { return Aggregate.ratio(100.0 * within, count); }
  public double mean() { return count == 0 ? Double.NaN : mean; }
  public double deviation() { return Math.sqrt(Aggregate.ratio(Math.max(0, m2), count)); }
  public double error() { return Aggregate.ratio(absoluteError, count); }
  public double max() { return max; }
  public boolean mixed() { return mixed; }
  public double target() { return mixed ? Double.NaN : target; }
  public double tolerance() { return mixed ? Double.NaN : tolerance; }
}
