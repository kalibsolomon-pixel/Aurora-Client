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
  public String context() { return scopeCount(s); }

  @Override
  public List<AbstractWidget> toolbar(PhenomenaScreen screen) {
    return scopeToolbar(screen);
  }

  @Override
  public void build(Content c) {
    var a = aggregate(s);
    if (empty(c, a)) return;
    timelineNote(c, a);
    measureSettings(c, true);
    c.heading("How far away were confirmed hits?", "blocks");
    if (a.reach.count() > 0 && a.hasDistinctReachSummary()) {
      c.text("Saved totals · " + hits(a.reachCount) + " · average " + meters(a.averageReach())
          + " · max " + meters(a.maxReachOrNaN()));
      c.heading("Timeline measurements", hits(a.reach.count()));
    }
    weaponFilter(c, s, a.reachByWeapon.keySet());
    var all = s.state.weapon == null ? a.reach : a.reachByWeapon.get(s.state.weapon);
    if (all.count() == 0) {
      if (a.reachCount > 0) {
        c.stats(List.of(
            stat("averageReach", meters(a.averageReach()), hits(a.reachCount)),
            stat("maxReach", meters(a.maxReachOrNaN()), "All recordings in scope")));
        c.text("No individual distances in this range. Open a recording in History to inspect its own timeline.");
      } else {
        c.heading("No eligible reach measurements");
        c.text(REACH_REQUIREMENTS);
      }
      return;
    }
    String window = all.mixed() ? "Varies" : number(Math.max(0, all.target() - all.tolerance()), 2)
        + "–" + number(all.target() + all.tolerance(), 2);
    c.stats(
        List.of(
            withLabel(stat("reachWithin", all.within() + " / " + all.count(), percent(all.withinPercent())),
                "Within target"),
            stat("averageReach", meters(all.mean()), hits(all.count())),
            stat("reachDeviation", meters(all.deviation()), "standard deviation"),
            stat("reachError", meters(all.error()), all.mixed() ? "per recording" : "from " + number(all.target(), 2) + " m"),
            stat("maxReach", meters(all.max()), "eligible hits"),
            new Stat("Target window", window, all.mixed() ? "per recording" : "blocks · saved",
                "Each hit uses the target and tolerance saved with its recording. Change them under Settings > Combat.")));
    c.heading("Where did hits cluster?", "hits per 0.05 blocks");
    c.block(
        c.chartHeight(26) + 26,
        new FlowCharts.ReachHistogram(all, grid()));
    c.note("Reach measures the distance from your eye to the hitbox on confirmed melee hits. "
        + "Creative hits are excluded. Servers and weapons can change the usual 3 m Survival range.");
    c.heading("By weapon");
    List<String[]> rows = new ArrayList<>();
    for (var e : a.reachByWeapon.entrySet()) {
      var w = e.getValue();
      rows.add(
          new String[] {
            sentence(Interpretation.shortItem(e.getKey())),
            Integer.toString(w.count()),
            w.within() + " (" + percent(w.withinPercent()) + ")",
            meters(w.mean()),
            meters(w.deviation()),
            meters(w.max())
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
}
