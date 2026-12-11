package dev.phenomena.combat.metrics;

import dev.phenomena.combat.events.CombatEvent;
import dev.phenomena.combat.fights.FightRecord;
import java.util.*;

/**
 * Critical hits and combos of one recording, from its frozen events and hit evaluations. The combat
 * engine fills a recording's counts with it as the recording finalizes, and reports mark each hit
 * with it, so both always agree.
 *
 * <ul>
 *   <li>A critical hit is a confirmed hit with the server's critical-hit animation on the opponent
 *       within one client tick of it, before or after; one animation marks one hit.
 *   <li>A combo is two or more of your confirmed hits in a row. The opponent's attributed hit ends
 *       it, as does 3 s without a hit by either side. Hits from both sides in the same tick cannot
 *       be ordered, so a traded hit extends neither: it ends the run, or is taken back from it when
 *       the opponent's hit is observed after it.
 * </ul>
 */
public final class CritsAndCombos {
  static final long COMBO_GAP_NANOS = 3_000_000_000L;

  /** Attack sequences of critical hits, and each combo as its hits' attack sequences in order. */
  public record Result(Set<Long> crits, List<List<Long>> combos) {
    public int best() {
      int best = 0;
      for (var c : combos) best = Math.max(best, c.size());
      return best;
    }

    /** The 1-based combo a hit belongs to, or 0. */
    public int comboOf(long attackSequence) {
      for (int i = 0; i < combos.size(); i++)
        if (combos.get(i).contains(attackSequence)) return i + 1;
      return 0;
    }

    /** Writes the counts into a recording's statistics. */
    public void countInto(Statistics s) {
      s.crits = crits.size();
      s.combos = combos.size();
      s.bestCombo = best();
    }
  }

  private CritsAndCombos() {}

  public static Result of(FightRecord f) {
    return of(f.events(), f.evaluations(), f.opponent());
  }

  public static Result of(
      List<CombatEvent> events, List<FightRecord.Evaluation> evaluations, String opponent) {
    Map<Long, Long> hitByEvidence = new HashMap<>();
    for (var ev : evaluations) if (ev.hit()) hitByEvidence.put(ev.evidenceSequence(), ev.attackSequence());
    Set<Long> crits = new LinkedHashSet<>();
    List<List<Long>> combos = new ArrayList<>();
    List<Long> run = new ArrayList<>();
    Long runTick = null, pendingCrit = null, lastHitTick = null, lastHitSeq = null;
    Long lastIncomingTick = null;
    boolean lastHitCrit = false;
    long lastMark = -1;
    for (var e : events) {
      Long tick = e.clientTick();
      switch (e.kind()) {
        case HURT -> {
          Long attack = hitByEvidence.get(e.sequence());
          if (attack == null) continue;
          lastHitTick = tick;
          lastHitSeq = attack;
          lastHitCrit = sameMoment(pendingCrit, tick);
          if (lastHitCrit) crits.add(attack);
          pendingCrit = null;
          if (tick != null && tick.equals(lastIncomingTick)) {
            close(run, combos); // A same-tick trade extends neither side.
            runTick = null;
          } else {
            if (lastMark < 0 || e.nanoTime() - lastMark > COMBO_GAP_NANOS) close(run, combos);
            run.add(attack);
            runTick = tick;
          }
          lastMark = e.nanoTime();
        }
        case CRIT -> {
          if (tick == null || !Objects.equals(e.target(), opponent)) continue;
          if (!lastHitCrit && lastHitSeq != null && sameMoment(lastHitTick, tick)) {
            lastHitCrit = true;
            crits.add(lastHitSeq);
          } else pendingCrit = tick;
        }
        case DAMAGE_IN -> {
          if (!e.attributedTo(opponent)) continue;
          if (runTick != null && runTick.equals(tick) && !run.isEmpty())
            run.removeLast(); // The run's last hit traded with this one.
          close(run, combos);
          runTick = null;
          lastIncomingTick = tick;
          lastMark = e.nanoTime();
        }
        default -> {}
      }
    }
    close(run, combos);
    return new Result(Collections.unmodifiableSet(crits), List.copyOf(combos));
  }

  private static boolean sameMoment(Long a, Long b) {
    return a != null && b != null && Math.abs(a - b) <= 1;
  }

  private static void close(List<Long> run, List<List<Long>> combos) {
    if (run.size() >= 2) combos.add(List.copyOf(run));
    run.clear();
  }
}
