package dev.phenomena.gui.screens;

import static dev.phenomena.analytics.Format.*;
import static dev.phenomena.gui.screens.AnalysisSupport.*;

import dev.phenomena.PhenomenaClient;
import dev.phenomena.analytics.*;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.gui.DataCache;
import dev.phenomena.gui.FightActions;
import dev.phenomena.gui.MemoryLink;
import dev.phenomena.gui.components.*;
import dev.phenomena.gui.components.Blocks.*;
import dev.phenomena.gui.theme.Theme;
import dev.phenomena.platform.SafePaths;
import dev.phenomena.recording.RecordingCommands;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;

/**
 * Manual recording controls and local recording management. The list works on in-memory
 * summaries; a fight's full timeline is loaded from disk only when its details are opened.
 */
final class HistoryPage implements PhenomenaScreen.Page {
  private static final int ROW_H = 24;
  private final PhenomenaScreen s;

  HistoryPage(PhenomenaScreen s) {
    this.s = s;
  }

  private FightRecord selected() {
    return DataCache.summary(s.state.selectedFight);
  }

  @Override
  public String title() {
    var f = selected();
    return s.state.detail && f != null
        ? (f.manual() ? "Manual session / " : "Fight / ") + dateTime(f.startEpochMillis())
        : "History";
  }

  @Override
  public String context() {
    return s.state.detail ? null : recordings(PhenomenaClient.history.size());
  }

  @Override
  public List<AbstractWidget> toolbar(PhenomenaScreen screen) {
    if (PhenomenaClient.history.isEmpty()) return List.of();
    if (s.state.detail && selected() != null)
      return List.of(
          new KButton(
                  "Back to list",
                  KButton.Style.NORMAL,
                  () -> {
                    s.state.closeDetail();
                    s.rebuild();
                  })
              .size(screen.getFont().width("Back to list") + 28, 14),
          resultMenu(screen));
    var filters = HistoryQuery.OutcomeFilter.values();
    var sorts = HistoryQuery.Sort.values();
    return List.of(
        screen.dropdown(
            "filter",
            () -> s.state.outcome.label,
            Arrays.stream(filters).map(f -> f.label).toList(),
            () -> s.state.outcome.ordinal(),
            i -> s.state.outcome = filters[i]),
        screen.dropdown(
            "sort",
            () -> "Sort: " + s.state.sort.label,
            Arrays.stream(sorts).map(v -> v.label).toList(),
            () -> s.state.sort.ordinal(),
            i -> s.state.sort = sorts[i]));
  }

  /** The results you can set by hand; the first restores the one Pulsar established. */
  private static final FightRecord.Outcome[] RESULTS = {
    null,
    FightRecord.Outcome.WIN,
    FightRecord.Outcome.LOSS,
    FightRecord.Outcome.DRAW,
    FightRecord.Outcome.UNKNOWN
  };

  private AbstractWidget resultMenu(PhenomenaScreen screen) {
    return screen.dropdown(
        "result",
        () -> "Change result",
        List.of("Pulsar's result", "Win", "Loss", "Draw", "No result"),
        () -> {
          var f = selected();
          if (f == null || !f.resolution().corrected()) return 0;
          return Arrays.asList(RESULTS).indexOf(f.outcome());
        },
        i -> FightActions.correct(s.state.selectedFight, RESULTS[i]));
  }

  @Override
  public void build(Content c) {
    var f = selected();
    if (s.state.detail && f != null) detail(c, f);
    else {
      s.state.closeDetail();
      recording(c);
      list(c);
    }
  }

