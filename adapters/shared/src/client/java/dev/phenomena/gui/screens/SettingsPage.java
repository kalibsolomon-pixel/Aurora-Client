package dev.phenomena.gui.screens;

import com.aurora.client.util.StreamerMode;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.analytics.Format;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.tracking.ClientCapture;
import dev.phenomena.config.Config;
import dev.phenomena.gui.Notices;
import dev.phenomena.gui.components.*;
import dev.phenomena.gui.ui.UiState.SettingsSection;
import java.util.*;
import java.util.function.*;

/** Configuration grouped into sections. Changes apply immediately and save on close. */
final class SettingsPage implements PhenomenaScreen.Page {
  private final PhenomenaScreen s;
  private Boolean focusTargets;
  private List<String> steps = List.of(), intervals = List.of();
  private long stepsAt;
  private double target, tolerance;
  private int ticks;

  void focusCombat(boolean targets) { focusTargets = targets; }

  private void anchor(Content c, boolean targets) {
    if (focusTargets != null && focusTargets == targets) {
      c.finishSections();
      s.state.setScroll(c.y());
      focusTargets = null;
    }
  }

  private List<String> captureSteps() {
    long now = System.nanoTime();
    if (!steps.isEmpty() && now - stepsAt < 250_000_000L) return steps;
    stepsAt = now;
    var cfg = c();
    String tracking = !com.aurora.client.config.AuroraConfig.get().pulsarEnabled ? "Turn on Pulsar in Overview"
        : !cfg.tracking ? "Off · Manual only" : s.capture.view().title();
    steps = List.of("1 · Track fights: " + tracking,
        "2 · Keep results: " + (cfg.recording ? "Automatic wins and losses" : "Manual saves only"),
        "3 · Memory offer: " + (!cfg.memoryPrompt ? "Offers off"
            : !com.aurora.client.config.AuroraConfig.get().memoryEnabled ? "Memory is off"
            : com.aurora.client.memory.MemoryStatus.recent()));
    return steps;
  }

  private List<String> intervals() {
    var cfg = c();
    if (intervals.isEmpty() || cfg.perfectReachTarget != target || cfg.perfectReachTolerance != tolerance
        || cfg.jumpWindowTicks != ticks) {
      target = cfg.perfectReachTarget;
      tolerance = cfg.perfectReachTolerance;
      ticks = cfg.jumpWindowTicks;
      intervals = List.of("Reach interval: " + Format.number(Math.max(0, target - tolerance), 2)
              + "–" + Format.number(target + tolerance, 2) + " blocks",
          "Jump window: " + (ticks == 0 ? "Same tick only" : "−" + ticks + " to +" + ticks + " client ticks"));
    }
    return intervals;
  }

  SettingsPage(PhenomenaScreen s) {
    this.s = s;
  }

  private Config c() {
    return PhenomenaClient.config;
  }

  @Override
  public String title() {
    return "Settings";
  }

  @Override
  public List<String> sections() {
    return List.of("Capture", "Combat", "Appearance", "Data", "Controls");
  }

  @Override
  public int section() {
    return s.state.settings.ordinal();
  }

  @Override
  public void section(int index) {
    s.state.settings = SettingsSection.values()[index];
  }

  @Override
  public void build(Content c) {
    switch (s.state.settings) {
      case CAPTURE -> {
        recording(c);
        serverCapture(c);
      }
      case COMBAT -> {
        timeouts(c);
        thresholds(c);
      }
      case APPEARANCE -> ui(c);
      case DATA -> data(c);
      case CONTROLS -> {
        controls(c);
        reset(c);
      }
    }
  }

  /** Boolean settings use the real switch control; narration reads the label. */
  static KToggle toggle(String id, BooleanSupplier get, Consumer<Boolean> set) {
    return new KToggle(id, get, () -> set.accept(!get.getAsBoolean())).content();
  }

  private static KSlider slider(
      String id,
      double v,
      double min,
      double max,
      double step,
      DoubleFunction<String> fmt,
      DoubleConsumer set) {
    return new KSlider(id, v, min, max, step, fmt, set);
  }

  private static String secs(double v) {
    return Format.number(v, 1) + " s";
  }

