package dev.phenomena.combat.quality;

import dev.phenomena.combat.events.CombatEvent;
import java.util.*;

/** One nearest incoming observation per actual jump, independent of packet/input ordering. */
public final class JumpResets {
  public static final int MAX_OFFSET = 20;

  public enum Grade {
    IDEAL_CANDIDATE,
    ATTEMPT_CANDIDATE,
    OUTSIDE_WINDOW,
    UNAVAILABLE
  }

  public record Sample(
      long jumpSequence, Long damageSequence, Long offsetTicks, Double offsetMillis, Grade grade) {}

  /** Live capture only needs to know whether the newly observed event completes a pair. */
  public static boolean inWindow(long tick, long other, int window) {
    long distance = Math.max(tick, other) - Math.min(tick, other);
    return distance >= 0 && distance <= MAX_OFFSET && (distance == 0 || distance <= window);
  }

  /**
   * A summary counts each actual jump once if any attributed hit is in range. The nearest hit
   * must then be in range too, so we can skip the detailed time tie-breaks and sample objects.
   * Sorting the damage ticks also handles local tick resets and events arriving out of order.
   */
  public static int countCandidates(List<CombatEvent> events, int window, String opponent) {
    long[] hits = events.stream()
        .filter(e -> e.kind() == CombatEvent.Kind.DAMAGE_IN && e.clientTick() != null
            && (opponent == null || e.attributedTo(opponent)))
        .mapToLong(CombatEvent::clientTick).sorted().toArray();
    if (hits.length == 0) return 0;
    Set<Long> seen = new HashSet<>();
    int count = 0;
    for (var e : events) {
      if (e.kind() != CombatEvent.Kind.JUMP || !seen.add(e.sequence()) || e.clientTick() == null) continue;
      long tick = e.clientTick();
      int index = Arrays.binarySearch(hits, tick);
      if (index >= 0) {
        count++;
        continue;
      }
      int next = ~index;
      if ((next < hits.length && inWindow(tick, hits[next], window))
          || (next > 0 && inWindow(tick, hits[next - 1], window))) count++;
    }
    return count;
  }

  /** Legacy form: every incoming damage observation is a candidate reference. */
  public static List<Sample> analyze(List<CombatEvent> events, int window) {
    return analyze(events, window, null);
  }

  /**
   * Pairs each actual jump with the nearest incoming hit attributed to {@code opponent}. A null
   * opponent keeps the pre-0.1.3 behaviour of using every incoming damage observation.
   */
  public static List<Sample> analyze(List<CombatEvent> events, int window, String opponent) {
    var damage =
        events.stream()
            .filter(
                e ->
                    e.kind() == CombatEvent.Kind.DAMAGE_IN
                        && (opponent == null || e.attributedTo(opponent)))
            .toList();
    List<Sample> out = new ArrayList<>();
    Set<Long> seen = new HashSet<>();
    for (var jump : events) {
      if (jump.kind() != CombatEvent.Kind.JUMP || !seen.add(jump.sequence())) continue;
      CombatEvent nearest = null;
      long best = Long.MAX_VALUE, bestTicks = Long.MAX_VALUE;
      for (var hit : damage) {
        long delta = Math.abs(jump.nanoTime() - hit.nanoTime());
        long ticks =
            jump.clientTick() == null || hit.clientTick() == null
                ? Long.MAX_VALUE
                : Math.abs(jump.clientTick() - hit.clientTick());
        if (ticks < bestTicks || (ticks == bestTicks && delta < best)) {
          best = delta;
          bestTicks = ticks;
          nearest = hit;
        }
      }
      if (nearest == null
          || jump.clientTick() == null
          || nearest.clientTick() == null
          || bestTicks > MAX_OFFSET) {
        out.add(new Sample(jump.sequence(), null, null, null, Grade.UNAVAILABLE));
        continue;
      }
      long offset = jump.clientTick() - nearest.clientTick();
      out.add(
          new Sample(
              jump.sequence(),
              nearest.sequence(),
              offset,
              (jump.nanoTime() - nearest.nanoTime()) / 1e6,
              offset == 0
                  ? Grade.IDEAL_CANDIDATE
                  : Math.abs(offset) <= window ? Grade.ATTEMPT_CANDIDATE : Grade.OUTSIDE_WINDOW));
    }
    return List.copyOf(out);
  }
}
