package dev.phenomena.gui.screens;

import static dev.phenomena.analytics.Format.*;
import static dev.phenomena.gui.screens.AnalysisSupport.*;

import com.aurora.client.memory.MemoryClipFile;
import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryTimelineView;
import com.aurora.client.pulsar.PulsarMemory;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.ui.component.Button;
import dev.phenomena.PulsarLabels;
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
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;

/**
 * Manual recording controls and local recording management. The list works on in-memory
 * summaries; a fight's full timeline is loaded from disk only when its details are opened.
 */
final class HistoryPage implements PhenomenaScreen.Page {
  private static final int ROW_H = 30;
  private final PhenomenaScreen s;
  private boolean headerRecording;
  private FightAnalytics reviewSource;
  private MemoryClipFile.Meta reviewClip;
  private List<PulsarMemory.Moment> moments = List.of();
  private int playableCount;
  private boolean playableHit;
  private int attackTop, attackBottom;
  private PulsarMemory.Moment selectedMoment;
  private List<FightAnalytics.Miss> estimates;
  private List<Series> distances;
  private PulsarMemory.AttackIndex attackIndex;
  private EditBox search;
  private long indexedVersion = -1;
  private HistoryQuery.Search index;
  private List<HistoryQuery.Opponent> opponents = List.of();
  private List<String> opponentLabels = List.of();
  private final Map<String, Integer> opponentIndex = new HashMap<>();
  private List<FightRecord> results = List.of();
  private String builtQuery = "";
  private record Filters(long version, String query, HistoryQuery.OutcomeFilter outcome,
      HistoryQuery.Sort sort, String opponent, PulsarMemory.ReplayFilter replay) {}
  private Filters filters;
  private PulsarMemory.Catalog<MemoryClips.Entry> catalog;
  private List<String> replayOptions;
  private FightList table;
  private String countLabel;
  private KButton opponentMenu;
  private boolean inlineOpponent;

  private void prepareFilters() {
    if (index == null || PhenomenaClient.historyVersion != indexedVersion) {
      indexedVersion = PhenomenaClient.historyVersion;
      index = new HistoryQuery.Search(PhenomenaClient.history, PulsarLabels::opponent);
      // A generic alias can identify several people. Never combine their records or expose the raw picker.
      opponents = com.aurora.client.util.StreamerMode.hideOtherNames() ? List.of()
          : HistoryQuery.opponents(PhenomenaClient.history);
      var labels = new ArrayList<String>(opponents.size() + 1);
      labels.add("All opponents");
      opponentIndex.clear();
      for (var o : opponents) {
        opponentIndex.put(o.name(), labels.size());
        labels.add(o.name() + " (" + o.recordings() + ")");
      }
      opponentLabels = List.copyOf(labels);
    }
    if (s.state.opponent != null && !opponentIndex.containsKey(s.state.opponent))
      s.state.opponent = null;
    opponentMenu = opponents.isEmpty() ? null : opponentFilter();
  }

  HistoryPage(PhenomenaScreen s) {
    this.s = s;
  }

  void resetLabels() {
    search = null;
    index = null;
    filters = null;
    table = null;
  }

  private FightRecord selected() {
    return DataCache.summary(s.state.selectedFight);
  }

  @Override
  public String title() {
    var f = selected();
    return s.state.detail && f != null
        ? (f.manual() ? "Manual session / " : "Fight / ") + historyTime(f.startEpochMillis())
        : "History";
  }

  @Override
  public String context() {
    return s.state.detail || PhenomenaClient.history.isEmpty() ? null : countLabel;
  }

