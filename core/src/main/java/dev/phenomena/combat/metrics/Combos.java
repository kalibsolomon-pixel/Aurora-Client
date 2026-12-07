package dev.phenomena.combat.metrics;

import dev.phenomena.combat.events.CombatEvent;
import dev.phenomena.combat.fights.FightRecord.Evaluation;
import dev.phenomena.combat.fights.MatchEvidence;
import java.util.*;

/**
 * Combo and exchange structure from confirmed observations only.
 *
 * <ul>
 *   <li>A local mark is a frozen hit evaluation, placed at its server evidence time. An opponent
 *       mark is an incoming damage event the server attributed to the tracked opponent; duplicate
 *       observations in one client tick count once.
 *   <li>A streak is a maximal run of one side's marks. It ends on a confirmed hit by the other side
 *       (retaliation), on a same-tick trade, on disengagement (no hit by anyone for {@code gap}
 *       seconds) or at the end of the recording. A combo is a streak of at least two hits.
 *   <li>Same-tick hits from both sides cannot be ordered reliably. They are marked as a trade, end
 *       both streaks and extend neither, so ordering noise cannot manufacture a combo.
 *   <li>Unattributed incoming damage, third-party damage, shield blocks, knockback and empty swings
 *       are not marks.
 *   <li>An exchange is a run of marks without a disengagement gap.
 * </ul>
 */
public final class Combos {
  public enum Side {
    LOCAL,
    OPPONENT
  }

  public enum End {
    RETALIATION,
    TRADE,
    DISENGAGE,
    RECORDING_END,
    ROUND_BOUNDARY
  }

  public record Mark(long sequence, long nanos, Long tick, Side side, boolean traded) {}

  public record Streak(
      Side side, int length, long startNanos, long endNanos, List<Long> sequences, End endedBy) {
    public boolean combo() {
      return length >= 2;
    }
  }

  public record Exchange(
      long startNanos,
      long endNanos,
      int localHits,
      int opponentHits,
      int longestLocal,
      int longestOpponent) {
    public int advantage() {
      return localHits - opponentHits;
    }
  }

  public record Result(
      List<Mark> marks,
      List<Streak> streaks,
      List<Exchange> exchanges,
      int longestUnansweredLocal,
      int longestUnansweredOpponent) {
    public List<Streak> combos(Side side) {
      List<Streak> out = new ArrayList<>();
      for (int i = 0, n = streaks.size(); i < n; i++) {
        Streak s = streaks.get(i);
        if (s.side() == side && s.combo()) out.add(s);
      }
      return List.copyOf(out);
    }

    public int longest(Side side) {
      int max = 0;
      for (int i = 0, n = streaks.size(); i < n; i++) {
        Streak s = streaks.get(i);
        if (s.side() == side && s.length() > max) max = s.length();
      }
      return max;
    }

    public int comboHits(Side side) {
      int sum = 0;
      for (int i = 0, n = streaks.size(); i < n; i++) {
        Streak s = streaks.get(i);
        if (s.side() == side && s.combo()) sum += s.length();
      }
      return sum;
    }

    public double averageCombo(Side side) {
      int sum = 0, count = 0;
      for (int i = 0, n = streaks.size(); i < n; i++) {
        Streak s = streaks.get(i);
        if (s.side() == side && s.combo()) {
          sum += s.length();
          count++;
        }
      }
      return count == 0 ? Double.NaN : (double) sum / count;
    }
  }

  private static final long[] EMPTY_LONGS = new long[0];

  private static long[] distinctSorted(long[] raw, int count) {
    if (count == 0) return EMPTY_LONGS;
    Arrays.sort(raw, 0, count);
    int out = 1;
    for (int i = 1; i < count; i++) {
      if (raw[i] != raw[out - 1]) raw[out++] = raw[i];
    }
    return out == raw.length ? raw : Arrays.copyOf(raw, out);
  }

  private Combos() {}

  public static Result analyze(
      List<CombatEvent> events, List<Evaluation> evaluations, String opponent, double gapSeconds) {
    return analyze(events, evaluations, opponent, gapSeconds, List.of());
  }

  public static Result analyze(
      List<CombatEvent> events,
      List<Evaluation> evaluations,
      String opponent,
      double gapSeconds,
      List<MatchEvidence.Round> rounds) {
    return analyze(events, evaluations, opponent, gapSeconds, rounds, List.of());
  }

