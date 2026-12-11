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
  private static final int RECENT = 5, ROW_H = 22;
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
    return List.of(AuroraConfig.get().pulsarEnabled, CrashQuarantine.isQuarantined(FEATURE),
        PhenomenaClient.recording.manual(), cfg.tracking, cfg.recording, Minecraft.getInstance().level != null);
  }

  @Override
  public void build(Content c) {
    status(c);
    if (PhenomenaClient.history.isEmpty()) {
      c.heading("No recordings yet");
      c.text(
          "Fights are captured automatically while Pulsar is on. To choose when a recording begins"
              + " and ends, use Start recording above or /pulsar start. Recordings stay on this computer.");
      return;
    }
    var a = aggregate(s);
    headline(c, a);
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
    int h = c.compact ? 34 : 40, pad = 8;
    int buttonW = Math.min(c.width / 3, font.width(built.action()) + 28);
    int textW = c.width - buttonW - 3 * pad - 10;
    int top = c.y();
    c.block(h, new Block() {
      @Override
      public void render(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y, int w, int h2, int mx, int my) {
        Status now = current();
        com.aurora.client.ui.component.MaterialSurface.inset(g, x, y, w, h2, Theme.radius(), false);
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
            && com.aurora.client.ui.component.TooltipPresenter.hit(x, y, w - buttonW - pad, h2, mx, my))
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

  private void headline(Content c, Aggregate a) {
    double target = Double.isNaN(a.reachTarget) ? 3 : a.reachTarget;
    double tolerance = Double.isNaN(a.reachTolerance) ? .06 : a.reachTolerance;
    int within = 0;
    for (double v : a.reachValues) if (Math.abs(v - target) <= tolerance + 1e-9) within++;
    int n = a.reachValues.length;
    c.stats(
        List.of(
            stat("accuracy", percent(a.accuracy()), a.hits + " / " + a.accuracyDenominator() + " attacks"),
            stat("averageReach", meters(a.averageReach()), "max " + meters(a.maxReachOrNaN())),
            // The card's label is shortened to fit four across; its help keeps the full name.
            withLabel(stat("reachWithin", n == 0 ? NONE : percent(100.0 * within / n),
                number(target, 2) + " ± " + number(tolerance, 2) + " m"), "Within target"),
            stat("jumpCandidates", Integer.toString(a.jumpCandidates), "success not measured"),
            critStat(a.critFights == 0 ? null : a.crits, a.critHits),
            comboStat(a.critFights == 0 ? null : a.bestCombo, a.combos)));
  }

  private void trends(Content c, Aggregate a) {
    c.heading("Trends", "per recording, oldest to newest");
    String[] labels = fightLabels(a);
    // Shorter than the analysis tabs' charts, so the recent recordings start above the fold.
    c.pair(
        c.compact ? 64 : 80,
        150,
        new Chart(
            List.of(new Series("Accuracy", null, a.trend(TrendMetric.ACCURACY), Theme.SERIES_1, Mark.LINE)),
            0, 100, "%", "", labels, grid(), points(), "No attempts recorded"),
        new Chart(
            List.of(new Series("Average reach", null, a.trend(TrendMetric.REACH), Theme.SERIES_3, Mark.LINE)),
            0, Double.NaN, "m", "", labels, grid(), points(), "No eligible hits"));
  }

  private void recent(Content c) {
    var fights = HistoryQuery.apply(PhenomenaClient.history, HistoryQuery.OutcomeFilter.ALL, HistoryQuery.Sort.NEWEST);
    var shown = fights.subList(0, Math.min(RECENT, fights.size()));
    c.heading("Recent recordings", "newest first");
    c.widget(
        new FightList(
            shown,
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
