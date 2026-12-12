package dev.phenomena.gui.screens;

import static dev.phenomena.analytics.Format.*;
import static dev.phenomena.gui.screens.AnalysisSupport.*;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.CrashQuarantine;
import com.aurora.client.health.FeatureHealth;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.analytics.*;
import dev.phenomena.combat.tracking.ClientCapture;
import dev.phenomena.gui.Notices;
import dev.phenomena.gui.components.*;
import dev.phenomena.gui.components.Blocks.*;
import dev.phenomena.gui.pixel.Pixel;
import dev.phenomena.gui.theme.Theme;
import dev.phenomena.gui.ui.UiState;
import dev.phenomena.recording.RecordingCommands;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;

/**
 * The landing tab, and what Pulsar's feature card opens: capture status with the one action that
 * applies now (turn on, start or end a recording), the headline figures over the chosen scope,
 * accuracy and reach trends, and the newest recordings.
 */
final class OverviewPage implements PhenomenaScreen.Page {
  private static final String FEATURE = "pulsar";
  private static final int RECENT = 5, ROW_H = 30;
  private final PhenomenaScreen s;

  OverviewPage(PhenomenaScreen s) {
    this.s = s;
  }

  @Override
  public String title() {
    return "Overview";
  }

  @Override
  public String context() {
    return PhenomenaClient.history.isEmpty() ? null : coverage(aggregate(s), s.state.scope);
  }

  @Override
  public List<AbstractWidget> toolbar(PhenomenaScreen screen) {
    return PhenomenaClient.history.isEmpty() ? List.of() : scopeToolbar(screen);
  }

  @Override
  public Object liveKey() {
    var cfg = PhenomenaClient.config;
    return (AuroraConfig.get().pulsarEnabled ? 1 : 0)
        | (CrashQuarantine.isQuarantined(FEATURE) ? 2 : 0)
        | (PhenomenaClient.recording.manual() ? 4 : 0)
        | (cfg.tracking ? 8 : 0) | (cfg.recording ? 16 : 0)
        | (Minecraft.getInstance().level != null ? 32 : 0);
  }

  @Override
  public void build(Content c) {
    status(c);
    if (PhenomenaClient.history.isEmpty()) {
      c.heading("No recordings yet");
      c.text(
          "Pulsar saves automatic fights with a win or loss. Use Start recording to keep a session"
              + " regardless of the result. Recordings stay on this computer.");
      c.heading("Watch your fights in Memory");
      c.text("Turn on Memory before joining a world. Save an offered clip here or in chat,"
          + " then open the replay from History.");
      return;
    }
    var a = aggregate(s);
    s.replay.select(PhenomenaClient.history.getFirst());
    ReplayRow.add(c, PhenomenaClient.history.getFirst(), true);
    headline(c, a);
    results(c, a);
    trends(c, a);
    recent(c);
  }

  // ---- status ------------------------------------------------------------------

  /** What the card says and the one action it offers. */
  private record Status(int dot, String title, String detail, String action, Runnable run, boolean enabled) {}

  private Status current() {
    var cfg = AuroraConfig.get();
    var r = PhenomenaClient.recording;
    boolean world = Minecraft.getInstance().level != null;
    if (CrashQuarantine.isQuarantined(FEATURE))
      return new Status(Theme.WARN(), "Turned off after a crash",
          "Pulsar was stopped to keep the game running. Past recordings stay viewable.",
          "Turn back on", this::turnOn, true);
    if (!cfg.pulsarEnabled) {
      String note = FeatureHealth.noteFor(FEATURE);
      return new Status(Theme.DIM(), "Pulsar is off",
          note != null ? note : "Turn it on to capture fights. Past recordings stay viewable.",
          "Turn on", this::turnOn, note == null);
    }
    if (!world && !r.manual())
      return new Status(Theme.MUTED(), "Waiting for a world",
          "Join a world to record. You can review saved fights here.", "Start recording", this::start, false);
    if (r.manual())
      return new Status(Theme.accent(), "Recording",
          "Manual session / " + duration(r.duration(ClientCapture.now())),
          "End recording", this::end, true);
    String saving = PhenomenaClient.config.recording ? "" : " Finished fights are not saved.";
    if (!PhenomenaClient.config.tracking)
      return new Status(Theme.MUTED(), "Automatic capture off",
          "Start a recording yourself, or turn automatic capture on in Settings." + saving,
          "Start recording", this::start, world);
    var e = PhenomenaClient.engine;
    return switch (e.state()) {
      case ENGAGED -> new Status(Theme.OK(), "In a fight", hits(e.stats().hits) + " so far." + saving,
          "Start recording", this::start, world);
      case ENDING -> new Status(Theme.OK(), "Fight ending", "Settling the result." + saving,
          "Start recording", this::start, world);
      default -> new Status(Theme.OK(), "Ready",
          "Your next fight is captured automatically." + saving, "Start recording", this::start, world);
    };
  }