  private void recording(Content c) {
    var cfg = c();
    c.heading("From a fight to a clip");
    stepsAt = 0;
    c.lines(3, new Blocks.Lines(this::captureSteps));
    c.setting(
        "Automatic capture",
        "Uses configured server announcements or generic combat on other servers. Manual recording"
            + " remains available.",
        toggle(
            "Combat tracking",
            () -> cfg.tracking,
            v -> {
              if (!v && !PhenomenaClient.recording.manual())
                PhenomenaClient.engine.finish(
                    ClientCapture.now(), FightRecord.Outcome.INTERRUPTED, "Tracking paused");
              cfg.tracking = v;
            }));
    c.setting(
        "Record finished fights",
        "Save automatic wins and losses to disk. Manual recordings always save with an HTML report.",
        toggle("Record finished fights", () -> cfg.recording, v -> cfg.recording = v));
    c.setting(
        "Offer to save fights in Memory",
        "When a fight against a player or a manual session ends, a chat message offers to save it"
            + " as a Memory clip from just before it began. Needs Memory to be on.",
        toggle(
            "Offer to save fights in Memory", () -> cfg.memoryPrompt, v -> cfg.memoryPrompt = v));
    c.text("After a player fight or manual session with a hit, use Save in chat or Save clip in History. "
        + "Both use the same offer for up to five minutes. Only the two newest offers stay available.");
    c.actions(new KButton("Memory settings", () -> com.aurora.client.memory.MemoryStatus.setup(s)).content(),
        new KButton("Capture overview", () -> s.selectTab(dev.phenomena.gui.ui.UiState.Tab.OVERVIEW)).content());
    c.heading("History and retention");
    c.setting(
        "Recordings kept",
        "Maximum recordings in session history; existing files are preserved.",
        slider(
            "Recordings kept",
            cfg.retention,
            10,
            1000,
            25,
            v -> Integer.toString((int) Math.round(v)),
            v -> cfg.retention = (int) Math.round(v)));
    c.note(
        "Configured matches and manual recordings never end because of inactivity. Manual recording"
            + " is always available in History and with /pulsar start and /pulsar end.");
  }

  private void serverCapture(Content c) {
    var cfg = c();
    c.heading("Live capture status");
    c.lines(9, new Blocks.Lines(SettingsPage::liveStatus));
    c.heading("Capture environments", "how capture starts and ends");
    c.text(
        "Six configured servers are recognized from their announcements and measured with"
            + " server-specific adapters. Every other server uses generic combat capture: two"
            + " players, nearby melee, and a clean inactivity timeout.");
    c.setting(
        "Diagnostic capture",
        "Opt-in local evidence of server announcements; private chat is excluded by default. Export"
            + " with /pulsar diagnostics export.",
        toggle(
            "Diagnostic capture",
            () -> cfg.diagnosticCapture,
            dev.phenomena.recording.RecordingCommands::diagnostics));
    c.note(
        "Compatibility inventory: phenomena/server-compatibility.json next to the game directory."
            + " Server rules themselves are not configurable; they are part of the measurement.");
  }

  private void timeouts(Content c) {
    var cfg = c();
    c.heading("Fight boundaries", "when a recording ends and its result settles");
    c.setting(
        "Inactivity outside configured servers",
        "Ends the recording when no combat is observed. Applies only to generic capture on"
            + " unconfigured servers; configured matches are never cut by inactivity.",
        slider(
            "Inactivity timeout",
            cfg.inactivitySeconds,
            2,
            30,
            1,
            v -> (int) Math.round(v) + " s",
            v -> cfg.inactivitySeconds = v));
    c.setting(
        "Server round inactivity",
        "On a configured server, how long after the last combat a round's result announcement"
            + " still applies to it.",
        slider(
            "Server round inactivity",
            cfg.serverInactivitySeconds,
            15,
            300,
            15,
            v -> (int) Math.round(v) + " s",
            v -> cfg.serverInactivitySeconds = v));
    c.setting(
        "Result grace",
        "Seconds to accept a late result after the fight ends. This never extends hit confirmation.",
        slider(
            "Result grace",
            cfg.resultGraceSeconds,
            .5,
            5,
            .5,
            SettingsPage::secs,
            v -> cfg.resultGraceSeconds = v));
    anchor(c, false);
    c.heading("Hit confirmation", "milliseconds after an attack");
    c.setting(
        "Damage confirmation window",
        "How long after an attack a server damage report may confirm it.",
        slider(
            "Damage confirmation window",
            cfg.correlationMillis,
            50,
            500,
            25,
            v -> (int) Math.round(v) + " ms",
            v -> cfg.correlationMillis = v));
  }