  /** Live recording status, manual Start/End recording, and the two managed folders. */
  private void recording(Content c) {
    c.textBlock(12, (g, x, y, w, h, mx, my) -> {
      var r = PhenomenaClient.recording;
      String status = !com.aurora.client.config.AuroraConfig.get().pulsarEnabled
          ? "Capture is off. Turn Pulsar on in Overview."
          : r.manual() ? "Manual session / " + duration(r.duration(dev.phenomena.combat.tracking.ClientCapture.now()))
          : PhenomenaClient.engine.engaged() ? "Automatic capture active" : "Ready for your next fight";
      var font = Minecraft.getInstance().font;
      g.text(font, com.aurora.client.ui.util.AuroraFontRenderer.caption(
          com.aurora.client.ui.util.AuroraFontRenderer.ellipsizeCaption(font, status, w)),
          x, com.aurora.client.ui.util.AuroraFontRenderer.captionY(font, y, -1), Theme.MUTED(), false);
    });
    boolean manual = PhenomenaClient.recording.manual();
    c.row(
        new KButton(
                "Start recording",
                // The action available now carries the accent.
                manual ? KButton.Style.NORMAL : KButton.Style.PRIMARY,
                () -> {
                  RecordingCommands.start();
                  s.rebuild();
                })
            .enabled(com.aurora.client.config.AuroraConfig.get().pulsarEnabled
                && Minecraft.getInstance().level != null && !manual)
            .content(),
        new KButton(
                "End recording",
                manual ? KButton.Style.PRIMARY : KButton.Style.NORMAL,
                () -> {
                  RecordingCommands.end();
                  s.rebuild();
                })
            .enabled(manual)
            .content());
    c.row(
        new KButton("Recordings folder", () -> FightActions.openFolder(SafePaths.Managed.FIGHTS))
            .tooltip("phenomena/fights in the Minecraft game directory")
            .content(),
        new KButton("Exports folder", () -> FightActions.openFolder(SafePaths.Managed.EXPORTS))
            .tooltip("phenomena/exports in the Minecraft game directory")
            .content());
  }

  private void list(Content c) {
    if (PhenomenaClient.history.isEmpty()) {
      c.heading("No recordings yet");
      c.text(
          "Finished fights and manual sessions appear here, each with its reach, aim and jump"
              + " resets and an offline report.");
      return;
    }
    var opponents = HistoryQuery.opponents(PhenomenaClient.history);
    if (opponents.stream().noneMatch(o -> o.name().equals(s.state.opponent)))
      s.state.opponent = null;
    var fights =
        HistoryQuery.apply(
            PhenomenaClient.history, s.state.outcome, s.state.sort, s.state.opponent);
    if (s.state.selectedFight != null
        && fights.stream().noneMatch(x -> x.id().equals(s.state.selectedFight)))
      s.state.selectedFight = null;
    boolean has = selected() != null;
    c.heading("Recordings", "select a row");
    if (!opponents.isEmpty()) opponentFilter(c, opponents);
    c.row(
        new KButton("Details", () -> open(s.state.selectedFight)).enabled(has).content(),
        new KButton("View report", () -> FightActions.viewInBrowser(selected()))
            .enabled(has)
            .content(),
        exportButton(has),
        new KButton("Delete", KButton.Style.DANGER, () -> confirmDelete(selected()))
            .enabled(has)
            .content());
    c.widget(
        new FightList(
            fights,
            ROW_H,
            () -> s.state.selectedFight,
            id -> {
              boolean changed = !id.equals(s.state.selectedFight);
              s.state.selectedFight = id;
              if (changed) s.rebuild(); // enables the selection toolbar
            },
            this::open,
            s::reveal),
        FightList.heightFor(fights.size(), ROW_H));
    c.text(
        fights.size()
            + " shown. Click a row to select it; click again or press Enter for details.");
  }

  /** Narrows the list to one opponent and states your record against them. */
  private void opponentFilter(Content c, List<HistoryQuery.Opponent> opponents) {
    var shown = opponents.subList(0, Math.min(opponents.size(), 200));
    List<String> labels = new ArrayList<>(shown.size() + 1);
    labels.add("All opponents");
    for (var o : shown) labels.add(o.name() + " (" + o.recordings() + ")");
    c.setting(
        "Opponent",
        "Show only recordings against one opponent, with your record against them",
        s.dropdown(
            "opponent",
            () -> s.state.opponent == null ? "All opponents" : s.state.opponent,
            labels,
            () -> {
              for (int i = 0; i < shown.size(); i++)
                if (shown.get(i).name().equals(s.state.opponent)) return i + 1;
              return 0;
            },
            i -> {
              s.state.opponent = i == 0 ? null : shown.get(i - 1).name();
              s.state.selectedFight = null;
            }).content());
    if (s.state.opponent != null)
      c.text(record(HistoryQuery.against(PhenomenaClient.history, s.state.opponent)));
  }

  /** "Against PlayerB: 5 wins, 3 losses and 1 other result in 9 recordings." */
  static String record(HistoryQuery.Opponent o) {
    String text =
        "Against " + o.name() + ": " + count(o.wins(), "win") + ", " + count(o.losses(), "loss");
    if (o.other() > 0) text += " and " + count(o.other(), "other result");
    return text + " in " + recordings(o.recordings()) + ".";
  }

