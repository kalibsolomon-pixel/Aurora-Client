package dev.phenomena.gui.screens;

import static dev.phenomena.analytics.Format.*;
import static dev.phenomena.gui.screens.AnalysisSupport.*;

import dev.phenomena.analytics.*;
import dev.phenomena.gui.components.*;
import dev.phenomena.gui.components.Blocks.*;
import dev.phenomena.gui.theme.Theme;
import java.util.*;
import net.minecraft.client.gui.components.AbstractWidget;

/** Jump resets: jump timing around attributed incoming hits, their offsets and the latest hits. */
final class JumpPage implements PhenomenaScreen.Page {
  private final PhenomenaScreen s;

  JumpPage(PhenomenaScreen s) {
    this.s = s;
  }

  @Override
  public String title() {
    return "Jump Resets";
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
    c.heading("Jump timing", coverage(a, s.state.scope));
    Map<String, Integer> classes = new HashMap<>();
    List<Long> offsets = new ArrayList<>();
    for (var in : a.incomingSamples) {
      if (!in.attributed()) continue;
      classes.merge(in.jumpClass(), 1, Integer::sum);
      if (in.jumpOffsetTicks() != null) offsets.add(in.jumpOffsetTicks());
    }
    int window = a.timelines.isEmpty() ? 4 : a.timelines.getLast().fight.policy().jumpWindowTicks();
    c.stats(
        List.of(
            count(classes, "IDEAL_CANDIDATE", "Same tick", "ideal-timing candidates",
                "Actual jump in the same client tick as the attributed incoming hit."),
            count(classes, "ATTEMPT_CANDIDATE", "Within ±" + window, "attempt candidates",
                "Actual jump within the window, excluding the same tick."),
            count(classes, "OUTSIDE_WINDOW", "Outside window", "not candidates",
                "Nearest jump further than the window but within 20 ticks."),
            count(classes, "NO_JUMP", "No jump", "within 20 ticks", "No actual jump near the hit."),
            count(classes, "AIRBORNE", "In the air", "not counted",
                "Taken in the air with no jump near it. You cannot jump until you land, so it is"
                    + " not judged."),
            count(classes, "EXCLUDED", "Excluded", "water, climbing, riding",
                "Movement state at the hit did not allow a normal jump."),
            count(classes, "UNAVAILABLE", "Unavailable", "no client ticks",
                "Older recordings without tick numbers.")));
    c.heading("Tick offsets", "jump minus attributed incoming hit");
    c.block(c.chartHeight(18) + 18, new FlowCharts.OffsetStrip(offsets, window));
    var latest = a.latestTimeline;
    if (latest != null) {
      c.heading(latestLabel(latest), dateTime(latest.fight.startEpochMillis()));
      List<String[]> rows = new ArrayList<>();
      for (var in : latest.incoming) {
        if (!in.attributed()) continue;
        rows.add(
            new String[] {
              seconds(in.time()),
              in.jumpOffsetTicks() == null
                  ? NONE
                  : (in.jumpOffsetTicks() > 0 ? "+" : "") + in.jumpOffsetTicks(),
              AnalysisSupport.title(in.jumpClass()),
              in.ground() == null
                  ? NONE
                  : (in.ground() ? "ground" : "air")
                      + (Boolean.TRUE.equals(in.sprinting()) ? ", sprint" : ""),
              in.knockback() == null ? NONE : number(in.knockback(), 2)
            });
      }
      c.block(
          Table.height(rows.size()),
          new Table(
              new String[] {"Hit", "Offset", "Category", "Movement", "Knockback"},
              new float[] {.8f, .8f, 1.7f, 1.2f, 1},
              new boolean[] {true, true, false, false, true},
              rows));
    }
    c.note(
        "Offsets compare client ticks of the actual jump and the incoming-hit observation; server"
            + " timing may differ by network delay. Only attributed opponent hits are considered."
            + " A candidate is not a proven reset: reduced knockback is not measured.",
        Theme.WARN());
  }

  private static Stat count(
      Map<String, Integer> classes, String key, String label, String caption, String help) {
    return new Stat(label, Integer.toString(classes.getOrDefault(key, 0)), caption, help);
  }
}
