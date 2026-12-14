package dev.phenomena.recording.storage;

import dev.phenomena.combat.fights.FightRecord;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * All operations run on the single bounded writer. Existing reports are replaced only atomically.
 */
public final class FightStore implements AutoCloseable {
  public static final long MAX_RECORDING_BYTES = 512L * 1024 * 1024;
  private static final int SCAN_LIMIT = 2000;
  private static final int HISTORY_LIMIT = 1000;
  private final Path directory;
  // Memory can resolve a report on its own worker. Publish only the completed index.
  private volatile Map<String, Path> loadedPaths = Map.of();
  private final Consumer<String> errors;
  private final ThreadPoolExecutor writer;

  public FightStore(Path directory, Consumer<String> errors) {
    this.directory = directory;
    this.errors = errors;
    writer =
        new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(128),
            r -> {
              var t = new Thread(r, "phenomena-storage");
              t.setDaemon(true);
              t.setPriority(Thread.MIN_PRIORITY);
              return t;
            },
            new ThreadPoolExecutor.AbortPolicy());
  }

  public boolean submit(Runnable task) {
    if (submitMaintenance(task)) return true;
    errors.accept("Storage queue full; operation was not saved");
    return false;
  }

  /** Optional work can stop on shutdown or saturation without reporting a failed player save. */
  boolean submitMaintenance(Runnable task) {
    try {
      writer.execute(
          () -> {
            try {
              task.run();
            } catch (RuntimeException ex) {
              errors.accept("Storage error: " + ex.getMessage());
            }
          });
      return true;
    } catch (RejectedExecutionException ex) {
      return false;
    }
  }

  public void load(Consumer<List<FightRecord>> result) {
    submit(
        () -> {
          try {
            result.accept(readAll());
          } catch (IOException ex) {
            errors.accept(ex.toString());
          }
        });
  }

  public Path directory() {
    return directory;
  }

  public void loadOne(String id, Consumer<FightRecord> result) {
    submit(
        () -> {
          try {
            result.accept(readOne(id));
          } catch (IOException | RuntimeException ex) {
            errors.accept("Could not load fight: " + ex.getMessage());
          }
        });
  }

  /** Reads one managed recording by UUID. Call from the storage worker, never render code. */
  public FightRecord readOne(String id) throws IOException {
    Path p;
    try {
      p = path(id);
    } catch (IllegalArgumentException ex) {
      throw new IOException("Invalid fight identifier");
    }
    if (!Files.exists(p)) throw new IOException("Recording not found");
    if (Files.isSymbolicLink(p) || Files.size(p) > MAX_RECORDING_BYTES)
      throw new IOException("Unsafe report");
    var f = decode(Files.readString(p));
    if (!f.id().equals(id)) throw new IOException("Report ID mismatch");
    return f;
  }

  public void save(FightRecord fight, int retention, long byteLimit) {
    submit(
        () -> {
          try {
            AtomicJson.write(path(fight.id()), fight);
            prune(retention, byteLimit);
          } catch (IOException ex) {
            errors.accept(ex.toString());
          }
        });
  }

  /**
   * Automatic pipeline entry; caller is already on the bounded storage worker. No destructive
   * pruning.
   */
  public Path persistFinalized(FightRecord fight) throws IOException {
    Path existing = path(fight.id());
    if (Files.exists(existing)) {
      readOne(fight.id());
      return existing;
    }
    Path file = dev.phenomena.platform.SafePaths.recordingFolder(directory.getParent(), fight)
        .resolve(fight.id() + ".json");
    AtomicJson.write(file, fight);
    return file;
  }

  public void delete(String id, Runnable done) {
    submit(
        () -> {
          try {
            deleteNow(id);
            done.run();
          } catch (IOException ex) {
            errors.accept(ex.toString());
          }
        });
  }

  /** On the storage worker. Never delete a directory or follow a redirected recording root. */
  void deleteNow(String id) throws IOException {
    if (Files.isSymbolicLink(directory)) throw new IOException("Refusing redirected fights folder");
    Path file = path(id);
    if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
      if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
        throw new IOException("Expected a recording file");
      Files.delete(file);
    }
  }

  private record Candidate(Path path, long modified) {}

  /** Keep the newest candidates with one metadata read per file and a bounded sort. */
  private List<Candidate> candidates() throws IOException {
    var order = Comparator.comparingLong(Candidate::modified).thenComparing(Candidate::path);
    var newest = new PriorityQueue<>(SCAN_LIMIT, order);
    Files.walkFileTree(directory, Set.of(), 2, new SimpleFileVisitor<>() {
      @Override
      public FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attributes) {
        if (attributes.isRegularFile() && file.getFileName().toString().endsWith(".json")) {
          var candidate = new Candidate(file, attributes.lastModifiedTime().toMillis());
          if (newest.size() < SCAN_LIMIT) newest.add(candidate);
          else if (order.compare(candidate, newest.element()) > 0) {
            newest.remove();
            newest.add(candidate);
          }
        }
        return FileVisitResult.CONTINUE;
      }

      @Override
      public FileVisitResult visitFileFailed(Path file, IOException failure) throws IOException {
        if (file.equals(directory)) throw failure;
        errors.accept("Skipped unreadable entry " + file.getFileName());
        return FileVisitResult.CONTINUE;
      }
    });
    return newest.stream().sorted(order.reversed()).toList();
  }

  public List<FightRecord> readAll() throws IOException {
    if (Files.isSymbolicLink(directory)) throw new IOException("Refusing redirected fights folder");
    Files.createDirectories(directory);
    List<FightRecord> result = new ArrayList<>();
    Map<String, Path> paths = new HashMap<>();
    long loadedBytes = 0;
    int loadedEvents = 0;
    for (var candidate : candidates()) {
      if (result.size() == HISTORY_LIMIT) break;
      Path p = candidate.path();
      try {
        if (Files.isSymbolicLink(p) || Files.isSymbolicLink(p.getParent()))
          throw new IOException("Refusing symbolic link");
        long size = Files.size(p);
        if (size > MAX_RECORDING_BYTES) throw new IOException("Oversize recording");
        var f = decode(Files.readString(p));
        if (!p.getFileName().toString().equals(f.id() + ".json"))
          throw new IOException("ID mismatch");
        if (paths.putIfAbsent(f.id(), p) != null) continue;
        if (loadedBytes + size <= 64L * 1024 * 1024 && loadedEvents + f.events().size() <= 50000) {
          result.add(f);
          loadedBytes += size;
          loadedEvents += f.events().size();
        } else {
          result.add(f.summaryOnly());
        }
      } catch (IOException | RuntimeException ex) {
        errors.accept("Skipped report " + p.getFileName() + ": " + ex.getMessage());
      }
    }
    loadedPaths = Map.copyOf(paths);
    result.sort(Comparator.comparingLong(FightRecord::startEpochMillis).reversed());
    return result;
  }

  public static FightRecord decode(String json) throws IOException {
    try {
      var f = AtomicJson.GSON.fromJson(json, FightRecord.class);
      if (f == null || (f.schemaVersion() < 1 || f.schemaVersion() > FightRecord.SCHEMA))
        throw new IOException("Unsupported report schema; preserved");
      UUID.fromString(f.id());
      if (f.statistics() == null
          || f.events() == null
          || f.events().size() > (f.manual() ? 1_000_000 : 10000)
          || f.outcome() == null
          || f.durationNanos() < 0) throw new IOException("Invalid report");
      long seq = -1, time = -1;
      for (var e : f.events()) {
        if (e == null
            || e.kind() == null
            || e.confidence() == null
            || e.sequence() <= seq
            || e.nanoTime() < time) throw new IOException("Invalid event order");
        seq = e.sequence();
        time = e.nanoTime();
      }
      return f;
    } catch (RuntimeException ex) {
      throw new IOException("Malformed report", ex);
    }
  }

  private record Stored(Path path, long start, long bytes) {}

  private void prune(int retention, long maxBytes) throws IOException {
    List<Stored> managed = new ArrayList<>();
    try (var files = Files.list(directory)) {
      for (var p :
          files.filter(f -> f.getFileName().toString().endsWith(".json")).limit(2000).toList()) {
        try {
          if (Files.isSymbolicLink(p) || Files.size(p) > MAX_RECORDING_BYTES) continue;
          var f = decode(Files.readString(p));
          if (p.getFileName().toString().equals(f.id() + ".json"))
            managed.add(new Stored(p, f.startEpochMillis(), Files.size(p)));
        } catch (IOException | RuntimeException ex) {
          /* Unknown and damaged files are preserved. */
        }
      }
    }
    managed.sort(Comparator.comparingLong(Stored::start).reversed());
    long total = 0;
    for (int i = 0; i < managed.size(); i++) {
      var f = managed.get(i);
      if (i >= retention || total + f.bytes() > maxBytes) Files.delete(f.path());
      else total += f.bytes();
    }
  }

  private Path path(String id) {
    UUID.fromString(id);
    if (Files.isSymbolicLink(directory)) throw new IllegalStateException("Refusing redirected fights folder");
    Path known = loadedPaths.get(id);
    if (known != null && !Files.isSymbolicLink(known.getParent())
        && Files.isRegularFile(known, LinkOption.NOFOLLOW_LINKS)) return known;
    Path legacy = directory.resolve(id + ".json");
    if (Files.exists(legacy, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(directory)) return legacy;
    // An imported or renamed file can be in any folder, including beyond the startup scan limit.
    try (var folders = Files.newDirectoryStream(directory)) {
      for (var folder : folders) {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) continue;
        Path candidate = folder.resolve(id + ".json");
        if (Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) return candidate;
      }
    } catch (IOException ex) {
      throw new IllegalStateException("Cannot resolve recording", ex);
    }
    return legacy;
  }

  public Path recordingFile(String id) {
    return path(id);
  }

  public boolean await(long millis) throws InterruptedException {
    var barrier = new CompletableFuture<Void>();
    if (!submit(() -> barrier.complete(null))) return false;
    try {
      barrier.get(millis, TimeUnit.MILLISECONDS);
      return true;
    } catch (ExecutionException | TimeoutException ex) {
      return false;
    }
  }

  @Override
  public void close() {
    writer.shutdown();
    try {
      if (!writer.awaitTermination(5, TimeUnit.SECONDS))
        errors.accept("Storage shutdown timed out");
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    }
  }
}