  private static String count(int n, String noun) {
    return n + " " + (n == 1 ? noun : noun.endsWith("s") ? noun + "es" : noun + "s");
  }

  private KButton exportButton(boolean enabled) {
    return new KButton("Export", () -> FightActions.export(selected()))
        .enabled(enabled)
        .tooltip(
            PhenomenaClient.config.anonymizeExports
                ? "Anonymized copy in phenomena/exports"
                : "Copy in phenomena/exports (not anonymized)")
        .content();
  }

  private void open(String id) {
    if (id == null) return;
    s.state.openFight(id);
    s.rebuild();
  }

  private void confirmDelete(FightRecord f) {
    if (f == null) return;
    s.confirm(
        "Delete recording?",
        "Delete the recording from "
            + dateTime(f.startEpochMillis())
            + " ("
            + hits(f.statistics().hits)
            + ")? Its file is removed from the recordings folder. Exported reports are not"
            + " affected.",
        "Delete",
        () ->
            FightActions.delete(
                f.id(),
                () -> {
                  s.state.forget(f.id());
                  s.rebuild();
                }));
  }

  private void detail(Content c, FightRecord f) {
    var st = f.statistics();
    var memory =
        MemoryLink.state(
            f,
            () -> {
              if (s.state.detail && f.id().equals(s.state.selectedFight)) s.rebuild();
            });
    c.row(
        new KButton("View report", KButton.Style.PRIMARY, () -> FightActions.viewInBrowser(f))
            .content(),
        new KButton("Watch in Memory", () -> MemoryLink.watch(f, s))
            .enabled(memory == MemoryLink.State.FOUND)
            .tooltip(
                switch (memory) {
                  case FOUND -> "Opens the saved Memory clip just before this fight, following"
                      + " you. Watching leaves the world you are in, after asking.";
                  case NONE -> "No saved Memory clip shows this fight";
                  case LOOKING -> "Looking for a Memory clip…";
                })
            .content(),
        exportButton(true),
        new KButton("Delete", KButton.Style.DANGER, () -> confirmDelete(f)).content());
    c.heading(
        resultLabel(f) + " / " + duration(f.durationNanos()),
        f.manual() ? "Manual session" : opponent(f.opponentLabel(), f.opponent()));
    c.text(provenance(f.resolution()));
    String against = HistoryQuery.opponent(f);
    if (against != null) {
      var o = HistoryQuery.against(PhenomenaClient.history, against);
      if (o.recordings() > 1) c.text(record(o));
    }
    c.stats(
        List.of(
            stat(
                "accuracy",
                percent(Aggregate.trendValue(f, TrendMetric.ACCURACY)),
                st.hits + " / " + st.accuracyDenominator()),
            stat(
                "averageReach",
                meters(Aggregate.trendValue(f, TrendMetric.REACH)),
                "max " + meters(st.reachCount == 0 ? Double.NaN : st.maxReach)),
            stat("jumpCandidates", Integer.toString(st.jumpCandidates), "success not measured"),
            critStat(st.crits, st.hits),
            comboStat(st.bestCombo, st.combos)));

    var full = DataCache.full(f.id());
    if (full == null) {
      if (!DataCache.loading(f.id()))
        DataCache.requestTimeline(
            f.id(),
            () -> {
              if (s.state.detail && f.id().equals(s.state.selectedFight)) s.rebuild();
            });
      c.note(
          DataCache.loading(f.id())
              ? "Loading timeline from disk..."
              : "Timeline unavailable for this recording.");
      return;
    }
    var a = DataCache.analytics(full);
    c.heading("Reach per hit", "seconds into the recording");
    var est = a.misses.stream().filter(m -> m.geometry() && m.estimatedReach() >= 0).toList();
    c.block(
        c.chartHeight(),
        new Chart(
            List.of(
                new Series(
                    "Hit distance",
                    a.hits.stream().mapToDouble(FightAnalytics.Hit::time).toArray(),
                    a.hits.stream().mapToDouble(FightAnalytics.Hit::reach).toArray(),
                    Theme.SERIES_1,
                    Mark.POINTS),
                new Series(
                    "Estimated, no hit",
                    est.stream().mapToDouble(FightAnalytics.Miss::time).toArray(),
                    est.stream().mapToDouble(FightAnalytics.Miss::estimatedReach).toArray(),
                    Theme.SERIES_2,
                    Mark.HOLLOW)),
            0,
            Double.NaN,
            "m",
            "s",
            null,
            grid(),
            true,
            "No reach samples"));
  }
}