  @Override
  public List<AbstractWidget> toolbar(PhenomenaScreen screen) {
    if (PhenomenaClient.history.isEmpty()) return List.of();
    if (s.state.detail && selected() != null)
      return List.of(
          new KButton(
                  s.state.detailBackLabel(),
                  KButton.Style.NORMAL,
                  () -> {
                    s.state.backFromDetail();
                    s.rebuild();
                  })
              .size(screen.getFont().width(s.state.detailBackLabel()) + 28, 14),
          resultMenu(screen));
    prepareFilters();
    var filters = HistoryQuery.OutcomeFilter.values();
    var sorts = HistoryQuery.Sort.values();
    var outcome = screen.dropdown("filter", () -> s.state.outcome.label,
        Arrays.stream(filters).map(f -> f.label).toList(), () -> s.state.outcome.ordinal(),
        i -> { s.state.outcome = filters[i]; s.state.restartResults(); });
    var sort = screen.dropdown("sort", () -> "Sort: " + s.state.sort.label,
        Arrays.stream(sorts).map(v -> v.label).toList(), () -> s.state.sort.ordinal(),
        i -> { s.state.sort = sorts[i]; s.state.restartResults(); });
    if (search == null) {
      search = new EditBox(screen.getFont(), 0, 0, 120, 16, Component.literal("Search by opponent, date, result or saved clip"));
      search.setMaxLength(64);
      search.setValue(s.state.historyQuery);
      search.setResponder(value -> {
        s.state.historyQuery = value;
        s.state.restartResults();
      });
    }
    int free = screen.toolbarWidth() - outcome.getWidth() - sort.getWidth() - 8;
    // The count sits beside the page title. Move the opponent menu below on narrow screens.
    inlineOpponent = opponentMenu != null && free >= 160;
    if (inlineOpponent) {
      int width = Math.clamp(opponentMenu.getWidth(), 80, Math.min(112, free - 80));
      opponentMenu.setWidth(width);
      free -= width + 4;
    }
    search.setWidth(Math.max(48, free));
    search.setHint(Component.literal(search.getWidth() < 110 ? "Search" : "Search recordings"));
    return inlineOpponent ? List.of(search, opponentMenu, outcome, sort) : List.of(search, outcome, sort);
  }

  boolean queryChanged() {
    return !s.state.detail && !PhenomenaClient.history.isEmpty() && !builtQuery.equals(s.state.historyQuery);
  }

