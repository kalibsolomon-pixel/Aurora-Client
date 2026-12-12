package dev.phenomena.analytics;

import com.aurora.client.pulsar.PulsarReach;

import dev.phenomena.combat.events.CombatEvent;
import dev.phenomena.combat.events.CombatEvent.Kind;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.metrics.Geometry;
import dev.phenomena.combat.quality.MeleeAim;
import dev.phenomena.combat.tracking.AttackObservations;
import java.util.*;

/**
 * Timeline-derived reach, aim, accuracy and jump-reset values for one recorded fight. Built only
 * from stored raw events and the frozen evaluations, so every number can be traced back to a
 * recorded observation. Correlation is not repeated here: an attack is a hit exactly when the
 * engine recorded a hit evaluation for it, and a confirmed shield block exactly when it recorded a
 * shield evaluation.
 *
 * <p>Instances are immutable and independent of Minecraft classes; the in-game GUI and the HTML
 * report both consume them.
 */
public final class FightAnalytics {
  /** An interaction keeps combat "active" for this long; matches the retired exchange timeout. */
  static final double ACTIVE_WINDOW_SECONDS = 3;

  /** A correlated hit. Times are seconds since the first recorded event. */
  public record Hit(
      long attackSequence,
      double time,
      double evidenceTime,
      double reach,
      boolean rayContact,
      double aimHorizontal,
      double aimVertical,
      CombatEvent.Measurement measurement,
      String weapon,
      String face,
      double aimDistance,
      Long tick) {}

  /**
   * An attempt without a correlated server report. Empty swings carry geometry only when a
   * plausible recent opponent was in range; uncertain attempts were aimed at an entity.
   */
  public record Miss(
      long sequence,
      double time,
      boolean empty,
      boolean geometry,
      double estimatedReach,
      boolean rayContact,
      double aimHorizontal,
      double aimVertical) {}

  /** A confirmed shield block or disable, timed at the swing that led to it. */
  public record Blocked(long sequence, double time) {}

  /**
   * One incoming damage observation. {@code attribution} is the stored server-source attribution
   * (OPPONENT_DIRECT, OPPONENT_INDIRECT, OTHER_ENTITY, UNATTRIBUTED) or, for recordings before
   * 0.1.3, OPPONENT_LEGACY / UNATTRIBUTED. Knockback is the server velocity update within one tick
   * (blocks/tick, horizontal); speedAfter is the mean horizontal speed 0.1-0.4 s later.
   */
  public record Incoming(
      long sequence,
      double time,
      Long tick,
      String attribution,
      boolean attributed,
      Double knockback,
      Boolean ground,
      Boolean sprinting,
      Boolean movementValid,
      String jumpClass,
      Long jumpOffsetTicks,
      Double speedAfter) {}

  public record WeaponReach(int eligible, int within, double mean, double deviation, double max) {}

  public record ReachSummary(
      double target,
      double tolerance,
      int eligible,
      int within,
      double mean,
      double deviation,
      double max,
      double meanAbsoluteError,
      double[] values,
      String[] weapons,
      Map<String, WeaponReach> byWeapon) {
    public double withinPercent() {
      return eligible == 0 ? Double.NaN : 100.0 * within / eligible;
    }
  }

  public record AimSample(
      long sequence,
      double time,
      String weapon,
      String face,
      double x,
      double y,
      double z,
      double horizontal,
      double vertical,
      String grade,
      double distance,
      String reachBand,
      boolean hit) {}

  public record AimSummary(
      List<AimSample> samples,
      int[] grades,
      double meanDistance,
      double distanceDeviation,
      Map<String, int[]> byWeapon,
      Map<String, int[]> byReach) {
    public int central() {
      return grades[0] + grades[1];
    }

    public int peripheral() {
      return grades[2] + grades[3];
    }
  }

