package dev.phenomena.gui.screens;

import dev.phenomena.PhenomenaClient;
import dev.phenomena.analytics.*;
import dev.phenomena.gui.DataCache;
import dev.phenomena.gui.components.Blocks;
import dev.phenomena.gui.components.KButton;
import dev.phenomena.gui.ui.UiState.Scope;
import java.util.*;
import net.minecraft.client.gui.components.AbstractWidget;

/** Shared pieces of the Reach, Aim, Jump Resets and History tabs. */
final class AnalysisSupport {
  private AnalysisSupport() {}

  static final String REACH_REQUIREMENTS = "Reach needs a confirmed melee hit with a measured hitbox contact. Creative hits are excluded.";

  static String scopeCount(PhenomenaScreen screen) {
    return PhenomenaClient.history.isEmpty() ? null : coverage(aggregate(screen), screen.state.scope);
  }

  static List<AbstractWidget> scopeToolbar(PhenomenaScreen screen) {
    if (PhenomenaClient.history.isEmpty()) return List.of();
    var scopes = Scope.values();
    return List.of(
        screen.dropdown(
            "scope",
            () -> screen.state.scope.label,
            Arrays.stream(scopes).map(v -> v.label).toList(),
            () -> screen.state.scope.ordinal(),
            i -> screen.state.scope = scopes[i]));
  }

  static Aggregate aggregate(PhenomenaScreen screen) {
    return DataCache.aggregate(screen.state.scope.limit);
  }

  static String captureStep() {
    var cfg = PhenomenaClient.config;
    if (!com.aurora.client.config.AuroraConfig.get().pulsarEnabled) return "Turn on Pulsar in Overview to track fights.";
    if (!cfg.tracking) return "Turn on Automatic capture in Capture, or start a manual recording.";
    if (!cfg.recording) return "Enable Record finished fights to keep automatic wins and losses on disk.";
    if (!PhenomenaClient.liveWorld()) return "Join a world to record your first fight.";
    return "Finish a fight with a win or loss, or start and end a manual recording.";
  }

  static void captureActions(Content c) {
    c.actions(new KButton("Capture settings", () -> {
          c.screen.showSetting("Automatic capture");
          c.screen.rebuild();
        }).content(),
        new KButton("Memory settings", () -> com.aurora.client.memory.MemoryStatus.setup(c.screen)).content());
  }

  /** Per-page snapshot of measured samples. Capture status can change while the chart is open. */
  static void readings(Content c, Aggregate a) {
    String count = switch (c.screen.state.tab) {
      case REACH -> hits(a.reachCount) + " measured";
      case JUMP -> a.jumps.judged() + " judged hits";
      default -> a.attempts + " attacks";
    };
    String last = a.fights == 0 ? "None" : Format.historyTime(a.chronological.getLast().startEpochMillis());
    String sample = "Sample: " + recordings(a.fights) + " · " + count;
    c.lines(2, new Blocks.Lines(new java.util.function.Supplier<>() {
      private CaptureStatus.View previous;
      private List<String> lines;
      @Override public List<String> get() {
        var current = c.screen.capture.view();
        if (current != previous) {
          previous = current;
          lines = List.of("Capture: " + current.title() + " · Latest " + last, sample);
        }
        return lines;
      }
    }));
  }

  static void measureSettings(Content c, boolean targets) {
    c.actions(new KButton(targets ? "Measurement targets" : "Hit confirmation",
            () -> c.screen.combatSettings(targets))
        .tooltip("Adjust how new fights are measured. Saved results stay the same.").content());
  }

  /** Writes the empty state and returns true when no fight is in scope. */
  static boolean empty(Content c, Aggregate a) {
    readings(c, a);
    if (a.fights > 0) return false;
    c.guide("query_stats", "No recordings yet", switch (c.screen.state.tab) {
      case REACH -> REACH_REQUIREMENTS;
      case AIM -> "Record a fight to compare the swings that connected with the ones that missed.";
      case JUMP -> "Record a fight to review the timing of your jumps after taking a hit.";
      default -> "Finish a recording to review your results here.";
    });
    c.text(captureStep());
    captureActions(c);
    return true;
  }

