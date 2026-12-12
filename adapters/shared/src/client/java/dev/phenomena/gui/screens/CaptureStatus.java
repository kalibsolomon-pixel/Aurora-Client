package dev.phenomena.gui.screens;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.CrashQuarantine;
import com.aurora.client.health.FeatureHealth;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.combat.tracking.ClientCapture;
import dev.phenomena.combat.tracking.CombatEngine;
import dev.phenomena.gui.theme.Theme;
import java.util.function.IntSupplier;

/** One status for the Overview card, dashboard footer and narration. Sampled on the client tick. */
final class CaptureStatus {
  enum Action {
    ENABLE("Turn on"), RETRY("Turn back on"), WAIT("Start recording"),
    START("Start recording"), END("End recording");

    final String label;
    Action(String label) { this.label = label; }
  }

  record View(IntSupplier dot, String title, String detail, String footer, Action action, boolean enabled) {}

  private View view;
  private CombatEngine.State state;
  private boolean tracking, saving;
  private long seconds, hits;
  private int exchanges;

  View view() { return view; }

  void refresh() {
    var config = PhenomenaClient.config;
    var recording = PhenomenaClient.recording;
    var engine = PhenomenaClient.engine;
    Action action = CrashQuarantine.isQuarantined("pulsar") ? Action.RETRY
        : !AuroraConfig.get().pulsarEnabled ? Action.ENABLE
        : recording.manual() ? Action.END
        : PhenomenaClient.liveWorld() ? Action.START : Action.WAIT;
    boolean manual = action == Action.END;
    long elapsed = manual ? recording.duration(ClientCapture.now()) / 1_000_000_000L : 0;
    long count = manual ? recording.manualHits() : engine.engaged() ? engine.stats().hits : 0;
    int total = recording.manualExchanges();
    if (view != null && view.action() == action && state == engine.state()
        && tracking == config.tracking && saving == config.recording
        && seconds == elapsed && hits == count && exchanges == total) return;
    state = engine.state();
    tracking = config.tracking;
    saving = config.recording;
    seconds = elapsed;
    hits = count;
    exchanges = total;
    view = describe(action);
  }

  private View describe(Action action) {
    if (action == Action.RETRY)
      return new View(Theme::WARN, "Turned off after a crash",
          "Pulsar stopped to keep the game running. Past recordings stay viewable.",
          "Capture stopped after a crash. Check Overview.", action, true);
    if (action == Action.ENABLE) {
      String note = FeatureHealth.noteFor("pulsar");
      return new View(Theme::DIM, "Pulsar is off",
          note == null ? "Turn it on to capture fights. Past recordings stay viewable." : note,
          note == null ? "Capture off. Turn Pulsar on in Overview to record." : note, action, note == null);
    }
    if (action == Action.WAIT)
      return new View(Theme::MUTED, "Waiting for a world",
          "Join a world to record. You can review saved fights here.",
          "Join a world to capture fights", action, false);
    if (action == Action.END) {
      String time = seconds / 60 + (seconds % 60 < 10 ? ":0" : ":") + seconds % 60;
      String totals = AnalysisSupport.hits(hits) + " · " + exchanges
          + (exchanges == 1 ? " exchange" : " exchanges");
      String title = "Recording · " + time;
      return new View(Theme::accent, title, "Manual session · " + totals, title + " · " + totals, action, true);
    }
    if (!tracking)
      return new View(Theme::MUTED, "Automatic capture off",
          "Start a manual session or turn on Automatic capture in Settings.",
          "Manual recording only", action, true);
    String summary = switch (state) {
      case ENGAGED -> "In a fight";
      case ENDING -> "Fight ending";
      default -> "Ready";
    };
    String detail = switch (state) {
      case ENGAGED, ENDING -> AnalysisSupport.hits(hits) + " · ";
      default -> "";
    };
    return new View(saving ? Theme::OK : Theme::WARN, summary,
        detail + (saving ? "Wins and losses save automatically." : "Automatic fights stay in this session only."),
        summary + " · " + detail + (saving ? "Auto-save on" : "Auto-save off"), action, true);
  }
}
