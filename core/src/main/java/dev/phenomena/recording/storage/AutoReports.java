package dev.phenomena.recording.storage;

import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.platform.SafePaths;
import dev.phenomena.recording.ExportNotifications;
import dev.phenomena.sharing.ReportExporter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * One bounded worker, at most 128 retry snapshots. Durable recording precedes HTML publication.
 * Missing/mismatched receipts recover on startup; a receipt is published only after both files
 * exist.
 */
public final class AutoReports {
  @FunctionalInterface
  public interface Exporter {
    void export(Path folder, FightRecord fight, ReportExporter.Options options) throws IOException;
  }

  private record Pending(FightRecord fight, ReportExporter.Options options, boolean announce) {}

  private record Receipt(
      String id,
      String digest,
      String folder,
      String htmlDigest,
      String jsonDigest,
      int formatVersion,
      String optionsKey,
      String correctionKey,
      long recMtime,
      long recSize,
      long htmlMtime,
      long htmlSize,
      long jsonMtime,
      long jsonSize,
      String fastStamp) {}

  private final FightStore store;
  private final Path data;
  private final Consumer<String> status;
  private final Exporter exporter;
  private final boolean defaultExporter;
  private final Consumer<ExportNotifications.Completion> completed;
  private final Map<String, Pending> pending = new ConcurrentHashMap<>();
  private final Set<String> running = ConcurrentHashMap.newKeySet();
  private final Map<String, String> available =
      Collections.synchronizedMap(
          new LinkedHashMap<>() {
            protected boolean removeEldestEntry(Map.Entry<String, String> entry) {
              return size() > 1000;
            }
          });
  private long nextRetry;
  // Owned by the ordered storage worker. A retry must use the latest saved result.
  private Map<String, FightRecord.Outcome> corrections = Map.of();
  private final LinkedHashSet<String> startupChecks = new LinkedHashSet<>();

  public void corrections(Map<String, FightRecord.Outcome> snapshot) {
    corrections = Map.copyOf(snapshot);
  }

  public AutoReports(FightStore store, Path data, Consumer<String> status) {
    this(
        store,
        data,
        status,
        (folder, fight, options) -> ReportExporter.export(folder, fight, options),
        event -> status.accept(ExportNotifications.MESSAGE),
        true);
  }

  public AutoReports(FightStore store, Path data, Consumer<String> status,
                     Consumer<ExportNotifications.Completion> completed) {
    this(store, data, status, ReportExporter::export, completed, true);
  }

  public AutoReports(FightStore store, Path data, Consumer<String> status, Exporter exporter) {
    this(store, data, status, exporter, event -> status.accept(ExportNotifications.MESSAGE), false);
  }

  public AutoReports(
      FightStore store,
      Path data,
      Consumer<String> status,
      Exporter exporter,
      Consumer<ExportNotifications.Completion> completed) {
    this(store, data, status, exporter, completed, false);
  }

  private AutoReports(
      FightStore store,
      Path data,
      Consumer<String> status,
      Exporter exporter,
      Consumer<ExportNotifications.Completion> completed,
      boolean defaultExporter) {
    this.store = store;
    this.data = data;
    this.status = status;
    this.exporter = exporter;
    this.completed = completed;
    this.defaultExporter = defaultExporter;
  }

  public String availability(String id, boolean hidePath) {
    String ready = available.get(id);
    if (ready != null) return hidePath ? "Report ready" : ready;
    return pending.containsKey(id)
        ? "Report pending / retry available"
        : "Report generated automatically for new fights";
  }

  public String availability(String id) {
    return availability(id, false);
  }

  public synchronized boolean finalized(FightRecord fight, ReportExporter.Options options) {
    if (pending.size() >= 128 && !pending.containsKey(fight.id())) {
      status.accept(
          "Recording/report queue exhausted; fight remains in session history. Retry from"
              + " History.");
      return false;
    }
    pending.put(fight.id(), new Pending(fight, options, true));
    pump();
    return true;
  }

