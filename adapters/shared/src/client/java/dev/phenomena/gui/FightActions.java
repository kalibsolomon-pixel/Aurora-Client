package dev.phenomena.gui;

import dev.phenomena.PhenomenaClient;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.platform.SafePaths;
import dev.phenomena.platform.SystemOpener;
import dev.phenomena.recording.storage.Corrections;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;

/**
 * User-initiated file actions. All filesystem work runs on the storage worker; process launches run
 * on their own daemon thread; results come back as notices. Paths are built only from the game
 * directory and validated fight UUIDs.
 */
public final class FightActions {
  private FightActions() {}

  public enum Action { REPORT, EXPORT, DELETE }
  // Client thread only. Keep a deleted recording unavailable until its removal reaches History.
  private static final java.util.Map<String, Action> active = new java.util.HashMap<>();

  public static Action active(String id) { return active.get(id); }

  public static void openFolder(SafePaths.Managed which) {
    Path data = PhenomenaClient.dataDir;
    submit(
        () -> {
          Path dir = SafePaths.managed(data, which);
          SystemOpener.open(
              dir,
              true,
              error ->
                  Notices.post(
                      error == null ? "Opened " + display(dir) : error,
                      error == null ? Notices.Level.OK : Notices.Level.ERROR));
        },
        "Could not open folder");
  }

  /** Writes (or refreshes) the fight's report in exports/<id>/ and opens it in the browser. */
  public static void viewInBrowser(FightRecord fight) {
    report(fight, true, Action.REPORT);
  }

  public static void export(FightRecord fight) {
    report(fight, PhenomenaClient.config.openAfterExport, Action.EXPORT);
  }

  private static void report(FightRecord fight, boolean open, Action action) {
    if (fight == null || active(fight.id()) != null || DataCache.summary(fight.id()) == null) return;
    var options = PhenomenaClient.reportOptions();
    FightRecord inMemory = DataCache.full(fight.id());
    Notices.post(action == Action.EXPORT ? "Exporting report…" : "Opening report in browser…", Notices.Level.INFO);
    submit(fight.id(), action,
        () -> {
          Path file = PhenomenaClient.autoReports.report(fight.id(), inMemory, options);
          if (!open) {
            Notices.post("Exported to " + display(file), Notices.Level.OK, "Report saved in Exports");
            return;
          }
          SystemOpener.open(
              file,
              false,
              error ->
                  Notices.post(
                      error == null ? "Opened " + display(file) : error,
                      error == null ? Notices.Level.OK : Notices.Level.ERROR,
                      error == null ? "Opened report" : "Could not open report"));
        },
        "Report failed");
  }

  /**
   * Sets a recording's result by hand, or restores the result Pulsar established when {@code
   * outcome} is null. The recording file is unchanged; the correction is saved beside it.
   */
  public static void correct(String id, FightRecord.Outcome outcome) {
    if (id == null || PhenomenaClient.dataDir == null || active(id) == Action.DELETE || DataCache.summary(id) == null) return;
    var previous = PhenomenaClient.corrections.get(id);
    if (previous == outcome) return;
    var snapshot = PhenomenaClient.corrections.set(id, outcome);
    if (snapshot.get(id) != outcome) {
      Notices.post("Result limit reached. Restore another recording's result first.", Notices.Level.ERROR);
      return;
    }
    if (!saveCorrections(PhenomenaClient.correctionsFile(), snapshot)) {
      PhenomenaClient.corrections.set(id, previous);
      return;
    }
    PhenomenaClient.history.replaceAll(f -> f.id().equals(id) ? f.corrected(outcome) : f);
    DataCache.corrected(id, outcome);
    PhenomenaClient.historyChanged();
  }

  private static boolean saveCorrections(Path file, java.util.Map<String, FightRecord.Outcome> snapshot) {
    return submit(null, null, () -> {
      PhenomenaClient.autoReports.corrections(snapshot);
      Corrections.write(file, snapshot);
    }, "Result not saved");
  }

  /** Deletes only the managed recording; exports are independent copies. */
  public static void delete(String id, Runnable after) {
    if (DataCache.summary(id) == null) return;
    submit(id, Action.DELETE,
        () -> {
          PhenomenaClient.autoReports.deleteRecording(id);
          Minecraft.getInstance().execute(() -> {
            PhenomenaClient.history.removeIf(f -> f.id().equals(id));
            if (PhenomenaClient.corrections.get(id) != null) {
              var snapshot = PhenomenaClient.corrections.set(id, null);
              Path file = PhenomenaClient.correctionsFile();
              saveCorrections(file, snapshot);
            }
            PhenomenaClient.historyChanged();
            DataCache.forget(id);
            Notices.post("Recording deleted", Notices.Level.OK);
            after.run();
          });
        },
        "Recording could not be deleted");
  }

  private interface IoTask {
    void run() throws IOException;
  }

  private static void submit(IoTask task, String failure) {
    submit(null, null, task, failure);
  }

  private static boolean submit(String id, Action action, IoTask task, String failure) {
    if (PhenomenaClient.store == null || id != null && active.putIfAbsent(id, action) != null) return false;
    boolean queued =
        PhenomenaClient.store.submit(
            () -> {
              try {
                task.run();
              } catch (IOException | RuntimeException ex) {
                Notices.post(failure + ": " + ex.getMessage(), Notices.Level.ERROR, failure);
              } finally {
                if (id != null) Minecraft.getInstance().execute(() -> active.remove(id, action));
              }
            });
    if (!queued) {
      if (id != null) active.remove(id);
      Notices.post(failure + ": storage busy", Notices.Level.ERROR);
    }
    return queued;
  }

  /** Game-directory-relative text for notices, avoiding absolute user paths on screen. */
  static String display(Path p) {
    try {
      Path game = PhenomenaClient.dataDir.toAbsolutePath().getParent();
      return game.relativize(p.toAbsolutePath()).toString().replace('\\', '/');
    } catch (RuntimeException ex) {
      return p.getFileName().toString();
    }
  }
}