  private void thresholds(Content c) {
    var cfg = c();
    anchor(c, true);
    c.heading("Measurement targets", "new recordings only");
    c.lines(2, new Blocks.Lines(this::intervals));
    c.setting(
        "Target reach",
        "Eye to the attack pick's hitbox contact, in blocks.",
        slider(
            "Target reach",
            cfg.perfectReachTarget,
            .1,
            6,
            .1,
            v -> Format.number(v, 1) + " blocks",
            v -> cfg.perfectReachTarget = v));
    c.setting(
        "Reach tolerance",
        "Inclusive window around target reach.",
        slider(
            "Reach tolerance",
            cfg.perfectReachTolerance,
            0,
            .5,
            .02,
            v -> "±" + Format.number(v, 2) + " blocks",
            v -> cfg.perfectReachTolerance = v));
    c.setting(
        "Jump candidate window",
        "Signed client ticks around incoming damage. Candidates do not prove cancellation.",
        slider(
            "Jump window",
            cfg.jumpWindowTicks,
            0,
            10,
            1,
            v -> "±" + (int) v + " ticks",
            v -> cfg.jumpWindowTicks = (int) v));
    c.note(
        "Thresholds are saved with every recording, so changing them later never reinterprets an"
            + " earlier one. Reach is client geometry; a hit beyond the target is not evidence of a"
            + " rule violation.");
  }

