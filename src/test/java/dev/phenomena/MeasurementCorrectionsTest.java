package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.combat.events.*;
import dev.phenomena.combat.events.CombatEvent.*;
import dev.phenomena.combat.metrics.Geometry.*;
import dev.phenomena.combat.quality.*;
import dev.phenomena.combat.tracking.CombatEngine;
import dev.phenomena.config.Config;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

class MeasurementCorrectionsTest {
  static CombatEvent event(long seq, long tick, Kind kind) {
    return new CombatEvent(
        seq,
        seq * 1_000_000,
        kind,
        kind == Kind.DAMAGE_IN ? "target" : "local",
        null,
        Confidence.OBSERVED,
        null,
        "actual jump",
        tick);
  }

  @ParameterizedTest
  @CsvSource({
    "-5,OUTSIDE_WINDOW",
    "-4,ATTEMPT_CANDIDATE",
    "-1,ATTEMPT_CANDIDATE",
    "0,IDEAL_CANDIDATE",
    "1,ATTEMPT_CANDIDATE",
    "4,ATTEMPT_CANDIDATE",
    "5,OUTSIDE_WINDOW"
  })
  void signedJumpTickBoundaries(long delta, JumpResets.Grade grade) {
    var sample =
        JumpResets.analyze(
                List.of(event(1, 20, Kind.DAMAGE_IN), event(2, 20 + delta, Kind.JUMP)), 4)
            .getFirst();
    assertEquals(delta, sample.offsetTicks());
    assertEquals(grade, sample.grade());
  }

  @Test
  void sameTickBothEventOrdersAndDuplicateJump() {
    var j = event(1, 20, Kind.JUMP);
    var d = event(2, 20, Kind.DAMAGE_IN);
    assertEquals(
        JumpResets.Grade.IDEAL_CANDIDATE,
        JumpResets.analyze(List.of(j, d, j), 4).getFirst().grade());
    assertEquals(1, JumpResets.analyze(List.of(j, d, j), 4).size());
    assertEquals(
        JumpResets.Grade.IDEAL_CANDIDATE, JumpResets.analyze(List.of(d, j), 4).getFirst().grade());
  }

  @Test
  void preventedJumpInputIsNotActualJump() {
    assertTrue(
        JumpResets.analyze(List.of(event(1, 10, Kind.DAMAGE_IN), event(2, 10, Kind.JUMP_INPUT)), 4)
            .isEmpty());
  }

  @Test
  void historicalJumpWithoutTicksIsUnavailable() {
    var old = new CombatEvent(1, 1, Kind.JUMP, "local", null, Confidence.OBSERVED, null, "");
    assertEquals(
        JumpResets.Grade.UNAVAILABLE,
        JumpResets.analyze(List.of(old, event(2, 20, Kind.DAMAGE_IN)), 4).getFirst().grade());
  }

  @Test
  void tickDistanceWinsOverWallClockDistance() {
    var jump =
        new CombatEvent(
            3,
            300_000_000,
            Kind.JUMP,
            "local",
            null,
            Confidence.OBSERVED,
            null,
            "actual jump",
            20L);
    var closeTick =
        new CombatEvent(
            1, 1, Kind.DAMAGE_IN, "target", "local", Confidence.CONFIRMED, null, "", 20L);
    var closeTime =
        new CombatEvent(
            2, 299_000_000, Kind.DAMAGE_IN, "target", "local", Confidence.CONFIRMED, null, "", 18L);
    assertEquals(
        1L, JumpResets.analyze(List.of(closeTick, closeTime, jump), 4).getFirst().damageSequence());
    var stalled =
        new CombatEvent(
            4,
            3_000_000_000L,
            Kind.JUMP,
            "local",
            null,
            Confidence.OBSERVED,
            null,
            "actual jump",
            20L);
    assertEquals(
        JumpResets.Grade.IDEAL_CANDIDATE,
        JumpResets.analyze(List.of(closeTick, stalled), 4).getFirst().grade());
  }

  @Test
  void duplicateDamageObservationCannotConsumeTwoSameTickAttempts() {
    var e = new CombatEngine(new Config(), f -> {});
    e.keepUnexchanged = true;
    var a = new Attack(3, .5, .5, 0, true);
    e.accept(new CombatEvent(1, 1, Kind.ATTACK, "local", "target", Confidence.OBSERVED, a, "", 1L));
    e.accept(new CombatEvent(2, 2, Kind.ATTACK, "local", "target", Confidence.OBSERVED, a, "", 1L));
    e.accept(
        new CombatEvent(
            3,
            3,
            Kind.HURT,
            "local",
            "target",
            Confidence.CONFIRMED,
            null,
            "local-melee-source",
            1L));
    e.accept(
        new CombatEvent(
            4,
            4,
            Kind.HURT,
            "local",
            "target",
            Confidence.CONFIRMED,
            null,
            "local-melee-source",
            1L));
    assertEquals(1, e.stats().hits);
    assertEquals(0, e.stats().uncertain);
    assertEquals(1, e.stats().uniqueAttacks);
    assertEquals(1, e.stats().deduplicatedAttacks);
  }