  /** Experimental, descriptive only: mean horizontal speed 0.1-0.4 s after knockback. */
  public record JumpEffect(int candidates, double candidateSpeed, int others, double otherSpeed) {}

  public final FightRecord fight;
  public final double duration;
  public final List<Hit> hits;
  public final List<Miss> misses;
  public final int center, edge, high, low;

  /** Opponent shield blocks confirmed by the engine; excluded from the accuracy denominator. */
  public final int shieldBlocks;
  public final List<Blocked> blocked;

  public final boolean contextAvailable;
  public final List<Incoming> incoming;
  public final Map<Long, String> attemptOutcomes;
  public final ReachSummary reach;
  public final AimSummary aim;
  public final JumpEffect jumpEffect;

  /**
   * Seconds covered by combat interactions: each eligible attack, confirmed hit, confirmed shield
   * block and attributed incoming hit keeps combat active for {@link #ACTIVE_WINDOW_SECONDS}.
   */
  public final double combatActiveSeconds;

  /** Monotonic origin of every "seconds since fight start" value in this instance. */
  public final long baseNanos;

  private FightAnalytics(FightRecord f) {
    this.fight = f;
    var stats = f.statistics();
    var events = AttackObservations.canonicalEvents(f.events(), stats);
    var policy = f.policy();
    String opponent = f.opponent();
    long base =
        f.matchEvidence().timelineStartNanos() != null
            ? f.matchEvidence().timelineStartNanos()
            : events.isEmpty() ? 0 : events.getFirst().nanoTime();
    duration = Math.max(f.durationNanos() / 1e9, 0);
    baseNanos = base;
    contextAvailable = f.schemaVersion() >= 3;
    Map<Long, CombatEvent> bySequence = new HashMap<>();
    for (var e : events) bySequence.put(e.sequence(), e);

    List<Hit> hitList = new ArrayList<>();
    Set<Long> hitAttacks = new HashSet<>();
    Map<Long, String> outcomes = new HashMap<>();
    List<Double> interactions = new ArrayList<>();
    var blockList = new ArrayList<Blocked>();
    int c = 0, ed = 0, hi = 0, lo = 0;
    for (var ev : f.evaluations()) {
      var attackEvent = bySequence.get(ev.attackSequence());
      var evidence = bySequence.get(ev.evidenceSequence());
      if (attackEvent == null || attackEvent.attack() == null) continue;
      var a = attackEvent.attack();
      double evidenceTime =
          evidence == null
              ? seconds(attackEvent.nanoTime(), base)
              : seconds(evidence.nanoTime(), base);
      if (ev.shield()) {
        blockList.add(new Blocked(ev.attackSequence(), seconds(attackEvent.nanoTime(), base)));
        outcomes.put(ev.attackSequence(), ev.result());
        interactions.add(evidenceTime);
        continue;
      }
      if (!ev.hit()) continue;
      hitAttacks.add(ev.attackSequence());
      outcomes.put(ev.attackSequence(), "HIT");
      interactions.add(evidenceTime);
      double h = a.rayContact() ? Geometry.faceHorizontal(a.aimX(), a.aimZ()) : -1;
      Long tick = evidence == null ? attackEvent.clientTick() : evidence.clientTick();
      var m = a.measurement();
      var normalized = new Geometry.Vec(a.aimX(), a.aimY(), a.aimZ());
      hitList.add(
          new Hit(
              ev.attackSequence(),
              seconds(attackEvent.nanoTime(), base),
              evidenceTime,
              PulsarReach.comparable(a),
              a.rayContact(),
              h,
              a.rayContact() ? a.aimY() : -1,
              m,
              m == null ? "unknown" : m.item(),
              a.rayContact() ? MeleeAim.face(normalized) : null,
              m != null && a.rayContact()
                  ? MeleeAim.distance(normalized, m.idealRegion(), m.box())
                  : Double.NaN,
              tick));
      if (a.rayContact()) {
        switch (Geometry.placement(a.aimX(), a.aimY(), a.aimZ())) {
          case "Center" -> c++;
          case "Edge" -> ed++;
          case "High" -> hi++;
          default -> lo++;
        }
      }
    }
    center = c;
    edge = ed;
    high = hi;
    low = lo;
    hits = List.copyOf(hitList);
    blocked = List.copyOf(blockList);
    shieldBlocks = blocked.size();

    // ---- attempts without a confirmed result
    List<Miss> missList = new ArrayList<>();
    for (var e : events) {
      double t = seconds(e.nanoTime(), base);
      if (e.attributedTo(opponent)) interactions.add(t);
      if (!AttackObservations.outgoing(e)) continue;
      String classification = stats.attackClassifications.get(e.sequence());
      if (classification != null
          && !classification.equals("HIT")
          && !classification.equals("SHIELD_BLOCK")) outcomes.put(e.sequence(), classification);
      if (classification != null && !classification.equals("EXCLUDED")) interactions.add(t);
      var ctx = e.context();
      boolean empty = AttackObservations.empty(e);
      boolean intoBlock = !empty && ctx != null && Boolean.TRUE.equals(ctx.targetBlocking());
      if (hitAttacks.contains(e.sequence())) continue;
      if (classification != null
          && (classification.equals("EXCLUDED") || classification.equals("SHIELD_BLOCK"))) continue;
      if (classification == null && outcomes.containsKey(e.sequence())) continue;
      var a = e.attack();
      boolean estimatedBlock = intoBlock && Boolean.TRUE.equals(ctx.targetFacing());
      if (classification == null)
        outcomes.put(
            e.sequence(), empty ? "EMPTY" : estimatedBlock ? "ESTIMATED_BLOCK" : "UNCERTAIN");
      missList.add(
          new Miss(
              e.sequence(),
              t,
              empty,
              a != null,
              a == null ? -1 : PulsarReach.comparable(a),
              a != null && a.rayContact(),
              a != null && a.rayContact() ? Geometry.faceHorizontal(a.aimX(), a.aimZ()) : -1,
              a != null && a.rayContact() ? a.aimY() : -1));
    }
    attemptOutcomes = Map.copyOf(outcomes);
    misses = List.copyOf(missList);
    combatActiveSeconds = activeSeconds(interactions, duration);

    incoming = incoming(events, base, opponent, policy.jumpWindowTicks());
    jumpEffect = jumpEffect(incoming);

    var eligibleEvents =
        events.stream()
            .filter(
                e ->
                    e.kind() != Kind.ATTACK
                        || AttackObservations.outgoing(e)
                            && !"EXCLUDED".equals(stats.attackClassifications.get(e.sequence())))
            .toList();
    reach = reach(hits, policy.perfectReachTarget(), policy.perfectReachTolerance());
    aim = aim(eligibleEvents, base, hitAttacks);
  }