  private void status(Content c) {
    var font = Minecraft.getInstance().font;
    Status built = current();
    int h = c.compact ? 29 : 40, pad = 8;
    int buttonW = Math.min(c.width / 3, font.width(built.action()) + 28);
    int textW = c.width - buttonW - 3 * pad - 10;
    int top = c.y();
    c.block(h, c.width - buttonW - pad - 4, new Block() {
      @Override
      public void render(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y, int w, int h2, int mx, int my) {
        Status now = current();
        com.aurora.client.ui.component.MaterialSurface.inset(g, x, y, c.width, h2, Theme.radius(), false);
        int mid = y + h2 / 2;
        Pixel.rounded(g, x + pad, mid - 9, 6, 6, 3, now.dot()); // centred on the title line
        int tx = x + pad + 10;
        g.text(font, com.aurora.client.ui.util.AuroraFontRenderer.role(KButton.fit(font, now.title(), textW),
            com.aurora.client.ui.util.AuroraFontRenderer.Role.HEADING), tx, mid - 10, Theme.TEXT(), false);
        // The detail under the status headline is a caption (Aurora design language section 4.1).
        g.text(font, com.aurora.client.ui.util.AuroraFontRenderer.caption(
                com.aurora.client.ui.util.AuroraFontRenderer.ellipsizeCaption(font, now.detail(), textW)),
            tx, com.aurora.client.ui.util.AuroraFontRenderer.captionY(font, mid + 2, -1), Theme.MUTED(), false);
        if (com.aurora.client.ui.util.AuroraFontRenderer.captionWidth(font, now.detail()) > textW && Viewport.contains(mx, my)
            && com.aurora.client.ui.component.TooltipPresenter.hit(x, y, w, h2, mx, my))
          com.aurora.client.ui.component.TooltipPresenter.offer(this, now.title() + ". " + now.detail(), x, y, w, h2);
      }

      @Override
      public List<String> narration() {
        Status now = current();
        return List.of(now.title() + ". " + now.detail());
      }

      @Override
      public boolean liveNarration() {
        return true;
      }
    });
    var button = new KButton("status-action", KButton.Style.PRIMARY, built::action, built.run())
        .enabled(built.enabled())
        .content();
    c.add(button, c.width - buttonW - pad, top + (h - c.rowH) / 2, buttonW, c.rowH);
  }

  private void turnOn() {
    var cfg = AuroraConfig.get();
    CrashQuarantine.unquarantine(FEATURE, cfg);
    cfg.pulsarEnabled = true;
    FeatureHealth.enforce(cfg); // a gate whose mixin did not attach goes straight back off
    AuroraConfig.save();
    Notices.post(cfg.pulsarEnabled ? "Pulsar is on" : "Pulsar cannot run in this session",
        cfg.pulsarEnabled ? Notices.Level.OK : Notices.Level.ERROR);
    s.rebuild();
  }

  private void start() {
    RecordingCommands.start();
    s.rebuild();
  }

  private void end() {
    RecordingCommands.end();
    s.rebuild();
  }

  // ---- figures -------------------------------------------------------------------