  /** Critical hits out of confirmed hits; null when the recordings did not count them. */
  static Blocks.Stat critStat(Integer crits, int hits) {
    if (crits == null) return stat("crits", dev.phenomena.analytics.Format.NONE, "not recorded");
    return stat(
        "crits",
        Integer.toString(crits),
        hits == 0 ? "no hits" : dev.phenomena.analytics.Format.percent(100.0 * crits / hits) + " of hits");
  }

  /** The longest combo and how many there were; null when the recordings did not count them. */
  static Blocks.Stat comboStat(Integer best, Integer combos) {
    if (best == null) return stat("bestCombo", dev.phenomena.analytics.Format.NONE, "not recorded");
    int n = combos == null ? 0 : combos;
    return stat(
        "bestCombo", best == 0 ? "None" : best + " hits", n == 1 ? "1 combo" : n + " combos");
  }

  /** A stat card whose label and help come from the metric definitions. */
  static Blocks.Stat stat(String key, String value, String caption) {
    var d = MetricDefs.get(key);
    String label = key.equals("reachError") ? "Target deviation" : d.label();
    // The definition first; its evidence class closes the sentence rather than tagging it.
    return new Blocks.Stat(
        label, value, caption, d.help() + " Evidence: " + d.confidence().toLowerCase(Locale.ROOT) + ".");
  }

  /**
   * A card whose label is shortened to fit four across without ellipsizing mid-word; its help
   * keeps the metric's full name.
   */
  static Blocks.Stat withLabel(Blocks.Stat stat, String label) {
    return new Blocks.Stat(label, stat.value(), stat.caption(), stat.help());
  }

  /**
   * Copy, not identifiers: an item or server word in sentence case ("diamond sword" reads
   * "Diamond sword"), like the "All weapons" chip beside it.
   */
  static String sentence(String s) {
    return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }

  /** An enum-style constant as words: OUTSIDE_WINDOW reads "Outside window". */
  static String title(String s) {
    String t = s.replace('_', ' ');
    return t.charAt(0) + t.substring(1).toLowerCase(Locale.ROOT);
  }

  /**
   * What the selected scope covers, or null when that only repeats the scope dropdown ("Last 25
   * recordings" over exactly 25, all with per-hit detail): DESIGN_LANGUAGE section 12.5, do not
   * duplicate state an obvious control already shows.
   */
  static String coverage(Aggregate a, Scope scope) {
    if (a.timelineFights == a.fights && a.fights == scope.limit) return null;
    return coverage(a);
  }

  static String coverage(Aggregate a) {
    return a.timelineFights == a.fights
        ? recordings(a.fights)
        : recordings(a.fights) + "; per-hit detail for " + a.timelineFights;
  }

  /** Weapon filter chips; "All weapons" plus each weapon seen in the samples. */
  static void weaponFilter(Content c, PhenomenaScreen s, Collection<String> weapons) {
    var list = new ArrayList<>(new TreeSet<>(weapons));
    if (list.size() < 2) {
      s.state.weapon = null;
      return;
    }
    if (s.state.weapon != null && !list.contains(s.state.weapon)) s.state.weapon = null;
    var chips = new ArrayList<AbstractWidget>();
    chips.add(
        new KButton(
                "weapon:all",
                KButton.Style.CHIP,
                () -> "All weapons",
                () -> {
                  s.state.weapon = null;
                  s.rebuild();
                })
            .selected(() -> s.state.weapon == null)
            .content());
    for (var w : list)
      chips.add(
          new KButton(
                  "weapon:" + w,
                  KButton.Style.CHIP,
                  () -> sentence(Interpretation.shortItem(w)),
                  () -> {
                    s.state.weapon = w;
                    s.rebuild();
                  })
              .selected(() -> w.equals(s.state.weapon))
              .tooltip(w)
              .content());
    c.chips(chips);
  }

  static boolean weaponMatches(PhenomenaScreen s, String weapon) {
    return s.state.weapon == null || s.state.weapon.equals(weapon);
  }