  /** Length of the union of [t, t + window] over interaction times, clipped to the fight. */
  static double activeSeconds(List<Double> times, double duration) {
    if (times.isEmpty()) return 0;
    var sorted = new ArrayList<>(times);
    Collections.sort(sorted);
    double total = 0, start = Double.NaN, end = Double.NaN;
    for (double t : sorted) {
      if (!Double.isNaN(end) && t <= end) {
        end = Math.max(end, t + ACTIVE_WINDOW_SECONDS);
        continue;
      }
      if (!Double.isNaN(start)) total += clipped(start, end, duration);
      start = t;
      end = t + ACTIVE_WINDOW_SECONDS;
    }
    return total + clipped(start, end, duration);
  }

  private static double clipped(double start, double end, double duration) {
    double limit = duration > 0 ? duration : end;
    return Math.max(0, Math.min(end, limit) - Math.max(0, start));
  }

  private static List<Incoming> incoming(
      List<CombatEvent> events, long base, String opponent, int window) {
    List<CombatEvent> damage = new ArrayList<>();
    List<CombatEvent> velocityRaw = new ArrayList<>();
    List<CombatEvent> motionRaw = new ArrayList<>();
    List<CombatEvent> jumpsRaw = new ArrayList<>();
    for (var e : events)
      switch (e.kind()) {
        case DAMAGE_IN -> damage.add(e);
        case JUMP -> {
          if (e.clientTick() != null) jumpsRaw.add(e);
        }
        case VELOCITY -> {
          if (e.clientTick() != null && e.context() != null && e.context().vx() != null)
            velocityRaw.add(e);
        }
        case MOTION -> {
          if (e.clientTick() != null) motionRaw.add(e);
        }
        default -> {}
      }

    // Pre-extract primitive arrays once (avoids O(D * (V + M + J)) scans and repeated MOTION
    // string parsing on long fights).
    int vCount = velocityRaw.size();
    long[] vTick = new long[vCount];
    double[] vKb = new double[vCount];
    boolean vMonotonic = true;
    for (int i = 0; i < vCount; i++) {
      var v = velocityRaw.get(i);
      long tk = v.clientTick();
      if (i > 0 && tk < vTick[i - 1]) vMonotonic = false;
      vTick[i] = tk;
      vKb[i] = Math.hypot(v.context().vx(), v.context().vz());
    }

    int mCount = 0;
    long[] mTick = new long[motionRaw.size()];
    double[] mSpeed = new double[motionRaw.size()];
    boolean mMonotonic = true;
    for (var m : motionRaw) {
      double[] vel = parseMotion(m.detail());
      if (vel == null) continue;
      long tk = m.clientTick();
      if (mCount > 0 && tk < mTick[mCount - 1]) mMonotonic = false;
      mTick[mCount] = tk;
      mSpeed[mCount] = Math.hypot(vel[0], vel[1]);
      mCount++;
    }

    int jCount = jumpsRaw.size();
    long[] jTick = new long[jCount];
    long[] jSeq = new long[jCount];
    boolean jMonotonic = true;
    for (int i = 0; i < jCount; i++) {
      var j = jumpsRaw.get(i);
      long tk = j.clientTick();
      long sq = j.sequence();
      if (i > 0 && (tk < jTick[i - 1] || sq < jSeq[i - 1])) jMonotonic = false;
      jTick[i] = tk;
      jSeq[i] = sq;
    }

    boolean dMonotonic = true;
    long prevDTick = Long.MIN_VALUE, prevDSeq = Long.MIN_VALUE;
    Set<Long> damageTicks = new HashSet<>(damage.size() * 2 + 1);
    for (var d : damage) {
      if (d.clientTick() != null) {
        long tk = d.clientTick();
        damageTicks.add(tk);
        if (tk < prevDTick || d.sequence() < prevDSeq) dMonotonic = false;
        prevDTick = tk;
        prevDSeq = d.sequence();
      }
    }

    boolean fastVel = dMonotonic && vMonotonic;
    boolean fastMotion = dMonotonic && mMonotonic;
    boolean fastJumps = dMonotonic && jMonotonic;

    boolean[] vUsed = new boolean[vCount];
    int vStart = 0, mStart = 0, jPtr = 0;
    List<Incoming> out = new ArrayList<>(damage.size());
    for (var d : damage) {
      var ctx = d.context();
      boolean attributed = d.attributedTo(opponent);
      String attribution =
          ctx != null && ctx.attribution() != null
              ? ctx.attribution().name()
              : attributed
                  ? "OPPONENT_LEGACY"
                  : d.actor() == null ? "UNATTRIBUTED" : "OTHER_ENTITY";
      Long tickObj = d.clientTick();
      Double kb = null, after = null;
      if (tickObj != null) {
        long tick = tickObj;
        // Pair each incoming hit with at most one unclaimed VELOCITY packet in [tick - 1, tick + 1].
        // Priority: exact same tick (delta 0), then tick + 1 (post-damage impulse), then tick - 1
        // (packet arrived across a tick boundary before DamageEvent); strongest horizontal impulse
        // breaks ties on the same tick.
        int bestV = -1;
        int bestRank = Integer.MAX_VALUE;
        double bestKb = -1.0;
        if (fastVel) {
          while (vStart < vCount && vTick[vStart] < tick - 1) vStart++;
          for (int k = vStart; k < vCount && vTick[k] <= tick + 1; k++) {
            if (vUsed[k]) continue;
            if (vTick[k] != tick && damageTicks.contains(vTick[k])) continue;
            long diff = vTick[k] - tick;
            int rank = diff == 0 ? 0 : (diff == 1 ? 1 : 2);
            if (rank < bestRank || (rank == bestRank && vKb[k] > bestKb)) {
              bestRank = rank;
              bestKb = vKb[k];
              bestV = k;
            }
          }
        } else {
          for (int k = 0; k < vCount; k++) {
            if (vUsed[k]) continue;
            if (vTick[k] != tick && damageTicks.contains(vTick[k])) continue;
            long diff = vTick[k] - tick;
            if (diff < -1 || diff > 1) continue;
            int rank = diff == 0 ? 0 : (diff == 1 ? 1 : 2);
            if (rank < bestRank || (rank == bestRank && vKb[k] > bestKb)) {
              bestRank = rank;
              bestKb = vKb[k];
              bestV = k;
            }
          }
        }
        if (bestV >= 0) {
          long claimedTick = vTick[bestV];
          for (int k = fastVel ? vStart : 0; k < vCount; k++) {
            if (vTick[k] == claimedTick) vUsed[k] = true;
            else if (fastVel && vTick[k] > claimedTick) break;
          }
          kb = vKb[bestV];
        }

        double sum = 0;
        int n = 0;
        if (fastMotion) {
          while (mStart < mCount && mTick[mStart] < tick + 2) mStart++;
          for (int k = mStart; k < mCount && mTick[k] <= tick + 8; k++) {
            sum += mSpeed[k];
            n++;
          }
        } else {
          for (int k = 0; k < mCount; k++)
            if (mTick[k] >= tick + 2 && mTick[k] <= tick + 8) {
              sum += mSpeed[k];
              n++;
            }
        }
        if (n > 0) after = sum / n;
      }
      String jumpClass;
      Long offset = null;
      if (!attributed) jumpClass = "NOT_APPLICABLE";
      else if (tickObj == null) jumpClass = "UNAVAILABLE";
      else if (ctx != null && Boolean.FALSE.equals(ctx.movementValid())) jumpClass = "EXCLUDED";
      else {
        long tick = tickObj;
        int bestIdx = -1;
        long best = Long.MAX_VALUE;
        if (fastJumps && jCount > 0) {
          while (jPtr + 1 < jCount && jTick[jPtr + 1] <= tick) jPtr++;
          // Check earliest entry with jTick[lo] == jTick[jPtr] (lowest sequence tie-break)
          int lo = jPtr;
          while (lo > 0 && jTick[lo - 1] == jTick[jPtr]) lo--;
          bestIdx = lo;
          best = Math.abs(jTick[lo] - tick);
          if (jPtr + 1 < jCount) {
            int hi = jPtr + 1;
            long dHi = Math.abs(jTick[hi] - tick);
            if (dHi < best || (dHi == best && jSeq[hi] < jSeq[bestIdx])) {
              best = dHi;
              bestIdx = hi;
            }
          }
        } else {
          for (int k = 0; k < jCount; k++) {
            long delta = Math.abs(jTick[k] - tick);
            if (delta < best || (delta == best && bestIdx >= 0 && jSeq[k] < jSeq[bestIdx])) {
              best = delta;
              bestIdx = k;
            }
          }
        }
        if (bestIdx < 0 || best < 0 || best > JumpTiming.LIMIT) jumpClass = "NO_JUMP";
        else {
          offset = jTick[bestIdx] - tick;
          jumpClass =
              offset == 0
                  ? "IDEAL_CANDIDATE"
                  : Math.abs(offset) <= window ? "ATTEMPT_CANDIDATE" : "OUTSIDE_WINDOW";
        }
        // A hit taken in the air cannot be jump-reset until you land. Without a jump near it, it
        // is not judged at all rather than counted as a reset you missed; with one (you were in the
        // air because you had just jumped, or you landed and jumped), it is classified as usual.
        if (ctx != null
            && Boolean.FALSE.equals(ctx.ground())
            && ("NO_JUMP".equals(jumpClass) || "OUTSIDE_WINDOW".equals(jumpClass)))
          jumpClass = "AIRBORNE";
      }
      out.add(
          new Incoming(
              d.sequence(),
              seconds(d.nanoTime(), base),
              tickObj,
              attribution,
              attributed,
              kb,
              ctx == null ? null : ctx.ground(),
              ctx == null ? null : ctx.sprinting(),
              ctx == null ? null : ctx.movementValid(),
              jumpClass,
              offset,
              after));
    }
    return List.copyOf(out);
  }

