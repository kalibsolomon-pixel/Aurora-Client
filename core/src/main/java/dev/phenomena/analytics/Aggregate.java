package dev.phenomena.analytics;

import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.metrics.Statistics;
import java.util.*;

/**
 * Pooled reach, aim, accuracy and jump-reset analytics over a set of fights. Counting metrics use
 * the per-fight Statistics (present even for summary-only records); per-hit distributions use only
 * fights whose timelines are in memory, and report that coverage explicitly. Missing data is NaN,
 * never zero.
 */
public final class Aggregate {
  public final int fights, timelineFights;
  public final int attempts, hits, emptyMisses, uncertain, shieldBlocks, jumpCandidates;
  public final double reachSum, maxReach;
  public final int reachCount;

  /**
   * Critical hits and combos over the recordings that counted them ({@code critFights}); {@code
   * critHits} is the confirmed hits of those recordings, the crit rate's denominator.
   */
  public final int critFights, crits, critHits, combos, bestCombo;

  /** Fights oldest first, for per-fight trend series. */
  public final List<FightRecord> chronological;

  public final FightAnalytics latestTimeline;
  public final List<FightAnalytics> timelines;
  public final List<FightAnalytics.Incoming> incomingSamples;
  public final List<FightAnalytics.AimSample> aimSamples;
  public final double[] reachValues;
  public final String[] reachWeapons;
  public final double reachTarget, reachTolerance;
  public final boolean mixedReachPolicy;

  /**
   * @param newestFirst fights as kept in history (newest first)
   * @param analytics resolves timeline analytics for a fight with events (may cache)
   */
  public Aggregate(
      List<FightRecord> newestFirst,
      java.util.function.Function<FightRecord, FightAnalytics> analytics) {
    fights = newestFirst.size();
    int at = 0, h = 0, em = 0, un = 0, sb = 0, ju = 0, rc = 0;
    int cf = 0, cr = 0, ch = 0, co = 0, bc = 0;
    double rs = 0, mr = 0;
    for (var f : newestFirst) {
      Statistics s = f.statistics();
      at += s.attempts;
      h += s.hits;
      em += s.emptyMisses;
      un += s.uncertain;
      sb += s.shieldBlocks;
      ju += s.jumpCandidates;
      rs += s.reachSum;
      rc += s.reachCount;
      mr = Math.max(mr, s.maxReach);
      if (s.crits != null) {
        cf++;
        cr += s.crits;
        ch += s.hits;
        co += s.combos == null ? 0 : s.combos;
        bc = Math.max(bc, s.bestCombo == null ? 0 : s.bestCombo);
      }
    }
    critFights = cf;
    crits = cr;
    critHits = ch;
    combos = co;
    bestCombo = bc;
    attempts = at;
    hits = h;
    emptyMisses = em;
    uncertain = un;
    shieldBlocks = sb;
    jumpCandidates = ju;
    reachSum = rs;
    reachCount = rc;
    maxReach = mr;

    List<FightRecord> chrono = new ArrayList<>(newestFirst);
    Collections.reverse(chrono);
    chronological = List.copyOf(chrono);

    int tf = 0;
    FightAnalytics latest = null;
    List<FightAnalytics.Incoming> inl = new ArrayList<>();
    List<FightAnalytics.AimSample> aml = new ArrayList<>();
    List<Double> rv = new ArrayList<>();
    List<String> rw = new ArrayList<>();
    List<FightAnalytics> tl = new ArrayList<>();
    double target = Double.NaN, tolerance = Double.NaN;
    boolean mixed = false;
    for (var f : chrono) {
      if (!f.hasTimeline()) continue;
      var a = analytics.apply(f);
      tf++;
      latest = a;
      tl.add(a);
      inl.addAll(a.incoming);
      aml.addAll(a.aim.samples());
      for (int k = 0; k < a.reach.values().length; k++) {
        rv.add(a.reach.values()[k]);
        rw.add(a.reach.weapons()[k]);
      }
      if (!Double.isNaN(target) && (target != a.reach.target() || tolerance != a.reach.tolerance()))
        mixed = true;
      target = a.reach.target();
      tolerance = a.reach.tolerance();
    }
    timelineFights = tf;
    latestTimeline = latest;
    timelines = List.copyOf(tl);
    incomingSamples = List.copyOf(inl);
    aimSamples = List.copyOf(aml);
    reachValues = rv.stream().mapToDouble(Double::doubleValue).toArray();
    reachWeapons = rw.toArray(String[]::new);
    reachTarget = target;
    reachTolerance = tolerance;
    mixedReachPolicy = mixed;
  }

  public static double ratio(double numerator, double denominator) {
    return denominator == 0 ? Double.NaN : numerator / denominator;
  }

  /**
   * Conservative accuracy percentage: correlated hits / (all attempts minus confirmed shield
   * blocks). Uncertain attacks stay in the denominator.
   */
  /** Share of confirmed hits that were critical, NaN when no recording counted them. */
  public double critRate() {
    return critFights == 0 || critHits == 0 ? Double.NaN : 100.0 * crits / critHits;
  }

  public double accuracy() {
    return 100 * ratio(hits, attempts - shieldBlocks);
  }

  public int accuracyDenominator() {
    return attempts - shieldBlocks;
  }

  public double averageReach() {
    return ratio(reachSum, reachCount);
  }

  public double maxReachOrNaN() {
    return reachCount == 0 ? Double.NaN : maxReach;
  }

  /** Trend value for one fight; NaN where the fight has no samples for this metric. */
  public static double trendValue(FightRecord f, TrendMetric metric) {
    var s = f.statistics();
    return switch (metric) {
      case ACCURACY -> 100 * ratio(s.hits, s.accuracyDenominator());
      case REACH -> ratio(s.reachSum, s.reachCount);
    };
  }

  public double[] trend(TrendMetric metric) {
    double[] out = new double[chronological.size()];
    for (int i = 0; i < out.length; i++) out[i] = trendValue(chronological.get(i), metric);
    return out;
  }
}
