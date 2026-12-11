package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.analytics.FightAnalytics;
import dev.phenomena.combat.events.CombatEvent;
import dev.phenomena.combat.events.CombatEvent.*;
import dev.phenomena.combat.events.Confidence;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.metrics.Statistics;
import dev.phenomena.config.Config;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Verifies the Pulsar accuracy pass: unclaimed {@code [tick - 1, tick + 1]} knockback pairing and
 * jump-reset classification of incoming hits in {@link FightAnalytics}.
 */
class PulsarAccuracyPassTest {
  @Test
  void knockbackPairsAcrossTickMinusOneToPlusOneWithoutDoubleClaiming() {
    long sec = 1_000_000_000L;
    var events = new ArrayList<CombatEvent>();
    long seq = 0;

    // Hit 1 at tick 40: VELOCITY arrived 1 tick earlier on tick 39 (packet order across tick boundary).
    events.add(
        new CombatEvent(
            ++seq,
            (long) (1.95 * sec),
            Kind.VELOCITY,
            "local",
            null,
            Confidence.OBSERVED,
            null,
            "kb-early",
            39L,
            Context.velocity(0.30, 0.35, 0.40, true)));
    events.add(
        new CombatEvent(
            ++seq,
            2 * sec,
            Kind.DAMAGE_IN,
            "opp",
            "local",
            Confidence.CONFIRMED,
            null,
            "hit1",
            40L,
            Context.incoming(Attribution.OPPONENT_DIRECT, "player", true, true, false, true)));

    // Hit 2 at tick 41 (adjacent tick): has NO own velocity packet — must NOT steal tick 39 or tick 42 if tick 42 belongs to Hit 3,
    // wait: if Hit 2 has a small tick-41 velocity and a stronger tick-41 impulse, strongest wins!
    events.add(
        new CombatEvent(
            ++seq,
            (long) (2.05 * sec),
            Kind.DAMAGE_IN,
            "opp",
            "local",
            Confidence.CONFIRMED,
            null,
            "hit2",
            41L,
            Context.incoming(Attribution.OPPONENT_DIRECT, "player", true, true, false, true)));
    events.add(
        new CombatEvent(
            ++seq,
            (long) (2.055 * sec),
            Kind.VELOCITY,
            "local",
            null,
            Confidence.OBSERVED,
            null,
            "small-sync",
            41L,
            Context.velocity(0.05, 0.0, 0.0, true)));
    events.add(
        new CombatEvent(
            ++seq,
            (long) (2.06 * sec),
            Kind.VELOCITY,
            "local",
            null,
            Confidence.OBSERVED,
            null,
            "real-kb",
            41L,
            Context.velocity(0.60, 0.35, 0.0, true)));

    // Hit 3 at tick 42: no remaining velocity packet -> knockback must stay null (cannot reuse tick 41's!).
    events.add(
        new CombatEvent(
            ++seq,
            (long) (2.10 * sec),
            Kind.DAMAGE_IN,
            "opp",
            "local",
            Confidence.CONFIRMED,
            null,
            "hit3",
            42L,
            Context.incoming(Attribution.OPPONENT_DIRECT, "player", true, true, false, true)));

    var fight =
        new FightRecord(
            FightRecord.SCHEMA,
            "kb-test",
            1000L,
            5000L,
            4 * sec,
            "opp",
            FightRecord.Outcome.UNKNOWN,
            "test",
            new Statistics(),
            events,
            FightRecord.Policy.of(new Config()),
            List.of());
    var a = FightAnalytics.of(fight);
    assertEquals(3, a.incoming.size());
    assertEquals(0.50, a.incoming.get(0).knockback(), 1e-6, "tick - 1 velocity must pair with hit 1");
    assertEquals(0.60, a.incoming.get(1).knockback(), 1e-6, "strongest impulse on same tick must win");
    assertNull(a.incoming.get(2).knockback(), "hit 3 must not claim tick 41 velocity already used or weak sync");
  }

  @Test
  void hitsTakenInTheAirWithoutAJumpAreNotJudged() {
    var s = new Sim("unconfigured.test");
    s.hit(.2);
    s.incomingAir(1.0); // knocked into the air, no jump anywhere near: not judged
    s.jump(1.9).incomingAir(2.0); // in the air because of a jump two ticks earlier: an attempt
    s.incomingAir(3.0).jump(3.1); // landed and jumped two ticks later: an attempt
    s.incoming(5.5); // on the ground, no jump: a missed reset as before
    var hits =
        FightAnalytics.of(s.finish(6.5)).incoming.stream()
            .filter(FightAnalytics.Incoming::attributed)
            .toList();
    assertEquals(
        List.of("AIRBORNE", "ATTEMPT_CANDIDATE", "ATTEMPT_CANDIDATE", "NO_JUMP"),
        hits.stream().map(FightAnalytics.Incoming::jumpClass).toList());
  }

  @Test
  void jumpResetClassesAndEarlyOffset() {
    var s = new Sim("unconfigured.test");
    s.hit(.2);
    // 2 ideal same-tick resets with reduced post-hit speed (0.18), 1 early (-2t) with reduced speed (0.20),
    // and 2 no-jump hits with higher post-hit speed (0.40).
    s.incoming(1.0).velocity(1.01, .45, 0).jump(1.02).motion(1.15, .18, 0);
    s.incoming(2.0).velocity(2.01, .45, 0).jump(2.02).motion(2.15, .18, 0);
    s.jump(2.90).incoming(3.0).velocity(3.01, .45, 0).motion(3.15, .20, 0);
    s.incoming(4.0).velocity(4.01, .45, 0).motion(4.15, .40, 0);
    s.incoming(5.0).velocity(5.01, .45, 0).motion(5.15, .40, 0);

    var f = s.finish(6.5);
    var a = FightAnalytics.of(f);
    var hits = a.incoming.stream().filter(FightAnalytics.Incoming::attributed).toList();
    assertEquals(5, hits.size());
    assertEquals(2, hits.stream().filter(i -> i.jumpClass().equals("IDEAL_CANDIDATE")).count());
    assertEquals(1, hits.stream().filter(i -> i.jumpClass().equals("ATTEMPT_CANDIDATE")).count());
    assertEquals(2, hits.stream().filter(i -> i.jumpClass().equals("NO_JUMP")).count());
    assertEquals(-2L, hits.get(2).jumpOffsetTicks(), "the early jump is two ticks before");
    assertEquals(3, f.statistics().jumpCandidates);
    assertEquals(.45, hits.get(0).knockback(), 1e-9);
    assertEquals(.18, hits.get(0).speedAfter(), 1e-9);
    assertNull(a.jumpEffect, "two no-jump hits are too few for the experimental comparison");
  }
}