  @Test
  void preCombatEarlyJumpCorrelatesToIncoming() {
    var e = new CombatEngine(new Config(), f -> {});
    e.keepUnexchanged = true;
    e.accept(
        new CombatEvent(
            1, 1, Kind.JUMP, "local", null, Confidence.OBSERVED, null, "actual jump", 10L));
    e.accept(
        new CombatEvent(
            2, 50_000_000, Kind.DAMAGE_IN, "target", "local", Confidence.CONFIRMED, null, "", 11L));
    assertEquals(1, e.stats().jumpCandidates);
  }

  @ParameterizedTest
  @CsvSource({"2.94,true", "3.0,true", "3.06,true", "2.939,false", "3.061,false"})
  void reachWindowIsInclusive(double distance, boolean eligible) {
    var f = new Fixtures().hit(0, new Attack(distance, .5, .5, 0, true)).finish(1);
    var reach = dev.phenomena.analytics.FightAnalytics.of(f).reach;
    assertEquals(1, reach.eligible());
    assertEquals(eligible ? 1 : 0, reach.within());
  }

  @Test
  void nearestBoxFallbackAndInvalidReachAreNotEligible() {
    var f =
        new Fixtures()
            .hit(0, new Attack(3, 0, 0, 0, false))
            .hit(1, new Attack(Double.NaN, 0, 0, 0, true))
            .finish(2);
    var reach = dev.phenomena.analytics.FightAnalytics.of(f).reach;
    assertEquals(2, f.statistics().hits);
    assertEquals(0, reach.eligible());
    assertEquals(0, reach.within());
  }

  @Test
  void onlyUniqueConfirmedMeleeCountsAsHit() {
    var e = new CombatEngine(new Config(), f -> {});
    e.keepUnexchanged = true;
    var a = new Attack(3, .5, .5, 0, true);
    e.accept(new CombatEvent(1, 1, Kind.ATTACK, "local", "target", Confidence.OBSERVED, a, ""));
    assertEquals(0, e.stats().hits);
    e.accept(
        new CombatEvent(
            2, 2, Kind.HURT, "other", "target", Confidence.CONFIRMED, null, "local-melee-source"));
    assertEquals(0, e.stats().hits);
    e.accept(
        new CombatEvent(
            3, 3, Kind.HURT, "local", "target", Confidence.CONFIRMED, null, "local-melee-source"));
    e.accept(
        new CombatEvent(
            4, 4, Kind.HURT, "local", "target", Confidence.CONFIRMED, null, "local-melee-source"));
    assertEquals(1, e.stats().hits);
    assertEquals(1, e.stats().reachCount);
  }

  final Box box = new Box(0, 0, 0, .6, 1.8, .6);

  @Test
  void idealRegionFollowsElevationRatherThanOpponentEyes() {
    var level = MeleeAim.region(new Vec(.3, 1.6, -2), box, 3);
    var low = MeleeAim.region(new Vec(.3, .3, -2), box, 3);
    assertTrue(level.ideal().y() > low.ideal().y());
    assertEquals(0, level.ideal().z());
    var above = MeleeAim.region(new Vec(.3, 3, .3), box, 3);
    assertEquals(1, above.ideal().y());
    assertEquals(MeleeAim.Grade.IDEAL, MeleeAim.classify(above.ideal(), above, box, true));
  }

  @Test
  void unreachableOrOccludedRayIsPoorAndCoordinatesStayRaw() {
    var region = MeleeAim.region(new Vec(.3, 1, -4), box, 3);
    assertFalse(region.reachable());
    assertEquals(MeleeAim.Grade.POOR, MeleeAim.classify(new Vec(.5, .5, 0), region, box, true));
    region = MeleeAim.region(new Vec(.3, 1, -2), box, 3);
    assertEquals(MeleeAim.Grade.POOR, MeleeAim.classify(region.ideal(), region, box, false));
    assertEquals(new Vec(.5, .5, 0), box.normalize(new Vec(.3, .9, 0)));
  }

  @Test
  void poseAndSizeChangeRegionGeometry() {
    var standing = MeleeAim.region(new Vec(.3, 1.6, -2), box, 3);
    var crawling = MeleeAim.region(new Vec(.3, 1.6, -2), new Box(0, 0, 0, .6, .6, .6), 3);
    assertNotEquals(standing.ideal().y(), crawling.ideal().y());
    assertEquals(MeleeAim.Grade.IDEAL, MeleeAim.classify(standing.ideal(), standing, box, true));
    var good = new Vec(.5, standing.ideal().y() - .1, 0);
    assertEquals(MeleeAim.Grade.GOOD, MeleeAim.classify(good, standing, box, true));
  }
}
