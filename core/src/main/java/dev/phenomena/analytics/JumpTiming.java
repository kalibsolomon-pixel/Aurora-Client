package dev.phenomena.analytics;

/** Counts incoming hits once, keeping the classification made with each recording's policy. */
public final class JumpTiming {
  public static final int LIMIT = dev.phenomena.combat.quality.JumpResets.MAX_OFFSET;
  private final int[] counts = new int[2 * LIMIT + 1], candidates = new int[counts.length];
  private int peak, window = -1;
  private boolean mixed;
  private int attributed, unattributed, same, nearby, outside, absent, airborne, excluded, unknown;
  private FightAnalytics latest;

  void add(FightAnalytics timeline) {
    for (var hit : timeline.incoming) {
      if (!hit.attributed()) {
        unattributed++;
        continue;
      }
      latest = timeline;
      attributed++;
      switch (hit.jumpClass()) {
        case "IDEAL_CANDIDATE" -> same++;
        case "ATTEMPT_CANDIDATE" -> nearby++;
        case "OUTSIDE_WINDOW" -> outside++;
        case "NO_JUMP" -> { absent++; continue; }
        case "AIRBORNE" -> { airborne++; continue; }
        case "EXCLUDED" -> { excluded++; continue; }
        default -> { unknown++; continue; }
      }
      // An airborne hit may still have an offset. Only judged jumps belong in the chart.
      int ticks = timeline.fight.policy().jumpWindowTicks();
      if (window < 0) window = ticks;
      else if (window != ticks) mixed = true;
      int bin = LIMIT + Math.toIntExact(hit.jumpOffsetTicks());
      peak = Math.max(peak, ++counts[bin]);
      if (!"OUTSIDE_WINDOW".equals(hit.jumpClass())) candidates[bin]++;
    }
  }

  public FightAnalytics latest() { return latest; }
  public int attributed() { return attributed; }
  public int unattributed() { return unattributed; }
  public int same() { return same; }
  public int nearby() { return nearby; }
  public int outside() { return outside; }
  public int absent() { return absent; }
  public int airborne() { return airborne; }
  public int excluded() { return excluded; }
  public int unknown() { return unknown; }
  public int judged() { return same + nearby + outside + absent; }
  public int peak() { return peak; }
  public int count(int offset) { return counts[LIMIT + offset]; }
  public int candidates(int offset) { return candidates[LIMIT + offset]; }
  /** No single window applies when policies differ or no jumps were judged. */
  public int window() { return mixed ? -1 : window; }
  public boolean mixed() { return mixed; }
}