  /** Horizontal velocity components from a MOTION detail string, or null. */
  static double[] parseMotion(String detail) {
    if (detail == null) return null;
    double vx = Double.NaN, vz = Double.NaN;
    for (String part : detail.split(";")) {
      try {
        if (part.startsWith("vx=")) vx = Double.parseDouble(part.substring(3));
        else if (part.startsWith("vz=")) vz = Double.parseDouble(part.substring(3));
      } catch (NumberFormatException ex) {
        return null;
      }
    }
    return Double.isFinite(vx) && Double.isFinite(vz) ? new double[] {vx, vz} : null;
  }

  private static JumpEffect jumpEffect(List<Incoming> incoming) {
    int nc = 0, no = 0;
    double sc = 0, so = 0;
    for (var in : incoming) {
      if (!in.attributed() || in.speedAfter() == null || in.knockback() == null) continue;
      switch (in.jumpClass()) {
        case "IDEAL_CANDIDATE", "ATTEMPT_CANDIDATE" -> {
          nc++;
          sc += in.speedAfter();
        }
        case "NO_JUMP", "OUTSIDE_WINDOW" -> {
          no++;
          so += in.speedAfter();
        }
        default -> {}
      }
    }
    if (nc < 3 || no < 3) return null;
    return new JumpEffect(nc, sc / nc, no, so / no);
  }

