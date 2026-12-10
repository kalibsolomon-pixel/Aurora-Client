package dev.phenomena.analytics;

import dev.phenomena.combat.fights.FightRecord;
import java.util.*;

/** Pure history filtering and sorting; operates on summaries only, never loads timelines. */
public final class HistoryQuery {
  public enum OutcomeFilter {
    ALL("All outcomes"),
    UNKNOWN("Unknown"),
    LOSS("Loss"),
    INTERRUPTED("Interrupted"),
    WIN("Win"),
    DRAW("Draw");

    public final String label;

    OutcomeFilter(String label) {
      this.label = label;
    }

    public boolean accepts(FightRecord f) {
      return this == ALL || f.outcome().name().equals(name());
    }
  }

  public enum Sort {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    HITS("Most hits"),
    ACCURACY("Accuracy"),
    REACH("Average reach"),
    DURATION("Duration");

    public final String label;

    Sort(String label) {
      this.label = label;
    }
  }

  /** Your results against one opponent; draws, unknown and interrupted results are "other". */
  public record Opponent(String name, int recordings, int wins, int losses) {
    public int other() {
      return recordings - wins - losses;
    }
  }

  private HistoryQuery() {}

  /** The opponent a recording is filed under, or null for a manual session (any players). */
  public static String opponent(FightRecord f) {
    return f.manual() ? null : Format.opponent(f.opponentLabel(), f.opponent());
  }

  /** Every opponent with your record against them, most recordings first, then by name. */
  public static List<Opponent> opponents(List<FightRecord> fights) {
    Map<String, int[]> counts = new HashMap<>();
    for (var f : fights) {
      String name = opponent(f);
      if (name != null) count(counts.computeIfAbsent(name, k -> new int[3]), f);
    }
    List<Opponent> out = new ArrayList<>(counts.size());
    for (var e : counts.entrySet())
      out.add(new Opponent(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2]));
    out.sort(
        Comparator.comparingInt(Opponent::recordings)
            .reversed()
            .thenComparing(Opponent::name, String.CASE_INSENSITIVE_ORDER));
    return out;
  }

  /** Your record against {@code name}, counted over {@code fights}. */
  public static Opponent against(List<FightRecord> fights, String name) {
    int[] c = new int[3];
    for (var f : fights) if (name != null && name.equals(opponent(f))) count(c, f);
    return new Opponent(name, c[0], c[1], c[2]);
  }

  private static void count(int[] c, FightRecord f) {
    c[0]++;
    if (f.outcome() == FightRecord.Outcome.WIN) c[1]++;
    else if (f.outcome() == FightRecord.Outcome.LOSS) c[2]++;
  }

  /** Returns a new list; ties fall back to newest first for a stable presentation. */
  public static List<FightRecord> apply(
      List<FightRecord> fights, OutcomeFilter filter, Sort sort) {
    return apply(fights, filter, sort, null);
  }

  /** As {@link #apply(List, OutcomeFilter, Sort)}, keeping only {@code opponent} unless null. */
  public static List<FightRecord> apply(
      List<FightRecord> fights, OutcomeFilter filter, Sort sort, String opponent) {
    Comparator<FightRecord> newest =
        Comparator.comparingLong(FightRecord::startEpochMillis).reversed();
    Comparator<FightRecord> order =
        switch (sort) {
          case NEWEST -> newest;
          case OLDEST -> Comparator.comparingLong(FightRecord::startEpochMillis);
          case HITS -> Comparator.comparingInt((FightRecord f) -> f.statistics().hits).reversed();
          case ACCURACY -> descendingNaNLast(f -> Aggregate.trendValue(f, TrendMetric.ACCURACY));
          case REACH -> descendingNaNLast(f -> Aggregate.trendValue(f, TrendMetric.REACH));
          case DURATION -> Comparator.comparingLong(FightRecord::durationNanos).reversed();
        };
    List<FightRecord> out = new ArrayList<>();
    for (var f : fights)
      if (filter.accepts(f) && (opponent == null || opponent.equals(opponent(f)))) out.add(f);
    out.sort(order.thenComparing(newest));
    return out;
  }

  private static Comparator<FightRecord> descendingNaNLast(
      java.util.function.ToDoubleFunction<FightRecord> key) {
    return (a, b) -> {
      double x = key.applyAsDouble(a), y = key.applyAsDouble(b);
      if (Double.isNaN(x) || Double.isNaN(y))
        return Boolean.compare(Double.isNaN(x), Double.isNaN(y));
      return Double.compare(y, x);
    };
  }
}