  /**
   * Called on the same worker as checkpoints and exports. Remove recovery data first so that
   * a failed checkpoint deletion leaves the recording visible. Keep completed exports intact.
   */
  public void deleteRecording(String id) throws IOException {
    Path folder = data.resolve("pending-sessions");
    Path checkpoint = folder.resolve(SafePaths.requireUuid(id) + ".json");
    if (Files.isSymbolicLink(data) || Files.isSymbolicLink(folder))
      throw new IOException("Refusing redirected recovery folder");
    if (!Files.notExists(checkpoint, LinkOption.NOFOLLOW_LINKS)) {
      if (!Files.isRegularFile(checkpoint, LinkOption.NOFOLLOW_LINKS))
        throw new IOException("Expected a session checkpoint file");
      Files.delete(checkpoint);
    }
    store.deleteNow(id);
    startupChecks.remove(id);
    pending.remove(id);
    available.remove(id);
  }

  public void tick(long now) {
    if (now >= nextRetry) {
      nextRetry = now + 30_000_000_000L;
      pump();
    }
  }

  public void pump() {
    for (var id : List.copyOf(pending.keySet())) {
      if (!running.add(id)) continue;
      if (!store.submit(
          () -> {
            try {
              // A queued retry can sit behind a delete or a newer finalization of this ID.
              var p = pending.get(id);
              if (p == null) return;
              for (int attempt = 1; attempt <= 3; attempt++) {
                try {
                  if (p.announce) store.persistFinalized(p.fight);
                  process(p.fight, p.options, p.announce);
                  pending.remove(id, p);
                  return;
                } catch (IOException | RuntimeException ex) {
                  if (attempt == 3)
                    status.accept(
                        "Automatic report failed after 3 attempts; retry in 30s or on restart: "
                            + ex.getMessage());
                }
              }
            } finally {
              running.remove(id);
            }
          })) running.remove(id);
    }
  }

  /**
   * Called once on the storage worker after loading History. Keep only IDs and queue one check at
   * a time. A save, manual export or deletion can run between any two checks. If the worker shuts
   * down or its queue fills, the next startup will pick up the remaining receipts.
   */
  public void recoverInBackground(List<FightRecord> records, ReportExporter.Options options) {
    for (var record : records) startupChecks.add(record.id());
    scheduleNext(options);
  }

  private void scheduleNext(ReportExporter.Options options) {
    if (startupChecks.isEmpty()) return;
    if (!store.submitMaintenance(() -> {
      if (!startupChecks.isEmpty()) recoverOne(startupChecks.removeFirst(), options);
      scheduleNext(options);
    })) startupChecks.clear();
  }

  /** Synchronous recovery for callers already running a dedicated recovery pass. */
  public void recover(List<FightRecord> records, ReportExporter.Options options) {
    for (var record : records) recoverOne(record.id(), options);
  }

  private void recoverOne(String id, ReportExporter.Options options) {
    if (fastVerifyReceipt(id, options)) return;
    FightRecord original = null;
    try {
      original = store.readOne(id);
      process(original, options, false);
    } catch (IOException | RuntimeException ex) {
      status.accept("Report recovery deferred for " + id + ": " + ex.getMessage());
      if (original != null && pending.size() < 128)
        pending.putIfAbsent(id, new Pending(original, options, false));
    }
  }

  private String correctionKey(String id) {
    var c = corrections.get(id);
    return c == null ? "" : c.name();
  }

