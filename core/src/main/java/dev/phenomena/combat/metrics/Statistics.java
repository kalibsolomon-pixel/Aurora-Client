package dev.phenomena.combat.metrics;

import com.aurora.client.pulsar.PulsarReach;

import dev.phenomena.combat.events.CombatEvent.Attack;

/**
 * Frozen per-recording counters for accuracy, reach, jump resets, critical hits and combos.
 * Recordings written before 2026-12-06 also stored combo, timing, critical-hit and health counters
 * under other names and rules; readers ignore them.
 */
public final class Statistics {
  private static final com.google.gson.Gson SUMMARY_JSON =
      new com.google.gson.GsonBuilder()
          .addSerializationExclusionStrategy(
              new com.google.gson.ExclusionStrategy() {
                public boolean shouldSkipClass(Class<?> c) {
                  return false;
                }

                public boolean shouldSkipField(com.google.gson.FieldAttributes f) {
                  return f.getDeclaringClass() == Statistics.class
                      && java.util.Set.of(
                              "attackCanonicalIds", "attackSamples", "attackClassifications")
                          .contains(f.getName());
                }
              })
          .create();

  /** Timeline metadata belongs in the lazy-loaded full recording, never every history summary. */
  public Statistics summaryCopy() {
    return dev.phenomena.recording.storage.AtomicJson.GSON.fromJson(
        SUMMARY_JSON.toJson(this), Statistics.class);
  }

  /** Additive frozen 0.1.6 measurement metadata; absent on historical recordings. */
  public int measurementVersion,
      totalInputs,
      uniqueAttacks,
      deduplicatedAttacks,
      excludedSwings,
      eligibleMisses,
      uncertainShield;

  public java.util.Map<Long, Long> attackCanonicalIds = new java.util.LinkedHashMap<>();
  public java.util.Map<Long, Long> attackSamples = new java.util.LinkedHashMap<>();
  public java.util.Map<Long, String> attackClassifications = new java.util.LinkedHashMap<>();

  public int attempts, hits, emptyMisses, uncertain, contacts, jumpCandidates, incoming;

  /**
   * Schema 3 counters. {@code incoming} counts only server-attributed opponent hits; damage without
   * a cause entity and damage from third parties are counted separately and never treated as
   * retaliation.
   */
  public int unattributedIncoming, thirdPartyIncoming;

  public int shieldBlocks, estimatedShieldBlocks;
  public double reachSum, maxReach;
  public int reachCount;

  /**
   * Confirmed hits the server showed as critical, combos (runs of two or more of your confirmed hits
   * the opponent did not answer) and the longest run. Null on recordings made without them, which
   * show as unavailable rather than zero.
   */
  public Integer crits, combos, bestCombo;

  /** Starts counting critical hits and combos for a new recording. */
  public void countCritsAndCombos() {
    crits = combos = bestCombo = 0;
  }

  public void attempt(Attack a) {
    attempt(a, a == null);
  }

  public void attempt(Attack a, boolean empty) {
    attempts++;
    if (empty) emptyMisses++;
    else uncertain++;
    if (a != null && a.rayContact()) contacts++;
  }

  /** A confirmed hit; its comparable reach joins the reach totals. */
  public void hit(Attack a) {
    if (measurementVersion == 0) {
      hits++;
      uncertain--;
    }
    double reach = PulsarReach.comparable(a);
    if (reach >= 0) {
      reachSum += reach;
      reachCount++;
      maxReach = Math.max(maxReach, reach);
    }
  }

  /**
   * Hit accuracy denominator: every attempt except attacks confirmed as shield blocks. A blocked
   * attack connected with the opponent's shield; it is neither a hit nor a miss.
   */
  public int accuracyDenominator() {
    return Math.max(0, attempts - shieldBlocks);
  }

  public double accuracy() {
    int d = accuracyDenominator();
    return d == 0 ? 0 : 100.0 * hits / d;
  }

  /** A confirmed shield block consumes an attempt that would otherwise stay uncertain. */
  public void blocked() {
    if (measurementVersion == 0) {
      shieldBlocks++;
      uncertain--;
    }
  }

  public double averageReach() {
    return reachCount == 0 ? 0 : reachSum / reachCount;
  }

  public Statistics copy() {
    return dev.phenomena.recording.storage.AtomicJson.GSON.fromJson(
        dev.phenomena.recording.storage.AtomicJson.GSON.toJson(this), Statistics.class);
  }

  /** Session totals sum the observations of independent exchanges. */
  public void add(Statistics s) {
    measurementVersion = Math.max(measurementVersion, s.measurementVersion);
    totalInputs += s.totalInputs;
    uniqueAttacks += s.uniqueAttacks;
    deduplicatedAttacks += s.deduplicatedAttacks;
    excludedSwings += s.excludedSwings;
    eligibleMisses += s.eligibleMisses;
    uncertainShield += s.uncertainShield;
    attackCanonicalIds.putAll(s.attackCanonicalIds);
    attackSamples.putAll(s.attackSamples);
    attackClassifications.putAll(s.attackClassifications);
    attempts += s.attempts;
    hits += s.hits;
    emptyMisses += s.emptyMisses;
    uncertain += s.uncertain;
    contacts += s.contacts;
    jumpCandidates += s.jumpCandidates;
    incoming += s.incoming;
    unattributedIncoming += s.unattributedIncoming;
    thirdPartyIncoming += s.thirdPartyIncoming;
    shieldBlocks += s.shieldBlocks;
    estimatedShieldBlocks += s.estimatedShieldBlocks;
    reachSum += s.reachSum;
    reachCount += s.reachCount;
    maxReach = Math.max(maxReach, s.maxReach);
    if (s.crits != null) {
      if (crits == null) countCritsAndCombos();
      crits += s.crits;
      combos += s.combos == null ? 0 : s.combos;
      bestCombo = Math.max(bestCombo, s.bestCombo == null ? 0 : s.bestCombo);
    }
  }
}