  private Stat metric(UiState.Tab tab, Stat stat) {
    return new Stat(stat.label(), stat.value(), stat.caption(), stat.help(), tab.label, () -> {
      s.state.openMetric(tab);
      s.rebuild();
    });
  }

  private void headline(Content c, Aggregate a) {
    var reach = a.reach;
    String window = reach.count() == 0 ? "No per-hit samples" : reach.mixed() ? "Per recording"
        : number(reach.target(), 2) + " ± " + number(reach.tolerance(), 2) + " m";
    c.stats(
        List.of(
            metric(UiState.Tab.AIM,
                stat("accuracy", percent(a.accuracy()), a.hits + " / " + a.accuracyDenominator() + " attacks")),
            metric(UiState.Tab.REACH,
                stat("averageReach", meters(a.averageReach()),
                    a.reachCount == 0 ? "No eligible hits" : "max " + meters(a.maxReachOrNaN()))),
            // The card's label is shortened for narrow columns; its help keeps the full name.
            metric(UiState.Tab.REACH,
                withLabel(stat("reachWithin", percent(reach.withinPercent()), window), "Within target")),
            metric(UiState.Tab.JUMP,
                stat("jumpCandidates", Integer.toString(a.jumpCandidates), "success not measured")),
            critStat(a.critFights == 0 ? null : a.crits, a.critHits),
            comboStat(a.critFights == 0 ? null : a.bestCombo, a.combos)));
  }

  /** Keep undecided manual sessions out of the win and loss counts. */
  private void results(Content c, Aggregate a) {
    int wins = 0, losses = 0, draws = 0;
    for (var fight : a.chronological) {
      switch (fight.outcome()) {
        case WIN -> wins++;
        case LOSS -> losses++;
        case DRAW -> draws++;
        default -> { }
      }
    }
    if (wins + losses + draws == 0) {
      c.heading("Attacks", "across " + recordings(a.fights));
      c.stackBar(new StackBar(
          new String[] {"Hits", "Misses", "Uncertain", "Blocked"},
          new int[] {a.hits, a.emptyMisses, a.uncertain, a.shieldBlocks},
          new int[] {Theme.SERIES_1, Theme.SERIES_2, Theme.MUTED(), Theme.SERIES_3}));
    } else {
      c.heading("Results", "across " + recordings(a.fights));
      c.stackBar(new StackBar(
          new String[] {"Wins", "Losses", "Draws", "Other"},
          new int[] {wins, losses, draws, a.fights - wins - losses - draws},
          new int[] {Theme.SERIES_1, Theme.SERIES_2, Theme.SERIES_3, Theme.MUTED()}));
    }
  }

  private void trends(Content c, Aggregate a) {
    c.heading("Trends", "Click a point to open its recording");
    c.pair(c.chartHeight(Chart.TREND_HEADER) + Chart.TREND_HEADER, 150,
        trend(s, a, TrendMetric.ACCURACY, Theme.SERIES_1),
        trend(s, a, TrendMetric.REACH, Theme.SERIES_3));
  }

  private void recent(Content c) {
    var fights = PhenomenaClient.history; // Maintained newest first by capture and storage load.
    var shown = List.copyOf(fights.subList(0, Math.min(RECENT, fights.size())));
    c.heading("Recent recordings", "newest first");
    c.widget(
        new FightList(
            shown,
            s.replay.saved(),
            ROW_H,
            () -> s.state.selectedFight,
            id -> s.state.selectedFight = id,
            id -> {
              s.state.openFight(id);
              s.rebuild();
            },
            s::reveal),
        FightList.heightFor(shown.size(), ROW_H));
    String all = "All " + recordings(fights.size());
    int w = Minecraft.getInstance().font.width(all) + 28;
    c.add(new KButton(all, () -> {
      s.state.closeDetail();
      s.selectTab(UiState.Tab.HISTORY);
    }).content(), c.width - w, c.y(), w, c.rowH);
    c.space(c.rowH + c.gap);
  }
}
