package dev.phenomena.gui.screens;

import static dev.phenomena.analytics.Format.*;
import static dev.phenomena.gui.screens.AnalysisSupport.*;

import com.aurora.client.memory.MemoryClipFile;
import com.aurora.client.memory.MemoryTimelineView;
import com.aurora.client.pulsar.PulsarMemory;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.analytics.*;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.gui.DataCache;
import dev.phenomena.gui.FightActions;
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
  private static final int ROW_H = 30;
  private final PhenomenaScreen s;
  private FightAnalytics reviewSource;
  private MemoryClipFile.Meta reviewClip;
  private List<PulsarMemory.Moment> moments = List.of();
  private boolean hasPlayablePoint;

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

  @Override
  public Object liveKey() {
    return List.of(PhenomenaClient.recording.manual(),
        com.aurora.client.config.AuroraConfig.get().pulsarEnabled, Minecraft.getInstance().level != null);
  }

  private void recording(Content c) {
    boolean manual = PhenomenaClient.recording.manual();
    c.row(
        new KButton(manual ? "End recording" : "Start recording", KButton.Style.PRIMARY, () -> {
          if (manual) RecordingCommands.end();
          else RecordingCommands.start();
          s.rebuild();
        }).enabled(manual || (com.aurora.client.config.AuroraConfig.get().pulsarEnabled
            && Minecraft.getInstance().level != null)).content(),
        new KButton("Recordings folder", () -> FightActions.openFolder(SafePaths.Managed.FIGHTS))
            .tooltip("phenomena/fights in the Minecraft game directory").content(),
        new KButton("Exports folder", () -> FightActions.openFolder(SafePaths.Managed.EXPORTS))
            .tooltip("phenomena/exports in the Minecraft game directory").content());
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
    var selected = selected();
    boolean has = selected != null;
    s.replay.select(selected);
    // Keep the list at the same height when a selection changes or the library scan completes.
    boolean offer = has && s.replay.offered();
    boolean playable = has && s.replay.match() != null;
    var replay = offer
        ? new KButton("Save clip", () -> s.replay.save(selected)).tooltip("Save the clip offered in chat.")
        : has && s.replay.saving() ? new KButton("Saving…", () -> {}).enabled(false)
        : new KButton("Watch", () -> s.replay.watch(s)).enabled(playable)
            .tooltip(!has ? "Select a recording" : playable ? "Watch in Memory"
                : s.replay.looking() ? "Looking for a replay…" : "No compatible replay");
    if (!opponents.isEmpty()) opponentFilter(c, opponents);
    c.row(
        new KButton("Details", () -> open(s.state.selectedFight)).enabled(has).content(),
        replay.content(),
        new KButton("Report", () -> FightActions.viewInBrowser(selected()))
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
    if (!fights.isEmpty()) c.text(fights.size() + " shown. Click the selected row or press Enter for details.");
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

  private void refreshTimeline(FightRecord f) {
    if (com.aurora.client.adapter.NativeUi.screen(Minecraft.getInstance()) == s
        && s.state.detail && f.id().equals(s.state.selectedFight)) s.rebuild();
  }

  private void detail(Content c, FightRecord f) {
    var st = f.statistics();
    s.replay.select(f);
    ReplayRow.add(c, f, false);
    c.row(
        new KButton("View report", KButton.Style.PRIMARY, () -> FightActions.viewInBrowser(f)).content(),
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
            stat("emptyMisses", Integer.toString(st.emptyMisses), "aimed, no hit"),
            stat("jumpCandidates", Integer.toString(st.jumpCandidates), "success not measured"),
            critStat(st.crits, st.hits),
            comboStat(st.bestCombo, st.combos)));

    var full = DataCache.full(f.id());
    if (full == null) {
      if (DataCache.failed(f.id())) {
        c.note("Couldn't load the timeline. The recording summary is still available.");
        c.row(new KButton("Retry timeline", () -> {
          DataCache.requestTimeline(f.id(), () -> refreshTimeline(f));
          s.rebuild();
        }).content());
        return;
      }
      if (!DataCache.loading(f.id()))
        DataCache.requestTimeline(f.id(), () -> refreshTimeline(f));
      c.note(
          DataCache.loading(f.id())
              ? "Loading timeline from disk..."
              : "Timeline unavailable for this recording.");
      return;
    }
    var a = DataCache.analytics(full);
    var replays = reviewAttacks(c, f, a);
    c.heading("Reach per hit", replays == null ? "Time into the fight" : "Click a point to replay");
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
            "No reach samples", a.duration).replays(replays));
  }

  /** Only build controls for one row, even for a long manual session. */
  private Chart.Replays reviewAttacks(Content c, FightRecord fight, FightAnalytics analytics) {
    var match = s.replay.match();
    if (match == null) return null;
    var clip = match.item();
    if (reviewSource != analytics || !clip.meta().equals(reviewClip)) {
      reviewSource = analytics;
      reviewClip = clip.meta();
      moments = PulsarMemory.moments(reviewClip, fight.startEpochMillis(), analytics.hits, analytics.misses);
      hasPlayablePoint = moments.stream().anyMatch(m -> Double.isFinite(m.reach()) && m.reach() >= 0);
    }
    if (moments.isEmpty()) return null;
    var attacks = moments;
    var replays = new Chart.Replays() {
      @Override public int find(int group, double seconds) {
        return PulsarMemory.momentIndex(attacks, seconds, group == 0);
      }

      @Override public void open(int index) {
        s.state.showAttack(index);
        s.replay.watch(s, clip, attacks.get(index).offsetMs());
      }
    };

    var font = s.getFont();
    int column = font.width("Unconfirmed · " + MemoryTimelineView.formatPrecise(moments.getLast().fightMs())) + 20;
    int perPage = Math.clamp((c.width + 4) / (column + 4), 1, 4);
    int firstMoment = s.state.firstAttack(moments.size(), perPage);
    int end = Math.min(firstMoment + perPage, moments.size());
    boolean paged = moments.size() > perPage;
    c.heading("Watch an attack", paged ? (firstMoment + 1) + "–" + end + " of " + moments.size() : "Time into the fight");
    KButton[] buttons = new KButton[end - firstMoment];
    for (int i = firstMoment; i < end; i++) {
      var moment = moments.get(i);
      String outcome = switch (moment.outcome()) {
        case HIT -> "Hit";
        case EMPTY -> "Empty swing";
        case UNCONFIRMED -> "Unconfirmed";
      };
      String label = outcome + " · " + MemoryTimelineView.formatPrecise(moment.fightMs());
      String reach = Double.isFinite(moment.reach()) && moment.reach() >= 0
          ? (moment.outcome() == PulsarMemory.Outcome.HIT ? " · " : " · Estimated ") + meters(moment.reach()) : "";
      String tip = label + reach + ". Watch in Memory from " + MemoryTimelineView.formatPrecise(moment.offsetMs()) + ".";
      int index = i;
      buttons[i - firstMoment] = new KButton(label, () -> replays.open(index)).content().tooltip(tip);
    }
    c.row(buttons);
    if (paged) {
      c.row(
          new KButton("Earlier attacks", () -> { s.state.showAttack(firstMoment - perPage); s.rebuild(); })
              .content().enabled(firstMoment > 0),
          new KButton("Later attacks", () -> { s.state.showAttack(firstMoment + perPage); s.rebuild(); })
              .content().enabled(end < moments.size()));
    }
    return hasPlayablePoint ? replays : null;
  }
}
