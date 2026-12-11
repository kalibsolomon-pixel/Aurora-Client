package dev.phenomena.gui.screens;

import static dev.phenomena.analytics.Format.*;
import static dev.phenomena.gui.screens.AnalysisSupport.*;

import dev.phenomena.analytics.*;
import dev.phenomena.gui.components.*;
import dev.phenomena.gui.components.Blocks.*;
import java.util.*;
import net.minecraft.client.gui.components.AbstractWidget;

/** Reach: eligible confirmed-hit reach against the target window, its distribution and weapons. */
final class ReachPage implements PhenomenaScreen.Page {
  private final PhenomenaScreen s;

  ReachPage(PhenomenaScreen s) {
    this.s = s;
  }

  @Override
  public String title() {
    return "Reach";
  }

  @Override
  public List<AbstractWidget> toolbar(PhenomenaScreen screen) {
    return scopeToolbar(screen);
  }

  @Override
  public void build(Content c) {
    var a = aggregate(s);
    if (empty(c, a)) return;
    timelineNote(c, a);
    c.heading("Reach and spacing", coverage(a, s.state.scope));
    weaponFilter(c, s, new HashSet<>(Arrays.asList(a.reachWeapons)));
    double target = Double.isNaN(a.reachTarget) ? 3 : a.reachTarget;
    double tolerance = Double.isNaN(a.reachTolerance) ? .06 : a.reachTolerance;
    List<Double> values = new ArrayList<>();
    Map<String, List<Double>> byWeapon = new TreeMap<>();
    for (int i = 0; i < a.reachValues.length; i++) {
      byWeapon.computeIfAbsent(a.reachWeapons[i], k -> new ArrayList<>()).add(a.reachValues[i]);
      if (weaponMatches(s, a.reachWeapons[i])) values.add(a.reachValues[i]);
    }
    var all = Summary.of(values, target, tolerance);
    int n = all.count;
    c.stats(
        List.of(
            withLabel(stat("reachWithin", n == 0 ? NONE : all.within + " / " + n, percent(all.withinPercent())),
                "Within target"),
            stat("averageReach", meters(all.mean), n + " eligible hits"),
            stat("reachDeviation", meters(all.sd), "standard deviation"),
            stat("reachError", meters(all.error), "from " + number(target, 2) + " m"),
            stat("maxReach", meters(all.max), "eligible hits"),
            new Stat(
                "Target window",
                number(target, 2) + " ± " + number(tolerance, 2),
                a.mixedReachPolicy ? "differs between recordings" : "set in Settings",
                "Inclusive window frozen into each recording. Change it under Settings > Combat &"
                    + " thresholds.")));
    c.heading("Reach distribution", "eligible hits per 0.05-block bin");
    c.block(
        c.chartHeight(26) + 26,
        new FlowCharts.ReachHistogram(
            values.stream().mapToDouble(Double::doubleValue).toArray(), target, tolerance));
    c.note(
        "Eligible hits are server-confirmed melee hits whose attack ray touched the target's client"
            + " hitbox. Reach is the distance from your eye to the point vanilla's attack pick hit,"
            + " the same measurement as Reach Display. Vanilla survival range is 3.0 blocks;"
            + " servers and weapons can change it. Creative hits are excluded. It is not a server"
            + " reach verdict.");
    c.heading("By weapon");
    List<String[]> rows = new ArrayList<>();
    for (var e : byWeapon.entrySet()) {
      var w = Summary.of(e.getValue(), target, tolerance);
      rows.add(
          new String[] {
            Interpretation.shortItem(e.getKey()),
            Integer.toString(w.count),
            w.within + " (" + percent(w.withinPercent()) + ")",
            meters(w.mean),
            meters(w.sd),
            meters(w.max)
          });
    }
    c.block(
        Table.height(rows.size()),
        new Table(
            new String[] {"Weapon", "Hits", "In window", "Mean", "SD", "Max"},
            new float[] {2, .8f, 1.6f, 1, 1, 1},
            new boolean[] {false, true, true, true, true, true},
            rows));
  }

  /** Count, window hits and moments of a set of reach values. */
  private record Summary(int count, int within, double mean, double sd, double error, double max) {
    static Summary of(List<Double> values, double target, double tolerance) {
      int within = 0;
      double sum = 0, sq = 0, err = 0, max = Double.NaN;
      for (double x : values) {
        if (Math.abs(x - target) <= tolerance + 1e-9) within++;
        sum += x;
        sq += x * x;
        err += Math.abs(x - target);
        max = Double.isNaN(max) ? x : Math.max(max, x);
      }
      int n = values.size();
      double mean = n == 0 ? Double.NaN : sum / n;
      double sd = n == 0 ? Double.NaN : Math.sqrt(Math.max(0, sq / n - mean * mean));
      return new Summary(n, within, mean, sd, n == 0 ? Double.NaN : err / n, max);
    }

    double withinPercent() {
      return count == 0 ? Double.NaN : 100.0 * within / count;
    }
  }
}