  boolean searchKey(KeyEvent key) {
    if (s.state.detail || search == null || PhenomenaClient.history.isEmpty()) return false;
    if (key.key() == InputConstants.KEY_F && key.hasControlDownWithQuirk()) {
      s.setFocused(search);
      search.moveCursorToEnd(false);
      search.setHighlightPos(0);
      return true;
    }
    if (s.getFocused() != search) return false;
    if (key.key() == InputConstants.KEY_ESCAPE) {
      if (search.getValue().isEmpty()) s.setFocused(null);
      else search.setValue("");
      return true;
    }
    switch (key.key()) {
      case InputConstants.KEY_UP, InputConstants.KEY_DOWN, InputConstants.KEY_PAGEUP, InputConstants.KEY_PAGEDOWN,
          InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
        if (queryChanged() || indexedVersion != PhenomenaClient.historyVersion || catalog != s.replay.catalog())
          s.rebuild();
        if (!results.isEmpty()) table.navigate(key);
        return true;
      }
      default -> { return false; }
    }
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
        i -> FightActions.correct(s.state.selectedFight, RESULTS[i]))
        .enabled(FightActions.active(s.state.selectedFight) != FightActions.Action.DELETE);
  }

  @Override
  public void build(Content c) {
    var f = selected();
    if (s.state.detail && f != null) {
      if (!headerRecording) c.actions(recordButton().content());
      detail(c, f);
      c.heading("Manage recording");
      c.setting("Delete this recording", "Saved clips and exported reports stay on disk.", deleteButton());
    } else {
      s.state.closeDetail();
      list(c);
    }
  }

  @Override
  public Object liveKey() {
    var active = FightActions.active(s.state.selectedFight);
    return (active == null ? 0 : (active.ordinal() + 1) << 3)
        | (PhenomenaClient.recording.manual() ? 1 : 0)
        | (com.aurora.client.config.AuroraConfig.get().pulsarEnabled ? 2 : 0)
        | (PhenomenaClient.liveWorld() ? 4 : 0);
  }

  void headerRecording(boolean shown) { headerRecording = shown; }

  KButton recordButton() {
    boolean manual = PhenomenaClient.recording.manual();
    return new KButton(manual ? "End recording" : "Start recording", KButton.Style.PRIMARY, () -> {
      if (manual) RecordingCommands.end();
      else RecordingCommands.start();
      s.rebuild();
    }).enabled(manual || (com.aurora.client.config.AuroraConfig.get().pulsarEnabled
        && PhenomenaClient.liveWorld())).tooltip(manual ? "Save this manual session."
            : "Join a world with Pulsar enabled to start a manual session.");
  }

  private void recording(Content c) {
    var modes = PulsarMemory.ReplayFilter.values();
    var footage = s.dropdown("footage", () -> s.state.replayFilter == PulsarMemory.ReplayFilter.ALL
            ? "Replays: All" : s.state.replayFilter.label,
        replayOptions == null ? Arrays.stream(modes).map(mode -> mode.label).toList() : replayOptions,
        () -> s.state.replayFilter.ordinal(), i -> {
          s.state.replayFilter = modes[i];
          s.state.restartResults();
        }).enabled(!PhenomenaClient.history.isEmpty()).tooltip("Filter by the best replay in Memory. Recording pauses do not count as footage.");
    var folders = s.dropdown("folders", () -> "Open folder", List.of("Recordings folder", "Exports folder"),
        () -> -1, i -> FightActions.openFolder(i == 0 ? SafePaths.Managed.FIGHTS : SafePaths.Managed.EXPORTS));
    if (headerRecording) c.row(folders.content(), footage.content());
    else c.row(recordButton().content(), folders.content(), footage.content());
  }

  private void list(Content c) {
    if (PhenomenaClient.history.isEmpty()) {
      replayOptions = null;
      recording(c);
      c.guide("history", "No recordings yet", AnalysisSupport.captureStep());
      AnalysisSupport.captureActions(c);
      return;
    }
    builtQuery = s.state.historyQuery;
    boolean filtering = s.state.replayFilter != PulsarMemory.ReplayFilter.ALL;
    if ((!builtQuery.isBlank() || filtering) && (s.replay.checkingHistory() || s.replay.looking())) {
      filters = null;
      s.replay.select(selected(), true);
      countLabel = null;
      results = List.of();
      replayOptions = null;
      recording(c);
      c.text("Looking for saved clips…");
      return;
    }
    var next = new Filters(indexedVersion, builtQuery, s.state.outcome, s.state.sort, s.state.opponent, s.state.replayFilter);
    if (!next.equals(filters) || catalog != s.replay.catalog()) {
      filters = next;
      catalog = s.replay.catalog();
      var matching = HistoryQuery.apply(index.matching(builtQuery, catalog.searchNames()),
          next.outcome(), next.sort(), next.opponent());
      replayOptions = s.replay.checkingHistory() ? null : PulsarMemory.ReplayFilter.options(catalog, matching);
      results = filtering ? matching.stream().filter(f -> next.replay().accepts(catalog, f.id())).toList() : matching;
      table = new FightList(results, catalog, ROW_H, () -> s.state.selectedFight,
          id -> {
            if (id.equals(s.state.selectedFight)) return;
            s.state.selectedFight = id;
            s.rebuild(); // Refresh actions, keeping the mounted list and formatted rows.
          }, this::open, s::reveal);
    }
    recording(c);
    var fights = results;
    int total = PhenomenaClient.history.size();
    countLabel = fights.size() == total ? recordings(total) : fights.size() + " of " + total;
    if (table.indexOf(s.state.selectedFight) < 0)
      s.state.selectedFight = fights.isEmpty() ? null : fights.getFirst().id();
    var selected = selected();
    boolean has = selected != null;
    s.replay.select(selected, true);
    if (opponentMenu != null && !inlineOpponent)
      c.setting("Opponent", "Filter fights by opponent", opponentMenu.content());
    if (s.state.opponent != null)
      c.text(record(opponents.get(opponentIndex.get(s.state.opponent) - 1)));
    if (s.replay.incomplete() && (filtering || !builtQuery.isBlank()))
      c.setting("Some clips could not be checked", "Results may change when all files can be read.",
          new KButton("Retry", s.replay::retry).enabled(!s.replay.looking()).content());
    if (fights.isEmpty()) {
      c.heading("No matching recordings");
      if (filtering && builtQuery.isBlank() && s.state.opponent == null && s.state.outcome == HistoryQuery.OutcomeFilter.ALL) {
        c.text(switch (s.state.replayFilter) {
          case FULL -> "No playable clip covers the whole fight. Check partial replays or extend the Memory buffer for future fights.";
          case PARTIAL -> "No fight here has a replay covering only part of it.";
          case OTHER -> "No fight here needs a different Minecraft version to play its linked clip.";
          case NONE -> "Every recording here already has a replay.";
          default -> com.aurora.client.memory.MemoryStatus.fightHint();
        });
        if (s.state.replayFilter == PulsarMemory.ReplayFilter.PLAYABLE || s.state.replayFilter == PulsarMemory.ReplayFilter.FULL)
          AnalysisSupport.captureActions(c);
      }
      c.text("Show " + (total == 1 ? "the only recording" : "all " + recordings(total)) + " and keep your sort order.");
      c.row(new KButton("Clear filters", KButton.Style.PRIMARY, this::clearFilters).content());
      return;
    }
    // Keep the list at the same height when a selection changes or the library scan completes.
    boolean offer = has && s.replay.offered();
    boolean playable = has && s.replay.match() != null;
    var other = s.replay.otherVersion();
    var replay = offer
        ? new KButton("Save clip", () -> s.replay.save(selected)).tooltip("Save the clip offered in chat.")
        : has && s.replay.saving() ? new KButton("Saving…", () -> {}).enabled(false)
        : other != null ? new KButton("Find clip", s::locateClip)
            .tooltip("Find this clip in Memory Library. Playback needs Minecraft " + other.meta().minecraftVersion() + ".")
        : has && !playable && s.replay.incomplete() ? new KButton("Retry", s.replay::retry).enabled(!s.replay.looking())
            .tooltip("Couldn’t check every Memory clip. Look again for a replay.")
        : new KButton("Watch", () -> s.replay.watch(s)).enabled(playable)
            .tooltip(!has ? "Select a recording" : playable ? "Watch in Memory"
                : s.replay.looking() ? "Looking for a replay…" : "No compatible replay");
    c.recordings(table, fights.size(), ROW_H,
        new KButton("Details", KButton.Style.PRIMARY, () -> open(s.state.selectedFight)).enabled(has).content(),
        replay.content(),
        reportButton(false), exportButton());
  }

  private void clearFilters() {
    s.state.clearHistoryFilters();
    search.setValue("");
    s.rebuild();
    s.setFocused(search);
  }

  private KButton opponentFilter() {
    return s.dropdown(
            "opponent",
            () -> s.state.opponent == null ? "All opponents" : s.state.opponent,
            opponentLabels,
            () -> opponentIndex.getOrDefault(s.state.opponent, 0),
            i -> {
              s.state.opponent = i == 0 ? null : opponents.get(i - 1).name();
              s.state.restartResults();
            });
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

  private KButton reportButton(boolean detail) {
    var active = FightActions.active(s.state.selectedFight);
    return new KButton(active == FightActions.Action.REPORT ? "Opening…" : detail ? "View report" : "Report",
        detail ? KButton.Style.PRIMARY : KButton.Style.NORMAL, () -> FightActions.viewInBrowser(selected()))
        .enabled(active == null && selected() != null).content();
  }

  private KButton deleteButton() {
    var active = FightActions.active(s.state.selectedFight);
    return new KButton(active == FightActions.Action.DELETE ? "Deleting…" : "Delete",
        KButton.Style.DANGER, () -> confirmDelete(selected())).enabled(active == null && selected() != null).content();
  }

  private KButton exportButton() {
    var active = FightActions.active(s.state.selectedFight);
    return new KButton(active == FightActions.Action.EXPORT ? "Saving…" : "Export", () -> FightActions.export(selected()))
        .enabled(active == null && selected() != null)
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
        "Delete " + (f.manual() ? "the manual session" : "the fight against " + PulsarLabels.opponent(f))
            + " from " + historyTime(f.startEpochMillis()) + " (" + hits(f.statistics().hits)
            + ")? Saved Memory clips and exported reports will stay on disk.",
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
    c.row(reportButton(true), exportButton());
    c.heading(
        resultLabel(f) + " / " + duration(f.durationNanos()),
        f.manual() ? "Manual session" : PulsarLabels.opponent(f));
    c.text(provenance(f.resolution()));
    boolean pinned = f.id().equals(s.state.comparisonId);
    c.row(new KButton(s.state.comparisonId != null ? "Clear comparison" : "Compare with this", () -> {
      s.state.comparisonId = s.state.comparisonId != null ? null : f.id();
      s.rebuild();
    }).tooltip(s.state.comparisonId != null ? "Stop comparing recordings."
        : "Pin this recording, then open another to compare their results.").content());
    if (s.state.comparisonId == null) {
      var previous = PhenomenaClient.history.stream()
          .filter(other -> !other.manual() && other.startEpochMillis() < f.startEpochMillis())
          .findFirst().orElse(null);
      if (previous != null) c.row(new KButton("Compare previous fight", () -> {
        s.state.comparisonId = previous.id();
        s.rebuild();
      }).tooltip("Compare accuracy, reach, hits and jump timing with the previous fight.").content());
    }
    if (s.state.comparisonId != null && !pinned) {
      var baseline = PhenomenaClient.history.stream().filter(r -> s.state.comparisonId.equals(r.id())).findFirst().orElse(null);
      if (baseline != null) {
        if (s.replay.sharesClip(baseline)) {
          c.row(new KButton("Review both fights", () -> s.replay.watchBoth(s, baseline))
              .tooltip("Open their shared recording with both sets of attack markers. Pick scenes in Edit.").content());
        }
        c.heading("Compared with " + historyTime(baseline.startEpochMillis()), "Earlier selection / current");
        c.text("Accuracy " + percent(Aggregate.trendValue(baseline, TrendMetric.ACCURACY)) + " / "
                + percent(Aggregate.trendValue(f, TrendMetric.ACCURACY)) + "   Reach "
                + meters(Aggregate.trendValue(baseline, TrendMetric.REACH)) + " / "
                + meters(Aggregate.trendValue(f, TrendMetric.REACH)));
        c.text("Hits " + baseline.statistics().hits + " / " + st.hits + "   Jump candidates "
                + baseline.statistics().jumpCandidates + " / " + st.jumpCandidates);
      }
    }
    String against = com.aurora.client.util.StreamerMode.hideOtherNames() ? null : HistoryQuery.opponent(f);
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
                st.reachCount == 0 ? "No eligible hits" : "max " + meters(st.maxReach)),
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
    if (reviewSource != a) {
      estimates = a.misses.stream().filter(m -> m.geometry() && Double.isFinite(m.estimatedReach())
          && m.estimatedReach() >= 0).toList();
      distances = List.of(
          new Series("Hit distance", a.hits.stream().mapToDouble(FightAnalytics.Hit::time).toArray(),
              a.hits.stream().mapToDouble(FightAnalytics.Hit::reach).toArray(), Theme.SERIES_1, Mark.POINTS),
          new Series("Estimated, no hit", estimates.stream().mapToDouble(FightAnalytics.Miss::time).toArray(),
              estimates.stream().mapToDouble(FightAnalytics.Miss::estimatedReach).toArray(), Theme.SERIES_2, Mark.HOLLOW));
    }
    var replays = reviewAttacks(c, f, a, estimates);
    if (a.reach.eligible() == 0 && estimates.isEmpty()) {
      c.note(REACH_REQUIREMENTS);
      return;
    }
    c.heading("How far away was each attack?",
        replays == null ? "Time into the fight" : playableCount == 0 ? "Click a point to inspect"
            : playableCount < moments.size() ? "Click to inspect or replay" : "Click a point to replay");
    Chart chart = new Chart(distances, 0, Double.NaN, "m", "s", null, grid(), true,
        "No reach samples", a.duration).replays(replays);
    if (selectedMoment != null)
      chart.selectedAttack(selectedMoment.fightMs() / 1000.0, selectedMoment.reach());
    c.block(c.chartHeight(), chart);
    c.note("Seconds into the fight · Distance in blocks. Hollow points are estimates for attacks without a hit.");
  }

  private void attackHeading(Content c, PulsarMemory.AttackIndex attacks, String range) {
    String heading = playableCount == 0 ? "Inspect an attack" : playableCount < moments.size()
        ? "Review attacks" : "Watch an attack";
    var outcomes = Arrays.stream(PulsarMemory.Outcome.values()).filter(o -> attacks.size(o) > 0).toList();
    if (outcomes.size() < 2) {
      c.heading(heading, range.isEmpty() ? "Time into the fight" : range);
      return;
    }
    List<String> options = new ArrayList<>();
    options.add("All attacks · " + attacks.size(null));
    for (var outcome : outcomes) {
      String label = switch (outcome) {
        case HIT -> "Hits";
        case EMPTY -> "Empty swings";
        case UNCONFIRMED -> "Unconfirmed";
        case BLOCKED -> "Shield blocks";
      };
      options.add(label + " · " + attacks.size(outcome));
    }
    int selected = s.state.attackFilter() == null ? 0 : outcomes.indexOf(s.state.attackFilter()) + 1;
    var menu = s.dropdown("attack-outcome", () -> options.get(selected), options, () -> selected,
        i -> s.state.filterAttacks(attacks, i == 0 ? null : outcomes.get(i - 1))).content();
    menu.setWidth(options.stream().mapToInt(s.getFont()::width).max().orElseThrow() + 20 + KButton.CHEVRON_SLOT);
    c.filteredHeading(range.isEmpty() ? heading : heading + " · " + range, menu);
  }

  /** Only build controls for one row, even for a long manual session. */
  private Chart.Replays reviewAttacks(Content c, FightRecord fight, FightAnalytics analytics,
                                      List<FightAnalytics.Miss> estimates) {
    var match = s.replay.match();
    var clip = match == null ? null : match.item();
    var meta = clip == null ? null : clip.meta();
    if (reviewSource != analytics || !Objects.equals(meta, reviewClip)) {
      reviewSource = analytics;
      reviewClip = meta;
      moments = PulsarMemory.attacks(meta, fight.startEpochMillis(), analytics);
      attackIndex = new PulsarMemory.AttackIndex(moments);
      s.state.reconcileAttacks(attackIndex);
      playableCount = 0;
      playableHit = false;
      for (var moment : moments) if (moment.playable()) {
        playableCount++;
        if (moment.outcome() == PulsarMemory.Outcome.HIT) playableHit = true;
      }
    }
    if (clip != null) {
      s.replay.reviewMoments(clip, moments);
      if (playableHit)
        c.row(new KButton("Prepare hit highlights", () -> s.replay.highlights(s, clip))
            .tooltip("Select confirmed hits in Memory and open Export. Review the scenes before starting the export.").content());
    }
    selectedMoment = null;
    if (moments.isEmpty()) return null;
    var attacks = moments;
    var indexMap = attackIndex;
    var replays = new Chart.Replays() {
      @Override public int find(int group, int sample) {
        if (group == 0) {
          var hit = analytics.hits.get(sample);
          return PulsarMemory.momentIndex(attacks, hit.time(), hit.attackSequence());
        }
        var miss = estimates.get(sample);
        return PulsarMemory.momentIndex(attacks, miss.time(), miss.sequence());
      }

      @Override public boolean playable(int index) { return attacks.get(index).playable(); }

      @Override public void open(int index) {
        s.state.watchAttack(indexMap, index);
        if (clip != null && playable(index)) s.replay.watch(s, clip, attacks.get(index).offsetMs());
        else {
          s.rebuild();
          s.revealContent(attackTop, attackBottom);
        }
      }
    };

    var font = s.getFont();
    boolean mixed = playableCount > 0 && playableCount < moments.size();
    int padding = mixed ? 10 + 2 * (Button.ICON_EM + Button.ICON_GAP) : 20;
    int column = font.width("Unconfirmed · " + MemoryTimelineView.formatPrecise(moments.getLast().fightMs())) + padding;
    int perPage = Math.clamp((c.width + 4) / (column + 4), 1, 4);
    var filter = s.state.attackFilter();
    int count = indexMap.size(filter);
    int firstMoment = s.state.firstAttack(count, perPage);
    int end = Math.min(firstMoment + perPage, count);
    boolean paged = count > perPage;
    String range = paged ? (firstMoment + 1) + "–" + end + " of " + count : "";
    attackTop = c.y();
    attackHeading(c, indexMap, range);
    int selected = indexMap.position(filter, s.state.watchedAttack());
    if (playableCount == 0 && (selected < firstMoment || selected >= end)) selected = firstMoment;
    String detail = null;
    KButton[] buttons = new KButton[end - firstMoment];
    for (int i = firstMoment; i < end; i++) {
      int index = indexMap.source(filter, i);
      var moment = moments.get(index);
      String label = moment.outcome().label + " · " + MemoryTimelineView.formatPrecise(moment.fightMs());
      String reach = Double.isFinite(moment.reach()) && moment.reach() >= 0
          ? (moment.outcome() == PulsarMemory.Outcome.HIT ? " · " : " · Estimated ") + meters(moment.reach()) : "";
      String explanation = switch (moment.outcome()) {
        case HIT -> "Target " + number(fight.policy().perfectReachTarget(), 2)
            + " ± " + number(fight.policy().perfectReachTolerance(), 2) + " m.";
        case EMPTY -> "No target was selected.";
        case UNCONFIRMED -> "No matching damage confirmation.";
        case BLOCKED -> ("SHIELD_DISABLE".equals(analytics.attemptOutcomes.get(moment.sequence()))
            ? "Shield disabled." : "Shield blocked the swing.") + " Excluded from accuracy.";
      };
      String text = label + reach + " · " + explanation;
      String tip = text + (moment.playable()
          ? " Watch in Memory from " + MemoryTimelineView.formatPrecise(moment.offsetMs()) + "."
          : mixed ? " Outside this replay." : "");
      if (selected == i) {
        selectedMoment = moment;
        if (!moment.playable()) detail = text;
      }
      var style = selected == i ? KButton.Style.PRIMARY : KButton.Style.NORMAL;
      var button = new KButton("attack-" + moment.sequence(), style, () -> label, () -> replays.open(index))
          .content().tooltip(tip);
      if (mixed) button.icon(IconCatalog.glyph(moment.playable() ? "play_arrow" : "info"));
      buttons[i - firstMoment] = button;
    }
    c.row(buttons);
    if (detail != null) c.note(detail);
    else if (mixed) c.note(playableCount + " of " + moments.size()
        + " swings in Memory. Select an info icon for swings outside the clip.");
    attackBottom = c.y();
    if (paged) {
      c.row(
          new KButton("Earlier attacks", () -> { s.state.showAttack(firstMoment - perPage); s.rebuild(); })
              .content().enabled(firstMoment > 0),
          new KButton("Later attacks", () -> { s.state.showAttack(firstMoment + perPage); s.rebuild(); })
              .content().enabled(end < count));
    }
    return replays;
  }
}
