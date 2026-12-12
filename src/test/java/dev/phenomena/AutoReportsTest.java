package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.combat.fights.*;
import dev.phenomena.platform.SafePaths;
import dev.phenomena.recording.storage.*;
import dev.phenomena.sharing.ReportExporter;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class AutoReportsTest {
  @TempDir Path data;

  @Test
  void finalizationAutomaticallyWritesWithoutGuiAndReusesId() throws Exception {
    var messages = new ArrayList<String>();
    try (var store = new FightStore(data.resolve("fights"), messages::add)) {
      var auto = new AutoReports(store, data, messages::add);
      var f = Fixtures.sample();
      auto.finalized(f, ReportExporter.Options.DEFAULT);
      assertTrue(store.await(10000));
      assertTrue(
          store
              .recordingFile(f.id())
              .getParent()
              .getFileName()
              .toString()
              .startsWith("Fight vs Husk "));
      var shared = SafePaths.exportFolder(data, f, true);
      assertFalse(shared.getFileName().toString().contains("Husk"));
      assertEquals(f.id(), FightStore.decode(Files.readString(shared.resolve("report.json"))).id());
      assertFalse(Files.readString(shared.resolve("index.html")).contains("Husk"));
      assertTrue(auto.availability(f.id()).startsWith("Report ready"));
      assertEquals("Report ready", auto.availability(f.id(), true));
      assertEquals(auto.availability(f.id()), auto.availability(f.id(), false));
      assertEquals(1, store.readAll().size());
    }
  }

  @Test
  void repeatedFinalizeAndStartupDoNotDuplicateOrRewriteCompletedExport() throws Exception {
    var calls = new AtomicInteger();
    try (var store = new FightStore(data.resolve("fights"), s -> {})) {
      var auto =
          new AutoReports(
              store,
              data,
              s -> {},
              (p, f, o) -> {
                calls.incrementAndGet();
                ReportExporter.export(p, f, o);
              });
      var f = Fixtures.sample();
      auto.finalized(f, ReportExporter.Options.DEFAULT);
      assertTrue(store.await(10000));
      auto.finalized(f, ReportExporter.Options.DEFAULT);
      assertTrue(store.await(10000));
      auto.recover(store.readAll(), ReportExporter.Options.DEFAULT);
      assertEquals(1, calls.get());
      try (var dirs = Files.list(data.resolve("exports"))) {
        assertEquals(1, dirs.count());
      }
    }
  }

  @Test
  void transientFailureRetriesAndRepairsSamePartialFolder() throws Exception {
    var calls = new AtomicInteger();
    try (var store = new FightStore(data.resolve("fights"), s -> {})) {
      var auto =
          new AutoReports(
              store,
              data,
              s -> {},
              (p, f, o) -> {
                ReportExporter.export(p, f, o);
                if (calls.incrementAndGet() < 3) {
                  Files.writeString(p.resolve("index.html"), "partial");
                  throw new IOException("Injected disk failure");
                }
              });
      var f = Fixtures.sample();
      auto.finalized(f, ReportExporter.Options.DEFAULT);
      assertTrue(store.await(10000));
      assertEquals(3, calls.get());
      assertTrue(
          Files.readString(SafePaths.exportFolder(data, f, true).resolve("index.html"))
              .contains("Aurora Pulsar Fight Report"));
      try (var dirs = Files.list(data.resolve("exports"))) {
        assertEquals(1, dirs.count());
      }
    }
  }

  @Test
  void startupYieldsBetweenReportsAndSkipsDeletedRecordings() throws Exception {
    var actions = new ArrayList<String>();
    var messages = new ArrayList<String>();
    var first = Fixtures.sample();
    var deleted = Fixtures.sample();
    var last = Fixtures.sample();
    var done = new java.util.concurrent.CountDownLatch(1);
    try (var store = new FightStore(data.resolve("fights"), messages::add)) {
      var records = List.of(first, deleted, last);
      for (var fight : records) store.persistFinalized(fight);
      var auto = new AutoReports(store, data, messages::add, (folder, full, settings) -> {
        actions.add(full.id());
        ReportExporter.export(folder, full, settings);
        if (full.id().equals(last.id())) done.countDown();
      });
      assertTrue(store.submit(() -> {
        auto.recoverInBackground(records, ReportExporter.Options.DEFAULT);
        store.submit(() -> {
          try {
            auto.deleteRecording(deleted.id());
            actions.add("deleted");
          } catch (IOException ex) {
            messages.add(ex.getMessage());
          }
        });
      }));
      assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS));
      assertTrue(store.await(10000));
      assertEquals(List.of(first.id(), "deleted", last.id()), actions);
      assertTrue(messages.isEmpty(), messages.toString());
      assertFalse(Files.exists(store.recordingFile(deleted.id())));
    }
  }

  @Test
  void correctedManualExportSurvivesRecoveryAndRepairsWithoutChangingTheRecording() throws Exception {
    var calls = new AtomicInteger();
    var options = ReportExporter.Options.DEFAULT;
    var fight = Fixtures.sample();
    var correction = fight.outcome() == FightRecord.Outcome.WIN ? FightRecord.Outcome.LOSS : FightRecord.Outcome.WIN;
    var snapshot = Map.of(fight.id(), correction);
    try (var store = new FightStore(data.resolve("fights"), ignored -> {})) {
      var auto = new AutoReports(store, data, ignored -> {}, (folder, full, settings) -> {
        calls.incrementAndGet();
        ReportExporter.export(folder, full, settings);
      });
      var file = store.persistFinalized(fight);
      var original = Files.readAllBytes(file);
      auto.recover(store.readAll(), options);
      assertEquals(1, calls.get());
      auto.corrections(snapshot);
      var html = auto.report(fight.id(), fight.corrected(correction), options);
      var json = html.resolveSibling("report.json");
      assertEquals(correction, FightStore.decode(Files.readString(json)).outcome());
      assertEquals(2, calls.get());
      auto.recover(store.readAll(), options);
      auto.report(fight.id(), null, options);
      assertEquals(2, calls.get(), "browser view and startup both reuse the verified corrected report");
      Files.writeString(html, "interrupted");
      auto.recover(store.readAll(), options);
      assertEquals(3, calls.get());
      assertEquals(correction, FightStore.decode(Files.readString(json)).outcome());
      auto.corrections(Map.of());
      auto.recover(store.readAll(), options);
      assertEquals(fight.outcome(), FightStore.decode(Files.readString(json)).outcome());
      assertArrayEquals(original, Files.readAllBytes(file));
    }
  }

  @Test
  void permanentFailurePreservesRecordingAndRecoversOnRestart() throws Exception {
    var errors = new ArrayList<String>();
    var f = Fixtures.sample();
    try (var store = new FightStore(data.resolve("fights"), errors::add)) {
      var broken =
          new AutoReports(
              store,
              data,
              errors::add,
              (p, x, o) -> {
                throw new IOException("Injected unavailable disk");
              });
      broken.finalized(f, ReportExporter.Options.DEFAULT);
      assertTrue(store.await(10000));
      assertEquals(f.id(), store.readOne(f.id()).id());
      assertFalse(errors.isEmpty());
      new AutoReports(store, data, errors::add)
          .recover(store.readAll(), ReportExporter.Options.DEFAULT);
      assertTrue(Files.isRegularFile(SafePaths.exportFolder(data, f, true).resolve("index.html")));
    }
  }

  @Test
  void queuedReportRetryCannotRecreateADeletedRecording() throws Exception {
    var fight = Fixtures.sample();
    var attempts = new AtomicInteger();
    try (var store = new FightStore(data.resolve("fights"), ignored -> {})) {
      var reports = new AutoReports(store, data, ignored -> {}, (folder, record, options) -> {
        attempts.incrementAndGet();
        throw new IOException("Simulated report failure");
      });
      reports.finalized(fight, ReportExporter.Options.DEFAULT);
      assertTrue(store.await(10000));
      assertEquals(3, attempts.get());
      var release = new java.util.concurrent.CountDownLatch(1);
      assertTrue(store.submit(() -> {
        try {
          release.await(5, java.util.concurrent.TimeUnit.SECONDS);
          reports.deleteRecording(fight.id());
        } catch (Exception failure) {
          throw new IllegalStateException(failure);
        }
      }));
      reports.pump();
      release.countDown();
      assertTrue(store.await(10000));
      reports.pump();
      assertTrue(store.await(10000));
      assertEquals(3, attempts.get());
      assertTrue(store.readAll().isEmpty());
      assertFalse(reports.availability(fight.id()).startsWith("Report pending"));
    }
  }

  @Test
  void unsafeCheckpointLeavesTheRecordingAvailable() throws Exception {
    var fight = Fixtures.sample();
    try (var store = new FightStore(data.resolve("fights"), ignored -> {})) {
      var reports = new AutoReports(store, data, ignored -> {});
      store.persistFinalized(fight);
      var obstacle = Files.createDirectories(data.resolve("pending-sessions/" + fight.id() + ".json"));
      assertThrows(IOException.class, () -> reports.deleteRecording(fight.id()));
      assertThrows(IOException.class, () -> reports.deleteRecording("../unrelated"));
      assertEquals(fight.id(), store.readOne(fight.id()).id());
      assertTrue(Files.isDirectory(obstacle));
    }
  }

  @Test
  void missingHtmlAndCorruptedReceiptRecoverWithoutDeletingRecording() throws Exception {
    var f = Fixtures.sample();
    try (var store = new FightStore(data.resolve("fights"), s -> {})) {
      var auto = new AutoReports(store, data, s -> {});
      auto.finalized(f, ReportExporter.Options.DEFAULT);
      assertTrue(store.await(10000));
      var folder = SafePaths.exportFolder(data, f, true);
      Files.delete(folder.resolve("index.html"));
      Files.writeString(data.resolve("report-state").resolve(f.id() + ".json"), "{");
      auto.recover(store.readAll(), ReportExporter.Options.DEFAULT);
      assertTrue(Files.isRegularFile(folder.resolve("index.html")));
      assertEquals(f.id(), store.readOne(f.id()).id());
    }
  }

  @Test
  void historicalRootRecordLoadsAlongsideNewFoldersWithoutMigration() throws Exception {
    var old = Fixtures.sample();
    var newer =
        new Fixtures("PlayerB").hit(0, Fixtures.attack(1, 3, .5, .5, false, false, true)).finish(1);
    try (var store = new FightStore(data.resolve("fights"), s -> {})) {
      store.save(old, 100, 10_000_000);
      assertTrue(store.await(10000));
      Path original = store.recordingFile(old.id());
      String content = Files.readString(original);
      store.persistFinalized(newer);
      assertEquals(2, store.readAll().size());
      assertEquals(content, Files.readString(original));
      assertEquals(newer.id(), store.readOne(newer.id()).id());
    }
  }

  @Test
  void completedButTruncatedHtmlIsRepairedUsingReceiptDigest() throws Exception {
    var f = Fixtures.sample();
    try (var store = new FightStore(data.resolve("fights"), s -> {})) {
      var auto = new AutoReports(store, data, s -> {});
      auto.finalized(f, ReportExporter.Options.DEFAULT);
      assertTrue(store.await(10000));
      var file = SafePaths.exportFolder(data, f, true).resolve("index.html");
      Files.writeString(file, "truncated");
      auto.recover(store.readAll(), ReportExporter.Options.DEFAULT);
      assertTrue(Files.readString(file).contains("Aurora Pulsar Fight Report"));
    }
  }

  @Test
  void fullWorkerQueueRetainsFightUntilRetry() throws Exception {
    var release = new java.util.concurrent.CountDownLatch(1);
    try (var store = new FightStore(data.resolve("fights"), s -> {})) {
      store.submit(
          () -> {
            try {
              release.await();
            } catch (InterruptedException ex) {
              Thread.currentThread().interrupt();
            }
          });
      for (int i = 0; i < 128; i++) store.submit(() -> {});
      var auto = new AutoReports(store, data, s -> {});
      var f = Fixtures.sample();
      auto.finalized(f, ReportExporter.Options.DEFAULT);
      release.countDown();
      // Drain already queued work before explicitly pumping the retained retry snapshot. While the
      // queue is still full, await's barrier is rejected and returns at once, so wait on a deadline
      // rather than a fixed number of yields (which could finish before the worker drained anything).
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
      while (!store.await(100)) {
        assertTrue(System.nanoTime() < deadline, "storage queue never drained");
        Thread.sleep(5);
      }
      auto.pump();
      assertTrue(store.await(10000));
      assertEquals(f.id(), store.readOne(f.id()).id());
    } finally {
      release.countDown();
    }
  }

  @Test
  void allAnnouncementNamesAndServerAreRedactedInSharedReport() throws Exception {
    var f = Fixtures.sample();
    var evidence =
        new MatchEvidence(
            "private.example",
            "PlayerA",
            "round",
            dev.phenomena.combat.events.Confidence.CONFIRMED,
            List.of(
                new MatchEvidence.Entry(
                    1,
                    "RESULT",
                    "rule",
                    "SYSTEM",
                    "PlayerA defeated PlayerB, spectator PlayerC",
                    true)));
    var named =
        new FightRecord(
            2,
            f.id(),
            f.startEpochMillis(),
            f.endEpochMillis(),
            f.durationNanos(),
            f.opponent(),
            f.outcome(),
            "PlayerA vs PlayerB",
            f.statistics(),
            f.events(),
            f.policy(),
            f.evaluations(),
            "PlayerB",
            evidence);
    ReportExporter.export(data, named, true);
    String html = Files.readString(data.resolve("index.html"));
    for (String identity :
        List.of("PlayerA", "PlayerB", "PlayerC", "private.example", f.opponent()))
      assertFalse(html.contains(identity), identity);
  }
}