  private static ReachSummary reach(List<Hit> hits, double target, double tolerance) {
    List<Double> values = new ArrayList<>();
    List<String> weapons = new ArrayList<>();
    Map<String, List<Double>> by = new TreeMap<>();
    for (var h : hits) {
      if (!h.rayContact() || !(h.reach() >= 0) || !Double.isFinite(h.reach())) continue;
      values.add(h.reach());
      weapons.add(h.weapon());
      by.computeIfAbsent(h.weapon(), k -> new ArrayList<>()).add(h.reach());
    }
    double[] v = values.stream().mapToDouble(Double::doubleValue).toArray();
    Map<String, WeaponReach> byWeapon = new LinkedHashMap<>();
    for (var entry : by.entrySet()) {
      double[] w = entry.getValue().stream().mapToDouble(Double::doubleValue).toArray();
      byWeapon.put(
          entry.getKey(),
          new WeaponReach(w.length, within(w, target, tolerance), mean(w), sd(w), max(w)));
    }
    double mae = Double.NaN;
    if (v.length > 0) {
      mae = 0;
      for (double x : v) mae += Math.abs(x - target);
      mae /= v.length;
    }
    return new ReachSummary(
        target,
        tolerance,
        v.length,
        within(v, target, tolerance),
        mean(v),
        sd(v),
        max(v),
        mae,
        v,
        weapons.toArray(String[]::new),
        Map.copyOf(byWeapon));
  }