  private void controls(Content c) {
    c.heading("Dashboard key");
    c.text("The dashboard uses Aurora's key binding system, including Ctrl, Shift and Alt combinations.");
    c.row(new KButton("change-key", KButton.Style.NORMAL,
        () -> "Change key (now " + PhenomenaScreen.keyName() + ")", () -> {
      var meta = com.aurora.client.screen.FeatureRegistry.modules().stream().filter(m -> m.id.equals("pulsar")).findFirst().orElseThrow();
      com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), new com.aurora.client.screen.FeatureDetailScreen(s, meta));
    }).content());
    c.setting("Reset dashboard view", "Clear filters, comparison, selection and scroll positions. Keep measurements and recordings.",
        new KButton("Reset view", s::resetWindow).content());
    c.heading("In this window");
    c.text("1–6 switch tabs. Tab and Shift+Tab move focus; Enter or Space activates. Arrow keys read measurements, adjust sliders and change list selection. Page Up/Down and Home/End scroll. Escape dismisses the current dialog, then returns to the previous screen.");
  }

  private void reset(Content c) {
    c.heading("Reset");
    c.setting(
        "Reset all settings",
        "Restores defaults. Recordings are not affected.",
        new KButton(
                "Reset...",
                KButton.Style.DANGER,
                () ->
                    s.confirm(
                        "Reset settings?",
                        "Restore every Pulsar setting to its default? Recordings and exports are"
                            + " kept.",
                        "Reset",
                        () -> {
                          PhenomenaClient.resetConfig();
                          Notices.post("Settings reset to defaults", Notices.Level.OK);
                          s.rebuild();
                        }))
            .content());
    c.text("Nothing is uploaded; every report path in this dashboard is local.");
  }

  private void data(Content c) {
    var cfg = c();
    c.heading("Export and browser reports");
    c.setting(
        "Anonymize reports",
        "Replaces the opponent's ID and name with \"Opponent\" in exports and browser views.",
        toggle("Anonymize reports", () -> cfg.anonymizeExports, v -> cfg.anonymizeExports = v));
    c.setting(
        "Include motion traces",
        "10 Hz velocity samples. Off makes reports smaller.",
        toggle("Include motion traces", () -> cfg.exportMotion, v -> cfg.exportMotion = v));
    c.setting(
        "Open after export",
        "Export also opens the report in your browser.",
        toggle("Open after export", () -> cfg.openAfterExport, v -> cfg.openAfterExport = v));
    c.text(
        "Recordings: phenomena/fights. Reports: phenomena/exports/Fight vs <opponent> <date"
            + " time>/index.html (shared name omitted while anonymizing). Both folders open from"
            + " History. Reports work offline, make no network requests, and are never uploaded.");
    c.heading("Standalone settings");
    c.setting("Import Phenomena settings", "Reads config/phenomena.json or config/kwamster.json. Aurora keeps its theme, key and feature state. The original file is preserved.",
        new KButton("Import...", () -> s.confirm("Import settings?",
            "Replace Pulsar measurement and recording settings with your standalone settings? Your source file and recordings are kept.",
            "Import", PhenomenaClient::importStandaloneSettings)).content());
  }

  private void ui(Content c) {
    var cfg = c();
    c.heading("Appearance");
    c.setting("Aurora theme and fonts", "Change colors, text and menu size across Aurora.",
        new KButton("Open", () -> com.aurora.client.adapter.NativeUi.setScreen(
            net.minecraft.client.Minecraft.getInstance(), com.aurora.client.screen.AuroraScreen.appearance(s))).content());
    c.setting(
        "Reduced motion",
        "Reduces motion in offline reports.",
        toggle("Reduced motion", () -> cfg.reducedMotion, v -> cfg.reducedMotion = v));
    c.heading("Charts");
    c.setting(
        "Point markers",
        "Markers on line charts with up to 120 points.",
        toggle(
            "Point markers",
            () -> cfg.chartPoints,
            v -> {
              cfg.chartPoints = v;
              s.rebuild();
            }));
    c.setting(
        "Grid lines",
        null,
        toggle(
            "Grid lines",
            () -> cfg.chartGrid,
            v -> {
              cfg.chartGrid = v;
              s.rebuild();
            }));
  }

  /** An enum constant as words: GENERIC_COMBAT reads "Generic combat". */
  private static String words(Enum<?> value) {
    String s = value.name().replace('_', ' ').toLowerCase(Locale.ROOT);
    return Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }

  private static long lastStatusNanos = Long.MIN_VALUE;
  private static List<String> cachedStatus = List.of();

  /** Live capture state, one row per fact; throttled to 4 Hz so render frames do not stream history. */
  private static List<String> liveStatus() {
    long now = System.nanoTime();
    if (!cachedStatus.isEmpty() && now - lastStatusNanos < 250_000_000L) return cachedStatus;
    lastStatusNanos = now;
    var r = PhenomenaClient.recording;
    var engine = PhenomenaClient.engine;
    var policy = engine.capturePolicy();
    String server = "singleplayer".equals(r.server()) ? "Singleplayer"
        : r.server() == null ? "No world" : StreamerMode.hideServerAddress() ? "Hidden" : r.server();
    boolean masked = StreamerMode.hideOtherNames();
    String opponent = r.opponent() == null ? "Unknown"
        : masked ? StreamerMode.opponentDisplayName(null) : r.opponent();
    FightRecord lastSavedRecord = dev.phenomena.gui.DataCache.summary(r.lastSaved());
    cachedStatus = List.of(
        "Recording: " + (r.manual() ? "Manual session active" : words(r.state())) + " / "
            + Format.duration(r.duration(ClientCapture.now())),
        "Server: " + server + " / Opponent: " + opponent,
        // The Automatic capture switch above already shows on/off (DESIGN_LANGUAGE section 12.5).
        "Capture policy: " + words(policy.mode()),
        "Environment: " + (policy.environment() == null
            ? "Generic combat"
            : policy.environment().name() + " / adapter v" + policy.environment().version()),
        "Match: " + (engine.engaged() ? words(engine.state()) : "Idle")
            + " / Round: " + Objects.toString(engine.currentRound(), "Unknown")
            + " / Manual: " + (r.manual() ? "Active" : "Off"),
        "Diagnostics: " + (PhenomenaClient.diagnostics.enabled() ? "Enabled" : "Off"),
        "Capture rule: " + engine.captureLimitation(),
        "Export: " + (r.lastSaved() == null
            ? "No recording saved this run"
            : PhenomenaClient.autoReports.availability(r.lastSaved(), masked)),
        "Last saved: " + (lastSavedRecord != null
            ? dev.phenomena.platform.SafePaths.exportName(lastSavedRecord, masked)
            : "None"));
    return cachedStatus;
  }
}
