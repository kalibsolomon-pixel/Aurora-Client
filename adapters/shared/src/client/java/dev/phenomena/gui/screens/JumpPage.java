package dev.phenomena.gui.screens;

import static dev.phenomena.analytics.Format.*;
import static dev.phenomena.gui.screens.AnalysisSupport.*;

import com.aurora.client.ui.util.AuroraFontRenderer;
import dev.phenomena.analytics.*;
import dev.phenomena.gui.components.*;
import dev.phenomena.gui.components.Blocks.*;
import dev.phenomena.gui.ui.UiState;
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
    var j = a.jumps;
    if (j.attributed() == 0) {
      c.heading("No hits linked to an opponent");
      c.text(j.unattributed() == 0
          ? "These timelines contain no incoming hits. Record a fight where you take damage from another player."
          : "These timelines contain damage from other sources. Jump timing only counts hits from the tracked opponent.");
      c.note("Pulsar compares each hit with your nearest jump. Negative offsets mean early jumps, positive offsets mean late jumps.");
      c.actions(
          new KButton("Capture overview", () -> s.selectTab(UiState.Tab.OVERVIEW)).content(),
          new KButton("Open History", () -> s.selectTab(UiState.Tab.HISTORY)).content());
      return;
    }
    c.heading("When did you jump?", "client ticks from impact");
    if (j.judged() == 0) c.text("No eligible timing samples. See the skipped hits below.");
    if (j.judged() > 0) {
      c.stats(List.of(
          count("Same tick", j.same(), "jumped on impact", "The jump and hit happened in the same client tick."),
          count("Early or late", j.nearby(), "in window", "Within the recording’s timing window, excluding same-tick jumps."),
          count("Outside", j.outside(), "beyond window", "The nearest jump was within 20 ticks but outside the saved window."),
          count("No jump", j.absent(), "within 20 ticks", "No jump was recorded within 20 ticks of the hit.")));
    }
    List<String> skipped = new ArrayList<>();
    if (j.airborne() > 0) skipped.add(j.airborne() + " in the air");
    if (j.excluded() > 0) skipped.add(j.excluded() + " unable to jump");
    if (j.unknown() > 0) skipped.add(j.unknown() + " without tick data");
    if (j.unattributed() > 0) skipped.add(j.unattributed() + " with no opponent match");
    if (!skipped.isEmpty()) c.note("Skipped " + String.join(", ", skipped) + ".");
    if (j.peak() > 0) {
      c.heading("How early or late were jumps?", "hits per tick");
      c.text("Negative offsets are early and positive offsets are late. "
          + (j.mixed() ? "Saved timing windows vary by recording." : "Saved window ±" + j.window() + " ticks."));
      c.block(c.chartHeight(18) + 18, new FlowCharts.OffsetStrip(j));
      c.note("Same-tick jumps count toward the window. Client timing alone cannot confirm reduced knockback.");
    }
    var latest = j.latest();
    String heading = "Latest with incoming hits";
    String when = dateTime(latest.fight.startEpochMillis());
    var review = new KButton("Review recording", () -> {
      s.state.openTrend(latest.fight.id());
      s.rebuild();
    }).content();
    var font = s.getFont();
    int button = font.width(review.getMessage()) + 24;
    String label = heading + " · " + when;
    if (font.width(AuroraFontRenderer.role(label, AuroraFontRenderer.Role.HEADING)) + button + Content.TEXT_INSET + 8 <= c.width)
      c.filteredHeading(label, review.size(button, c.rowH));
    else {
      c.heading(heading, when);
      c.actions(review);
    }
    c.text("This recording · Jump window ±" + latest.fight.policy().jumpWindowTicks() + " client ticks.");
    hits(c, latest);
  }

  private static void hits(Content c, FightAnalytics latest) {
    List<String[]> rows = new ArrayList<>();
    boolean measured = false;
    for (var in : latest.incoming) {
      if (!in.attributed()) continue;
      measured |= in.knockback() != null;
      rows.add(
          new String[] {
            seconds(in.time()),
            in.jumpOffsetTicks() == null
                ? NONE
                : (in.jumpOffsetTicks() > 0 ? "+" : "") + in.jumpOffsetTicks(),
            category(in),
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
            measured ? new String[] {"Hit", "Offset", "Timing", "Movement", "Knockback"}
                : new String[] {"Hit", "Offset", "Timing", "Movement"},
            measured ? new float[] {.8f, .8f, 1.5f, 1.3f, 1} : new float[] {.8f, .8f, 1.5f, 1.3f},
            new boolean[] {false, false, false, false, true},
            rows));
  }

  private static String category(FightAnalytics.Incoming hit) {
    return switch (hit.jumpClass()) {
      case "IDEAL_CANDIDATE" -> "Same tick";
      case "ATTEMPT_CANDIDATE" -> hit.jumpOffsetTicks() < 0 ? "Early" : "Late";
      case "OUTSIDE_WINDOW" -> hit.jumpOffsetTicks() < 0 ? "Too early" : "Too late";
      case "AIRBORNE" -> "In the air";
      default -> AnalysisSupport.title(hit.jumpClass());
    };
  }

  private static Stat count(String label, int n, String caption, String help) {
    return new Stat(label, Integer.toString(n), caption, help);
  }
}