  static boolean grid() {
    return PhenomenaClient.config.chartGrid;
  }

  static boolean points() {
    return PhenomenaClient.config.chartPoints;
  }

  /** The axis needs only its endpoints. Format a full timestamp lazily for the focused recording. */
  static Blocks.Chart trend(PhenomenaScreen screen, Aggregate a, TrendMetric metric, int color) {
    var fights = a.chronological;
    String[] labels = fights.size() <= 1
        ? fights.stream().map(f -> Format.shortDate(f.startEpochMillis())).toArray(String[]::new)
        : new String[] {Format.shortDate(fights.getFirst().startEpochMillis()), Format.shortDate(fights.getLast().startEpochMillis())};
    boolean accuracy = metric == TrendMetric.ACCURACY;
    var series = new Blocks.Series(accuracy ? "Accuracy" : "Average reach", null, a.trend(metric), color, Blocks.Mark.LINE);
    return new Blocks.Chart(List.of(series), 0, accuracy ? 100 : Double.NaN, accuracy ? "%" : "m", "", labels,
        grid(), points(), accuracy ? "No attempts recorded" : "No eligible hits")
        .recordings(i -> Format.historyTime(fights.get(i).startEpochMillis()), i -> {
          screen.state.openTrend(fights.get(i).id());
          screen.rebuild();
        });
  }

  static String pct(int v, int total) {
    return total == 0 ? "no samples" : Format.percent(100.0 * v / total);
  }

  /** The result's source, confidence and scope as one plain sentence. */
  static String provenance(dev.phenomena.combat.fights.Resolution r) {
    if (r.corrected()) {
      String original = r.original().classification() == dev.phenomena.combat.fights.Resolution.Classification.UNKNOWN
          ? "Pulsar recorded no result." : "Pulsar recorded " + Format.result(r.original()) + ".";
      return original + " Choose Pulsar's result to undo your change.";
    }
    if (r.source() == dev.phenomena.combat.fights.Resolution.Source.MANUAL
        && r.classification() == dev.phenomena.combat.fights.Resolution.Classification.UNKNOWN)
      return "You ended this session. Use Change result to record a win, loss or draw.";
    String confidence = switch (r.confidence()) {
      case CONFIRMED -> "confirmed by the server";
      case OBSERVED -> "observed by the client";
      case INFERRED -> "inferred, not directly observed";
    };
    String scope = switch (r.scope()) {
      case MATCH -> "the whole match";
      case ROUND -> "this round";
      case ENGAGEMENT -> "this engagement";
    };
    boolean legacy = r.source() == dev.phenomena.combat.fights.Resolution.Source.LEGACY;
    return "Result source: " + r.source().label + ", " + confidence + ", covering " + scope
        + (r.derived() && !legacy ? "; derived from an older recording" : "") + ".";
  }

  /** Explains why per-hit detail covers fewer recordings than the totals. */
  static void timelineNote(Content c, Aggregate a) {
    int summaries = a.fights - a.timelineFights;
    if (summaries <= 0) return;
    // Aggregate reads timelines kept in history (oldest are trimmed first), not the detail cache,
    // so opening a recording elsewhere never changes these figures.
    c.note("Per-hit charts and tables use " + recordings(a.timelineFights) + " with timelines. "
        + recordings(summaries) + (summaries == 1 ? " contributes" : " contribute") + " to totals only.");
  }

  /** "Latest fight" or "Latest manual session" for the newest analysed recording. */
  static String latestLabel(dev.phenomena.analytics.FightAnalytics latest) {
    return latest.fight.manual() ? "Latest manual session" : "Latest fight";
  }

  /** "1 recording", "2 recordings": a count that can include manual sessions. */
  static String recordings(long n) {
    return n + (n == 1 ? " recording" : " recordings");
  }

  /** Keep unknown outcomes consistent with History's filter and recording list. */
  static String resultLabel(dev.phenomena.combat.fights.FightRecord f) {
    return Format.result(f);
  }

  /** "1 hit", "2 hits". */
  static String hits(long n) {
    return n + (n == 1 ? " hit" : " hits");
  }
}
