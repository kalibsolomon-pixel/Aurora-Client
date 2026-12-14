package dev.phenomena.gui;

import dev.phenomena.PhenomenaClient;
import dev.phenomena.analytics.*;
import dev.phenomena.combat.fights.FightRecord;
import java.util.*;

/**
 * Client-thread cache of derived analytics. Aggregates are recomputed only when history changes
 * (tracked by {@link PhenomenaClient#historyVersion}) or the scope changes, never per frame.
 * Timelines loaded on demand for detail views live in a small LRU, not in history.
 */
public final class DataCache {
  private static final int FULL_CAPACITY = 4, ANALYTICS_CAPACITY = 256;

  private static long version = -1;
  private static final Map<Integer, Aggregate> AGGREGATES = new HashMap<>();
  private static final Map<String, FightRecord> BY_ID = new HashMap<>();
  private static final Map<String, FightAnalytics> ANALYTICS =
      new LinkedHashMap<>(64, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, FightAnalytics> e) {
          return size() > ANALYTICS_CAPACITY;
        }
      };
  private static final Map<String, FightRecord> FULL =
      new LinkedHashMap<>(8, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, FightRecord> e) {
          return size() > FULL_CAPACITY;
        }
      };
  private static final Set<String> FAILED = new HashSet<>();
  private static final Set<String> LOADING = new HashSet<>();

  private DataCache() {}

  private static void sync() {
    if (version != PhenomenaClient.historyVersion) {
      version = PhenomenaClient.historyVersion;
      AGGREGATES.clear();
      BY_ID.clear();
      for (var f : PhenomenaClient.history) BY_ID.put(f.id(), f);
      FAILED.retainAll(BY_ID.keySet());
      FULL.keySet().retainAll(BY_ID.keySet());
      ANALYTICS.keySet().retainAll(BY_ID.keySet());
    }
  }

  /** Aggregate over the newest {@code limit} fights. */
  public static Aggregate aggregate(int limit) {
    sync();
    return AGGREGATES.computeIfAbsent(
        limit,
        l -> {
          var h = PhenomenaClient.history;
          return new Aggregate(
              List.copyOf(h.subList(0, Math.min(l, h.size()))), DataCache::analytics);
        });
  }

  public static FightAnalytics analytics(FightRecord f) {
    return ANALYTICS.computeIfAbsent(f.id(), id -> FightAnalytics.of(FULL.getOrDefault(id, f)));
  }

  public static FightRecord summary(String id) {
    if (id == null) return null;
    sync();
    return BY_ID.get(id);
  }

  /** The record with timeline if available now: in history or the on-demand LRU. */
  public static FightRecord full(String id) {
    var s = summary(id);
    if (s == null || s.hasTimeline()) return s;
    return FULL.get(id);
  }

  public static boolean failed(String id) { return FAILED.contains(id); }

  public static boolean loading(String id) {
    return LOADING.contains(id);
  }

  /**
   * Requests a timeline from disk on the storage worker. {@code done} runs on the client thread
   * after the record is cached (or the load failed).
   */
  public static void requestTimeline(String id, Runnable done) {
    if (id == null || full(id) != null || LOADING.contains(id) || PhenomenaClient.store == null) return;
    FAILED.remove(id);
    LOADING.add(id);
    var mc = net.minecraft.client.Minecraft.getInstance();
    boolean queued =
        PhenomenaClient.store.submit(
            () -> {
              FightRecord loaded = null;
              String error = null;
              try {
                loaded = PhenomenaClient.store.readOne(id);
              } catch (java.io.IOException | RuntimeException ex) {
                error = ex.getMessage();
              }
              var result = loaded;
              var message = error;
              mc.execute(
                  () -> {
                    LOADING.remove(id);
                    if (summary(id) == null) return;
                    if (result != null) {
                      FULL.put(id, PhenomenaClient.corrections.apply(result));
                      ANALYTICS.remove(id);
                      // Only this fight's timeline arrived; keep AGGREGATES and BY_ID intact.
                    }
                    else {
                      FAILED.add(id);
                      Notices.post("Timeline unavailable" + (message == null ? "" : ". " + message), Notices.Level.ERROR);
                    }
                    done.run();
                  });
            });
    if (!queued) {
      LOADING.remove(id);
      FAILED.add(id);
    }
  }

  /** Applies a result you set (null restores Pulsar's) to a loaded timeline. */
  public static void corrected(String id, FightRecord.Outcome outcome) {
    FULL.computeIfPresent(id, (k, f) -> f.corrected(outcome));
    ANALYTICS.remove(id);
  }

  public static void forget(String id) {
    FAILED.remove(id);
    FULL.remove(id);
    ANALYTICS.remove(id);
  }
}
