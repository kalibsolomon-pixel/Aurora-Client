package dev.phenomena.combat.fights;

import dev.phenomena.combat.events.*;
import dev.phenomena.combat.metrics.Statistics;
import dev.phenomena.config.Config;
import java.util.List;

public record FightRecord(
    int schemaVersion,
    String id,
    long startEpochMillis,
    long endEpochMillis,
    long durationNanos,
    String opponent,
    Outcome outcome,
    String reason,
    Statistics statistics,
    List<CombatEvent> events,
    Policy policy,
    List<Evaluation> evaluations,
    String opponentLabel,
    MatchEvidence matchEvidence,
    Resolution resolution,
    SessionInfo session) {
  /**
   * Schema 5 freezes canonical attack classifications and combat intervals in Statistics. Readers
   * retain schemas 1–4 with their original counts and outcomes.
   */
  public static final int SCHEMA = 5;

  /** Compatibility constructor for ordinary duels and historical callers. */
  public FightRecord(
      int schemaVersion,
      String id,
      long startEpochMillis,
      long endEpochMillis,
      long durationNanos,
      String opponent,
      Outcome outcome,
      String reason,
      Statistics statistics,
      List<CombatEvent> events,
      Policy policy,
      List<Evaluation> evaluations,
      String opponentLabel,
      MatchEvidence matchEvidence,
      Resolution resolution) {
    this(
        schemaVersion,
        id,
        startEpochMillis,
        endEpochMillis,
        durationNanos,
        opponent,
        outcome,
        reason,
        statistics,
        events,
        policy,
        evaluations,
        opponentLabel,
        matchEvidence,
        resolution,
        null);
  }

  public boolean manual() {
    return session != null;
  }

  public FightRecord(
      int schemaVersion,
      String id,
      long startEpochMillis,
      long endEpochMillis,
      long durationNanos,
      String opponent,
      Outcome outcome,
      String reason,
      Statistics statistics,
      List<CombatEvent> events,
      Policy policy,
      List<Evaluation> evaluations,
      String opponentLabel,
      MatchEvidence matchEvidence) {
    this(
        schemaVersion,
        id,
        startEpochMillis,
        endEpochMillis,
        durationNanos,
        opponent,
        outcome,
        reason,
        statistics,
        events,
        policy,
        evaluations,
        opponentLabel,
        matchEvidence,
        null);
  }

  public FightRecord(
      int schemaVersion,
      String id,
      long startEpochMillis,
      long endEpochMillis,
      long durationNanos,
      String opponent,
      Outcome outcome,
      String reason,
      Statistics statistics,
      List<CombatEvent> events,
      Policy policy,
      List<Evaluation> evaluations,
      String opponentLabel) {
    this(
        schemaVersion,
        id,
        startEpochMillis,
        endEpochMillis,
        durationNanos,
        opponent,
        outcome,
        reason,
        statistics,
        events,
        policy,
        evaluations,
        opponentLabel,
        MatchEvidence.unavailable());
  }

  public enum Outcome {
    WIN,
    LOSS,
    DRAW,
    INTERRUPTED,
    UNKNOWN
  }

  /**
   * Frozen measurement policy of one recording. Recordings before 0.1.6 stored only correlation and
   * since-retired combo/timing thresholds; their reach target and jump window take the defaults.
   */
  public record Policy(
      double correlationMillis,
      double perfectReachTarget,
      double perfectReachTolerance,
      int jumpWindowTicks) {
    public Policy {
      if (perfectReachTarget <= 0) {
        perfectReachTarget = 3;
        perfectReachTolerance = .06;
        jumpWindowTicks = 4;
      }
    }

    public static Policy of(Config c) {
      return new Policy(
          c.correlationMillis, c.perfectReachTarget, c.perfectReachTolerance, c.jumpWindowTicks);
    }
  }

  /**
   * Frozen correlation of one attack with server evidence. {@code result} is null or HIT for a
   * confirmed hit (all recordings before 0.1.3), SHIELD_BLOCK when the opponent's shield block was
   * confirmed, and SHIELD_DISABLE when the block also disabled the shield.
   */
  public record Evaluation(
      long attackSequence, long evidenceSequence, Confidence confidence, String result) {
    public static final String HIT = "HIT",
        SHIELD_BLOCK = "SHIELD_BLOCK",
        SHIELD_DISABLE = "SHIELD_DISABLE";

    public boolean hit() {
      return result == null || HIT.equals(result);
    }

    public boolean shield() {
      return SHIELD_BLOCK.equals(result) || SHIELD_DISABLE.equals(result);
    }
  }

  public FightRecord(
      int schemaVersion,
      String id,
      long startEpochMillis,
      long endEpochMillis,
      long durationNanos,
      String opponent,
      Outcome outcome,
      String reason,
      Statistics statistics,
      List<CombatEvent> events) {
    this(
        schemaVersion,
        id,
        startEpochMillis,
        endEpochMillis,
        durationNanos,
        opponent,
        outcome,
        reason,
        statistics,
        events,
        Policy.of(new Config()),
        List.of(),
        null);
  }

  public FightRecord(
      int schemaVersion,
      String id,
      long startEpochMillis,
      long endEpochMillis,
      long durationNanos,
      String opponent,
      Outcome outcome,
      String reason,
      Statistics statistics,
      List<CombatEvent> events,
      Policy policy,
      List<Evaluation> evaluations) {
    this(
        schemaVersion,
        id,
        startEpochMillis,
        endEpochMillis,
        durationNanos,
        opponent,
        outcome,
        reason,
        statistics,
        events,
        policy,
        evaluations,
        null);
  }

  /** Timeline-free copy kept in bounded memory; the full record loads on demand. */
  public boolean hasTimeline() {
    return !events.isEmpty();
  }

  public FightRecord summaryOnly() {
    return new FightRecord(
        schemaVersion,
        id,
        startEpochMillis,
        endEpochMillis,
        durationNanos,
        opponent,
        outcome,
        reason,
        statistics.summaryCopy(),
        List.of(),
        policy,
        List.of(),
        opponentLabel,
        matchEvidence,
        resolution,
        session == null
            ? null
            : new SessionInfo(
                session.startTick(),
                session.endTick(),
                session.world(),
                session.termination(),
                session.participants(),
                session.exchanges().stream().map(FightRecord::summaryOnly).toList(),
                session.announcements(),
                session.manualStartEpochMillis(),
                session.manualStartTick()));
  }

  /**
   * This record with your result applied, or with the recording's own result restored when {@code
   * outcome} is null. The stored file is unchanged; the original resolution travels inside.
   */
  public FightRecord corrected(Outcome outcome) {
    var own = resolution.original();
    var r = outcome == null ? own : Resolution.corrected(outcome, own);
    return new FightRecord(
        schemaVersion,
        id,
        startEpochMillis,
        endEpochMillis,
        durationNanos,
        opponent,
        r.outcome(),
        reason,
        statistics,
        events,
        policy,
        evaluations,
        opponentLabel,
        matchEvidence,
        r,
        session);
  }

  public FightRecord {
    events = List.copyOf(events);
    if (policy == null) policy = Policy.of(new Config());
    evaluations = evaluations == null ? List.of() : List.copyOf(evaluations);
    if (matchEvidence == null) matchEvidence = MatchEvidence.unavailable();
    if (outcome == null) outcome = Outcome.UNKNOWN;
    // Older recordings derive a read-only classification; stored files are never rewritten.
    if (resolution == null) resolution = Resolution.derive(outcome, matchEvidence, reason);
  }
}