  static boolean inWindow(double value, double target, double tolerance) {
    return Math.abs(value - target) <= tolerance + 1e-9;
  }

  private static int within(double[] v, double target, double tolerance) {
    int n = 0;
    for (double x : v) if (inWindow(x, target, tolerance)) n++;
    return n;
  }

  static double mean(double[] v) {
    if (v.length == 0) return Double.NaN;
    double s = 0;
    for (double x : v) s += x;
    return s / v.length;
  }

  /** Population standard deviation; NaN without samples. */
  static double sd(double[] v) {
    if (v.length == 0) return Double.NaN;
    double m = mean(v), s = 0;
    for (double x : v) s += (x - m) * (x - m);
    return Math.sqrt(s / v.length);
  }

  static double max(double[] v) {
    double m = Double.NaN;
    for (double x : v) m = Double.isNaN(m) ? x : Math.max(m, x);
    return m;
  }

  public static String reachBand(double reach) {
    return !(reach >= 0)
        ? "unknown"
        : reach < 2.5 ? "< 2.5 m" : reach < 3 ? "2.5-3.0 m" : ">= 3.0 m";
  }

  private static AimSummary aim(List<CombatEvent> events, long base, Set<Long> hitAttacks) {
    List<AimSample> samples = new ArrayList<>();
    int[] grades = new int[4];
    Map<String, int[]> byWeapon = new TreeMap<>(), byReach = new TreeMap<>();
    List<Double> distances = new ArrayList<>();
    for (var e : events) {
      if (e.kind() != Kind.ATTACK || e.attack() == null || !e.attack().rayContact()) continue;
      var a = e.attack();
      var m = a.measurement();
      boolean hit = hitAttacks.contains(e.sequence());
      var n = new Geometry.Vec(a.aimX(), a.aimY(), a.aimZ());
      String grade = m == null || m.aimQuality() == null ? "UNAVAILABLE" : m.aimQuality().name();
      double dist = m == null ? Double.NaN : MeleeAim.distance(n, m.idealRegion(), m.box());
      String weapon = m == null ? "unknown" : m.item();
      String band = reachBand(PulsarReach.comparable(a));
      samples.add(
          new AimSample(
              e.sequence(),
              seconds(e.nanoTime(), base),
              weapon,
              MeleeAim.face(n),
              a.aimX(),
              a.aimY(),
              a.aimZ(),
              Geometry.faceHorizontal(a.aimX(), a.aimZ()),
              a.aimY(),
              grade,
              dist,
              band,
              hit));
      if (!hit || m == null || m.aimQuality() == null || m.aimQuality().ordinal() >= 4) continue;
      int g = m.aimQuality().ordinal();
      grades[g]++;
      byWeapon.computeIfAbsent(weapon, k -> new int[4])[g]++;
      byReach.computeIfAbsent(band, k -> new int[4])[g]++;
      if (Double.isFinite(dist)) distances.add(dist);
    }
    double[] d = distances.stream().mapToDouble(Double::doubleValue).toArray();
    return new AimSummary(List.copyOf(samples), grades, mean(d), sd(d), byWeapon, byReach);
  }

  /** Seconds since fight start for a monotonic observation time. */
  public double time(long nanos) {
    return (nanos - baseNanos) / 1e9;
  }

  public static FightAnalytics of(FightRecord fight) {
    return new FightAnalytics(fight);
  }

  private static double seconds(long nanos, long base) {
    return (nanos - base) / 1e9;
  }

  /** Accuracy with confirmed shield blocks removed from the denominator. */
  public double accuracy() {
    int denominator = hits.size() + misses.size();
    return denominator == 0 ? Double.NaN : 100.0 * hits.size() / denominator;
  }
}