  /**
   * Startup fast path: checks the small receipt file and file stat metadata (mtime + size)
   * before reading and re-hashing full fight JSON and HTML/JSON exports. Any missing stamp,
   * size/mtime mismatch, option change, format bump, or outcome correction falls back to full
   * digest verification and repair.
   */
  private boolean fastVerifyReceipt(String id, ReportExporter.Options options) {
    try {
      Path receipt = data.resolve("report-state").resolve(SafePaths.requireUuid(id) + ".json");
      if (!Files.isRegularFile(receipt, LinkOption.NOFOLLOW_LINKS)) return false;
      Receipt r = AtomicJson.GSON.fromJson(Files.readString(receipt), Receipt.class);
      if (r == null
          || !id.equals(r.id)
          || r.digest == null
          || r.htmlDigest == null
          || r.jsonDigest == null
          || r.fastStamp == null
          || r.formatVersion != ReportExporter.FORMAT_VERSION
          || !Objects.equals(r.optionsKey, options.toString())
          || !Objects.equals(r.correctionKey, correctionKey(id))
          || r.folder == null
          || r.folder.isEmpty()
          || r.folder.indexOf('/') >= 0
          || r.folder.indexOf('\\') >= 0
          || r.recSize <= 0
          || r.htmlSize <= 0
          || r.jsonSize <= 0
          || !r.fastStamp.equals(computeFastStamp(
              r.id, r.digest, r.folder, r.htmlDigest, r.jsonDigest,
              r.formatVersion, r.optionsKey, r.correctionKey,
              r.recMtime, r.recSize, r.htmlMtime, r.htmlSize, r.jsonMtime, r.jsonSize))) {
        return false;
      }
      Path recFile = store.recordingFile(id);
      var recAttr = Files.readAttributes(recFile, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (!recAttr.isRegularFile()
          || recAttr.lastModifiedTime().toMillis() != r.recMtime
          || recAttr.size() != r.recSize) {
        return false;
      }
      Path exportsRoot = data.resolve("exports");
      Path folder = exportsRoot.resolve(r.folder);
      if (!exportsRoot.equals(folder.getParent())) return false;
      Path html = folder.resolve("index.html");
      Path json = folder.resolve("report.json");
      var htmlAttr = Files.readAttributes(html, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      var jsonAttr = Files.readAttributes(json, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (!htmlAttr.isRegularFile()
          || !jsonAttr.isRegularFile()
          || htmlAttr.lastModifiedTime().toMillis() != r.htmlMtime
          || htmlAttr.size() != r.htmlSize
          || jsonAttr.lastModifiedTime().toMillis() != r.jsonMtime
          || jsonAttr.size() != r.jsonSize) {
        return false;
      }
      available.put(id, "Report ready: " + data.relativize(html));
      return true;
    } catch (IOException | RuntimeException ex) {
      return false;
    }
  }

  /** Manual export and browser views share the same verified files and receipt as automatic reports. */
  public Path report(String id, FightRecord cached, ReportExporter.Options options) throws IOException {
    FightRecord original;
    if (cached == null || !cached.hasTimeline()) original = store.readOne(id);
    else {
      if (!id.equals(cached.id())) throw new IOException("Recording changed");
      original = cached.resolution().corrected() ? cached.corrected(null) : cached;
      store.persistFinalized(original);
    }
    Path file = process(original, options, false);
    startupChecks.remove(id);
    pending.remove(id);
    return file;
  }

  private Path process(FightRecord original, ReportExporter.Options options, boolean notify)
      throws IOException {
    var correction = corrections.get(original.id());
    FightRecord fight = correction == null ? original : original.corrected(correction);
    Path receipts = data.resolve("report-state");
    Files.createDirectories(receipts);
    Path receipt = receipts.resolve(SafePaths.requireUuid(fight.id()) + ".json");
    String digest = fightDigest(fight, options);
    Path folder = SafePaths.exportFolder(data, fight, options.anonymize());
    if (Files.isRegularFile(receipt) && !Files.isSymbolicLink(receipt)) {
      try {
        Receipt r = AtomicJson.GSON.fromJson(Files.readString(receipt), Receipt.class);
        if (r != null
            && fight.id().equals(r.id)
            && digest.equals(r.digest)
            && folder.getFileName().toString().equals(r.folder)
            && Files.isRegularFile(folder.resolve("report.json"))
            && Files.isRegularFile(folder.resolve("index.html"))
            && Objects.equals(r.htmlDigest, fileDigest(folder.resolve("index.html")))
            && Objects.equals(r.jsonDigest, fileDigest(folder.resolve("report.json")))) {
          if (r.formatVersion != ReportExporter.FORMAT_VERSION
              || r.recSize <= 0
              || r.fastStamp == null) {
            writeStampedReceipt(receipt, fight.id(), digest, folder, r.htmlDigest, r.jsonDigest, options);
          }
          available.put(
              fight.id(), "Report ready: " + data.relativize(folder.resolve("index.html")));
          return SafePaths.reportFile(folder);
        }
      } catch (RuntimeException ex) {
        /* Incomplete receipts are repaired without deleting the report. */
      }
    }
    String htmlDigest, jsonDigest;
    if (defaultExporter) {
      var result = ReportExporter.exportWithDigests(folder, fight, options);
      htmlDigest = result.htmlDigest();
      jsonDigest = result.jsonDigest();
    } else {
      exporter.export(folder, fight, options);
      htmlDigest = fileDigest(folder.resolve("index.html"));
      jsonDigest = fileDigest(folder.resolve("report.json"));
    }
    Path file = SafePaths.reportFile(folder);
    writeStampedReceipt(receipt, fight.id(), digest, folder, htmlDigest, jsonDigest, options);
    available.put(fight.id(), "Report ready: " + data.relativize(folder.resolve("index.html")));
    if (notify) completed.accept(new ExportNotifications.Completion(fight.id(), digest));
    return file;
  }

  private void writeStampedReceipt(
      Path receipt,
      String id,
      String digest,
      Path folder,
      String htmlDigest,
      String jsonDigest,
      ReportExporter.Options options)
      throws IOException {
    long recMtime = 0L, recSize = 0L;
    try {
      Path recFile = store.recordingFile(id);
      if (Files.isRegularFile(recFile, LinkOption.NOFOLLOW_LINKS)) {
        var attr = Files.readAttributes(recFile, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        recMtime = attr.lastModifiedTime().toMillis();
        recSize = attr.size();
      }
    } catch (IOException | RuntimeException ignored) {}
    var htmlAttr = Files.readAttributes(folder.resolve("index.html"), java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    var jsonAttr = Files.readAttributes(folder.resolve("report.json"), java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    String folderName = folder.getFileName().toString();
    String optionsKey = options.toString();
    String corrKey = correctionKey(id);
    long htmlMtime = htmlAttr.lastModifiedTime().toMillis();
    long htmlSize = htmlAttr.size();
    long jsonMtime = jsonAttr.lastModifiedTime().toMillis();
    long jsonSize = jsonAttr.size();
    String stamp = computeFastStamp(
        id, digest, folderName, htmlDigest, jsonDigest,
        ReportExporter.FORMAT_VERSION, optionsKey, corrKey,
        recMtime, recSize, htmlMtime, htmlSize, jsonMtime, jsonSize);
    AtomicJson.write(
        receipt,
        new Receipt(
            id,
            digest,
            folderName,
            htmlDigest,
            jsonDigest,
            ReportExporter.FORMAT_VERSION,
            optionsKey,
            corrKey,
            recMtime,
            recSize,
            htmlMtime,
            htmlSize,
            jsonMtime,
            jsonSize,
            stamp));
  }

  private static String computeFastStamp(
      String id,
      String digest,
      String folder,
      String htmlDigest,
      String jsonDigest,
      int formatVersion,
      String optionsKey,
      String correctionKey,
      long recMtime,
      long recSize,
      long htmlMtime,
      long htmlSize,
      long jsonMtime,
      long jsonSize) {
    try {
      var md = MessageDigest.getInstance("SHA-256");
      String payload =
          id + "\n" + digest + "\n" + folder + "\n" + htmlDigest + "\n" + jsonDigest
              + "\n" + formatVersion + "\n" + optionsKey + "\n" + correctionKey
              + "\n" + recMtime + ":" + recSize
              + "\n" + htmlMtime + ":" + htmlSize
              + "\n" + jsonMtime + ":" + jsonSize;
      return HexFormat.of().formatHex(md.digest(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  /** Streams fight JSON directly into SHA-256 without retaining a full JSON string in memory. */
  private static String fightDigest(FightRecord fight, ReportExporter.Options options)
      throws IOException {
    try {
      var md = MessageDigest.getInstance("SHA-256");
      try (var out = new DigestOutputStream(java.io.OutputStream.nullOutputStream(), md);
          var writer = new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8)) {
        AtomicJson.GSON.toJson(fight, writer);
        writer.write(options.toString());
        writer.write(Integer.toString(ReportExporter.FORMAT_VERSION));
      }
      return HexFormat.of().formatHex(md.digest());
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  private static String fileDigest(Path p) throws IOException {
    if (Files.isSymbolicLink(p) || Files.size(p) > 2L * 1024 * 1024 * 1024)
      throw new IOException("Unsafe or oversized export");
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      try (var in = Files.newInputStream(p)) {
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n);
      }
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
