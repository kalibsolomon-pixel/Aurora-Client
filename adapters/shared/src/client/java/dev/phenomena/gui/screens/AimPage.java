package dev.phenomena.gui.screens;

import static dev.phenomena.analytics.Format.*;
import static dev.phenomena.gui.screens.AnalysisSupport.*;

import dev.phenomena.analytics.*;
import dev.phenomena.gui.components.*;
import dev.phenomena.gui.components.Blocks.*;
import dev.phenomena.gui.theme.Theme;
import java.util.*;
import net.minecraft.client.gui.components.AbstractWidget;

/** Aim: hit accuracy and misses, then where confirmed hits landed on the opponent's hitbox. */
final class AimPage implements PhenomenaScreen.Page {
  private static final List<String> GRADES = List.of("IDEAL", "GOOD", "PERIPHERAL", "POOR");
  private final PhenomenaScreen s;

  AimPage(PhenomenaScreen s) {
    this.s = s;
  }

  @Override
  public String title() {
    return "Aim";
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
    accuracy(c, a);
    placement(c, a);
  }

  private void accuracy(Content c, Aggregate a) {
    c.heading("Accuracy", coverage(a, s.state.scope));
    c.stats(
        List.of(
            stat("accuracy", percent(a.accuracy()), a.hits + " / " + a.accuracyDenominator()),
            stat("attempts", Integer.toString(a.attempts), "observed"),
            stat("hits", Integer.toString(a.hits), "confirmed source"),
            stat("emptyMisses", Integer.toString(a.emptyMisses), "aimed, no hit"),
            stat("uncertain", Integer.toString(a.uncertain), "not proven misses"),
            withLabel(stat("shieldBlocks", Integer.toString(a.shieldBlocks), "not in denominator"),
                "Shield blocks")));
    if (a.attempts == 0) {
      c.text("No aimed attacks in these recordings. Select a wider time range or review a different fight in History.");
      return;
    }
    c.block(
        StackBar.height(),
        new StackBar(
            new String[] {"Hits", "Misses", "Uncertain", "Shield blocks"},
            new int[] {a.hits, a.emptyMisses, a.uncertain, a.shieldBlocks},
            new int[] {Theme.SERIES_1, Theme.SERIES_2, Theme.MUTED(), Theme.SERIES_3}));
    c.block(
        c.chartHeight(),
        new Chart(
            List.of(
                new Series(
                    "Accuracy", null, a.trend(TrendMetric.ACCURACY), Theme.SERIES_1, Mark.LINE)),
            0,
            100,
            "%",
            "",
            fightLabels(a),
            grid(),
            points(),
            "No attempts recorded"));
    c.note(
        "Accuracy = confirmed hits / (attempts minus confirmed shield blocks). A blocked attack is"
            + " neither a hit nor a miss. Attacks without a server report stay uncertain and remain"
            + " in the denominator, so accuracy is never inflated. A miss is an aimed attack at the"
            + " opponent with no hit; unrelated swings are excluded.");
  }

  private void placement(Content c, Aggregate a) {
    c.heading("Aim placement", "confirmed hits on the hitbox");
    Set<String> weapons = new HashSet<>();
    for (var sm : a.aimSamples) if (sm.hit()) weapons.add(sm.weapon());
    weaponFilter(c, s, weapons);
    int[] grades = new int[4];
    Map<String, int[]> byReach = new TreeMap<>();
    List<Double> distances = new ArrayList<>();
    List<double[]> hits = new ArrayList<>(), others = new ArrayList<>();
    for (var sm : a.aimSamples) {
      if (!weaponMatches(s, sm.weapon())) continue;
      int g = GRADES.indexOf(sm.grade());
      if (!sm.hit()) {
        others.add(new double[] {sm.horizontal(), sm.vertical()});
        continue;
      }
      hits.add(new double[] {sm.horizontal(), sm.vertical(), g});
      if (g < 0) continue;
      grades[g]++;
      byReach.computeIfAbsent(sm.reachBand(), k -> new int[4])[g]++;
      if (Double.isFinite(sm.distance())) distances.add(sm.distance());
    }
    int graded = grades[0] + grades[1] + grades[2] + grades[3];
    if (hits.isEmpty() && others.isEmpty()) {
      c.text("No hitbox contacts to plot. Placement needs a recording with measured attack coordinates.");
      return;
    }
    if (graded > 0) grades(c, grades, graded, distances, byReach);
    c.heading("Hit placement", "measured contact points");
    c.row(mode("aim:markers", "Individual impacts", false), mode("aim:heat", "Aggregate density", true));
    c.block(
        c.compact ? 130 : 160,
        new Hitbox(
            hits.toArray(double[][]::new), others.toArray(double[][]::new), s.state.aimHeatmap));
    c.note("Each point marks where the attack crossed the hitbox, from feet to head. "
        + "The ideal point changes with elevation and pose. Attacks without contact are left out.");
  }

  private static void grades(Content c, int[] grades, int graded, List<Double> distances, Map<String, int[]> byReach) {
    double mean = distances.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
    double sd =
        distances.isEmpty()
            ? Double.NaN
            : Math.sqrt(
                distances.stream().mapToDouble(x -> (x - mean) * (x - mean)).sum()
                    / distances.size());
    c.stats(
        List.of(
            stat(
                "aimCentral",
                pct(grades[0] + grades[1], graded),
                (grades[0] + grades[1]) + " of " + graded),
            new Stat(
                "Peripheral or poor",
                Integer.toString(grades[2] + grades[3]),
                pct(grades[2] + grades[3], graded),
                "Hits graded peripheral or poor by the client hitbox heuristic."),
            stat("aimDistance", meters(mean), "SD " + meters(sd))));
    c.block(
        c.compact ? 80 : 96,
        new Bars(
            new String[] {"Ideal", "Good", "Peripheral", "Poor"},
            grades,
            "Confirmed hits",
            new int[] {0xFF56B4E9, 0xFF009E73, 0xFFE69F00, 0xFFCC79A7},
            "Aim quality unavailable for older recordings"));
    c.heading("By reach range", "ideal / good / peripheral / poor");
    List<String[]> rows = new ArrayList<>();
    for (var e : byReach.entrySet()) {
      var v = e.getValue();
      int t = v[0] + v[1] + v[2] + v[3];
      rows.add(
          new String[] {
            e.getKey(),
            Integer.toString(t),
            v[0] + " / " + v[1] + " / " + v[2] + " / " + v[3],
            pct(v[0] + v[1], t)
          });
    }
    c.block(
        Table.height(rows.size()),
        new Table(
            new String[] {"Reach", "Hits", "I / G / P / Poor", "Central"},
            new float[] {1.4f, .8f, 2, 1},
            new boolean[] {false, true, true, true},
            rows));
  }

  private AbstractWidget mode(String id, String label, boolean heat) {
    return new KButton(
            id,
            KButton.Style.CHIP,
            () -> label,
            () -> {
              s.state.aimHeatmap = heat;
              s.rebuild();
            })
        .selected(() -> s.state.aimHeatmap == heat)
        .content();
  }
}