  public static Result analyze(
      List<CombatEvent> events,
      List<Evaluation> evaluations,
      String opponent,
      double gapSeconds,
      List<MatchEvidence.Round> rounds,
      List<dev.phenomena.combat.tracking.CombatExchange.Interval> intervals) {
    long[] roundStarts;
    long[] roundEnds;
    if (rounds.isEmpty()) {
      roundStarts = EMPTY_LONGS;
      roundEnds = EMPTY_LONGS;
    } else {
      int rn = rounds.size();
      long[] rs = new long[rn];
      long[] re = new long[rn];
      int reCount = 0;
      for (int i = 0; i < rn; i++) {
        var r = rounds.get(i);
        rs[i] = r.startNanos();
        if (r.endNanos() != null) re[reCount++] = r.endNanos();
      }
      roundStarts = distinctSorted(rs, rn);
      roundEnds = distinctSorted(re, reCount);
    }
    long[] exchangeStarts;
    long[] exchangeEnds;
    if (intervals.isEmpty()) {
      exchangeStarts = EMPTY_LONGS;
      exchangeEnds = EMPTY_LONGS;
    } else {
      int in = intervals.size();
      long[] es = new long[in];
      long[] ee = new long[in];
      for (int i = 0; i < in; i++) {
        var iv = intervals.get(i);
        es[i] = iv.startNanos();
        ee[i] = iv.endNanos();
      }
      exchangeStarts = distinctSorted(es, in);
      exchangeEnds = distinctSorted(ee, in);
    }
    List<Mark> raw = new ArrayList<>(evaluations.size() + 16);
    for (var ev : evaluations) {
      if (!ev.hit()) continue;
      var evidence = find(events, ev.evidenceSequence());
      var attack = evidence != null ? null : find(events, ev.attackSequence());
      var at = evidence != null ? evidence : attack;
      if (at == null) continue;
      raw.add(new Mark(ev.attackSequence(), at.nanoTime(), at.clientTick(), Side.LOCAL, false));
    }
    Set<Long> opponentTicks = new HashSet<>();
    for (var e : events) {
      if (!e.attributedTo(opponent)) continue;
      if (e.clientTick() != null && !opponentTicks.add(e.clientTick())) continue;
      raw.add(new Mark(e.sequence(), e.nanoTime(), e.clientTick(), Side.OPPONENT, false));
    }
    raw.sort(Comparator.comparingLong(Mark::nanos).thenComparingLong(Mark::sequence));
    Set<Long> localTicks = new HashSet<>();
    for (var m : raw) if (m.side() == Side.LOCAL && m.tick() != null) localTicks.add(m.tick());
    List<Mark> marks = new ArrayList<>(raw.size());
    for (var m : raw) {
      boolean traded =
          m.tick() != null
              && (m.side() == Side.LOCAL
                  ? opponentTicks.contains(m.tick())
                  : localTicks.contains(m.tick()));
      marks.add(traded ? new Mark(m.sequence(), m.nanos(), m.tick(), m.side(), true) : m);
    }

    long gap = (long) (gapSeconds * 1e9);
    List<Streak> streaks = new ArrayList<>();
    List<Exchange> exchanges = new ArrayList<>();
    Side side = null;
    List<Long> current = new ArrayList<>();
    long streakStart = 0, streakEnd = 0;
    long exStart = -1, exEnd = 0, last = Long.MIN_VALUE;
    int exLocal = 0, exOpp = 0, exLongLocal = 0, exLongOpp = 0;
    int run = 0, longestLocal = 0, longestOpp = 0;
    Side runSide = null;
    int rStartIdx = 0, rEndIdx = 0, exStartIdx = 0, exEndIdx = 0;
    for (var m : marks) {
      boolean roundBoundary = false;
      boolean exchangeBoundary = false;
      // An exchange/round interval [startNanos, endNanos] is inclusive at both ends:
      // a start separates `last` and `m` when last < start <= m.nanos();
      // an end separates `last` and `m` only when last <= end < m.nanos() (never splitting a
      // mark that sits directly on its own interval's closing timestamp).
      while (exStartIdx < exchangeStarts.length && exchangeStarts[exStartIdx] <= m.nanos()) {
        if (last != Long.MIN_VALUE && exchangeStarts[exStartIdx] > last) exchangeBoundary = true;
        exStartIdx++;
      }
      while (exEndIdx < exchangeEnds.length && exchangeEnds[exEndIdx] < m.nanos()) {
        if (last != Long.MIN_VALUE && exchangeEnds[exEndIdx] >= last) exchangeBoundary = true;
        exEndIdx++;
      }
      while (rStartIdx < roundStarts.length && roundStarts[rStartIdx] <= m.nanos()) {
        if (last != Long.MIN_VALUE && roundStarts[rStartIdx] > last) roundBoundary = true;
        rStartIdx++;
      }
      while (rEndIdx < roundEnds.length && roundEnds[rEndIdx] < m.nanos()) {
        if (last != Long.MIN_VALUE && roundEnds[rEndIdx] >= last) roundBoundary = true;
        rEndIdx++;
      }
      if (roundBoundary) {
        run = 0;
        runSide = null;
      }
      if (last != Long.MIN_VALUE && (roundBoundary || exchangeBoundary || m.nanos() - last > gap)) {
        if (side != null)
          streaks.add(
              streak(
                  side,
                  current,
                  streakStart,
                  streakEnd,
                  roundBoundary ? End.ROUND_BOUNDARY : End.DISENGAGE));
        exLongLocal = Math.max(exLongLocal, side == Side.LOCAL ? current.size() : 0);
        exLongOpp = Math.max(exLongOpp, side == Side.OPPONENT ? current.size() : 0);
        exchanges.add(new Exchange(exStart, exEnd, exLocal, exOpp, exLongLocal, exLongOpp));
        side = null;
        current = new ArrayList<>();
        exStart = -1;
        exLocal = exOpp = exLongLocal = exLongOpp = 0;
      }
      if (exStart < 0) exStart = m.nanos();
      exEnd = m.nanos();
      last = m.nanos();
      if (m.side() == Side.LOCAL) exLocal++;
      else exOpp++;
      // Unanswered runs ignore disengagement; only the other side's confirmed hit ends them.
      if (m.traded()) {
        run = 0;
        runSide = null;
      } else if (runSide == m.side()) run++;
      else {
        runSide = m.side();
        run = 1;
      }
      if (runSide == Side.LOCAL) longestLocal = Math.max(longestLocal, run);
      if (runSide == Side.OPPONENT) longestOpp = Math.max(longestOpp, run);

      if (m.traded()) {
        if (side != null) {
          streaks.add(streak(side, current, streakStart, streakEnd, End.TRADE));
          if (side == Side.LOCAL) exLongLocal = Math.max(exLongLocal, current.size());
          else exLongOpp = Math.max(exLongOpp, current.size());
        }
        side = null;
        current = new ArrayList<>();
        continue;
      }
      if (side != null && side != m.side()) {
        streaks.add(streak(side, current, streakStart, streakEnd, End.RETALIATION));
        if (side == Side.LOCAL) exLongLocal = Math.max(exLongLocal, current.size());
        else exLongOpp = Math.max(exLongOpp, current.size());
        current = new ArrayList<>();
        side = null;
      }
      if (side == null) {
        side = m.side();
        streakStart = m.nanos();
      }
      current.add(m.sequence());
      streakEnd = m.nanos();
    }
    if (side != null) {
      streaks.add(streak(side, current, streakStart, streakEnd, End.RECORDING_END));
      if (side == Side.LOCAL) exLongLocal = Math.max(exLongLocal, current.size());
      else exLongOpp = Math.max(exLongOpp, current.size());
    }
    if (exStart >= 0)
      exchanges.add(new Exchange(exStart, exEnd, exLocal, exOpp, exLongLocal, exLongOpp));
    return new Result(
        List.copyOf(marks), List.copyOf(streaks), List.copyOf(exchanges), longestLocal, longestOpp);
  }

  /** Binary search by sequence; recorded events are strictly increasing in sequence. */
  static CombatEvent find(List<CombatEvent> events, long sequence) {
    int lo = 0, hi = events.size() - 1;
    while (lo <= hi) {
      int mid = (lo + hi) >>> 1;
      long s = events.get(mid).sequence();
      if (s < sequence) lo = mid + 1;
      else if (s > sequence) hi = mid - 1;
      else return events.get(mid);
    }
    return null;
  }

  private static Streak streak(Side side, List<Long> seqs, long start, long end, End why) {
    return new Streak(side, seqs.size(), start, end, List.copyOf(seqs), why);
  }
}
