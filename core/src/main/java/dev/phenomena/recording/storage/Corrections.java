package dev.phenomena.recording.storage;

import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.fights.FightRecord.Outcome;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Results you set by hand, kept in {@code corrections.json} beside the recordings. Recordings are
 * never rewritten: a correction is applied to the loaded copy, which keeps the recording's own
 * result inside it. The map is client-thread confined; reads and writes run on the storage worker
 * with a snapshot.
 */
public final class Corrections {
  public static final int VERSION = 1;
  static final int LIMIT = 10_000;

  private record Stored(int version, Map<String, Outcome> results) {}

  private final Map<String, Outcome> results = new HashMap<>();

  /** Replaces the in-memory corrections with ones read from disk. */
  public void replaceAll(Map<String, Outcome> loaded) {
    results.clear();
    results.putAll(loaded);
  }

  public Outcome get(String id) {
    return results.get(id);
  }

  /** {@code f} with its correction applied, or {@code f} itself when there is none. */
  public FightRecord apply(FightRecord f) {
    var o = f == null ? null : results.get(f.id());
    return o == null ? f : f.corrected(o);
  }

  /** Sets a result, or removes the correction when {@code outcome} is null; returns a snapshot. */
  public Map<String, Outcome> set(String id, Outcome outcome) {
    if (outcome == null || outcome == Outcome.INTERRUPTED) results.remove(id);
    else if (results.size() < LIMIT || results.containsKey(id)) results.put(id, outcome);
    return Map.copyOf(results);
  }

  /**
   * Reads corrections on the storage worker. A file that cannot be read is kept as a
   * {@code .corrupt-<time>.bak} copy, then treated as empty; invalid entries are skipped.
   */
  public static Map<String, Outcome> read(Path file) throws IOException {
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return Map.of();
    try {
      var stored = AtomicJson.GSON.fromJson(Files.readString(file), Stored.class);
      if (stored == null || stored.results() == null) throw new IOException("Empty corrections");
      if (stored.version() > VERSION) throw new IOException("Newer corrections format");
      Map<String, Outcome> valid = new HashMap<>();
      for (var e : stored.results().entrySet()) {
        if (valid.size() >= LIMIT) break;
        if (e.getValue() == null || e.getValue() == Outcome.INTERRUPTED) continue;
        try {
          UUID.fromString(e.getKey());
          valid.put(e.getKey(), e.getValue());
        } catch (IllegalArgumentException | NullPointerException ignored) {
          // Not a recording id.
        }
      }
      return valid;
    } catch (IOException | RuntimeException ex) {
      Files.copy(
          file,
          file.resolveSibling(file.getFileName() + ".corrupt-" + System.currentTimeMillis() + ".bak"),
          StandardCopyOption.REPLACE_EXISTING);
      throw new IOException("Corrections could not be read and were backed up", ex);
    }
  }

  public static void write(Path file, Map<String, Outcome> snapshot) throws IOException {
    AtomicJson.write(file, new Stored(VERSION, new TreeMap<>(snapshot)));
  }
}
