package dev.phenomena.analytics;

import java.util.*;

/**
 * One table of metric labels, units and confidence used by the in-game GUI and embedded in each
 * HTML report, so both surfaces describe the same quantity the same way.
 */
public final class MetricDefs {
  public record Def(String key, String label, String unit, String confidence, String help) {}

  public static final List<Def> ALL =
      List.of(
          new Def(
              "accuracy",
              "Combat accuracy",
              "%",
              "Inferred",
              "Confirmed hits / (attempts minus confirmed shield blocks). Uncertain attempts stay"
                  + " in the denominator."),
          new Def(
              "hits",
              "Confirmed hits",
              "",
              "Confirmed source",
              "Server melee damage events from the local player, matched to an attack."),
          new Def(
              "attempts",
              "Attack attempts",
              "",
              "Observed",
              "Unique eligible combat attempts. Noncombat inputs and duplicates are excluded;"
                  + " older recordings keep their original policy."),
          new Def(
              "emptyMisses",
              "Eligible misses",
              "",
              "Observed",
              "Aimed empty swings with opponent geometry and no server confirmation in the confirmation"
                  + " window. Inferred misses, not proof of server rejection. Historical"
                  + " empty-swing counts retain their older policy."),
          new Def(
              "uncertain",
              "Uncertain attacks",
              "",
              "Inferred",
              "Entity attacks with no matching server report. Not proven misses."),
          new Def(
              "averageReach",
              "Average reach",
              "m",
              "Observed",
              "Eye to attack-pick contact on confirmed survival hits. Not a server verdict."),
          new Def(
              "maxReach",
              "Maximum reach",
              "m",
              "Observed",
              "Largest eye to attack-pick contact on a confirmed survival hit."),
          new Def(
              "jumpCandidates",
              "Jump candidates",
              "",
              "Inferred",
              "Actual jumps within the signed client-tick window around incoming damage. Same tick"
                  + " is an ideal candidate; success is unavailable."),
          new Def(
              "crits",
              "Critical hits",
              "%",
              "Confirmed source / inferred match",
              "Confirmed hits the server showed with its critical-hit animation on the opponent in"
                  + " the same moment. Recordings made before crits were counted again show none."),
          new Def(
              "bestCombo",
              "Longest combo",
              "",
              "Confirmed source",
              "Most confirmed hits in a row the opponent did not answer. A hit by the opponent, a"
                  + " same-tick trade or 3 s without a hit ends a combo, which is two or more hits."),
          new Def(
              "shieldBlocks",
              "Confirmed shield blocks",
              "",
              "Confirmed source / inferred match",
              "Attack into a blocking target followed by the server's shield sound at the target"
                  + " and no damage event. Removed from the accuracy denominator."),
          new Def(
              "reachWithin",
              "Reach in target window",
              "%",
              "Observed",
              "Eligible confirmed hits (ray contact) within the configured target and tolerance."),
          new Def(
              "reachDeviation",
              "Reach consistency",
              "m",
              "Observed",
              "Population standard deviation of eligible confirmed-hit reach; lower is more"
                  + " consistent."),
          new Def(
              "reachError",
              "Average deviation from target",
              "m",
              "Observed",
              "Mean absolute difference between eligible hit reach and the configured target."),
          new Def(
              "aimCentral",
              "Central aim",
              "%",
              "Observed geometry",
              "Hits graded ideal or good by the client hitbox heuristic. Not a damage measure."),
          new Def(
              "aimDistance",
              "Distance from ideal point",
              "m",
              "Observed geometry",
              "Mean blocks between the recorded contact and the region's ideal point; SD is aim"
                  + " consistency."));

  private static final Map<String, Def> BY_KEY = new HashMap<>();

  static {
    for (var d : ALL) BY_KEY.put(d.key(), d);
  }

  private MetricDefs() {}

  public static Def get(String key) {
    var d = BY_KEY.get(key);
    if (d == null) throw new IllegalArgumentException(key);
    return d;
  }
}
