package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.analytics.Aggregate;
import dev.phenomena.analytics.FightAnalytics;
import dev.phenomena.combat.events.CombatEvent.Attribution;
import dev.phenomena.combat.events.CombatEvent;
import dev.phenomena.combat.events.CombatEvent.Kind;
import dev.phenomena.combat.quality.JumpResets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class JumpTimingTest {
  @Test void liveAndSavedCountsIncludePreFightJumpsAndBothEventOrders() {
    var s = new Sim("unconfigured.test");
    s.jump(.9).hit(1).incoming(1.05).incoming(1.1);
    assertEquals(1, s.engine.stats().jumpCandidates);
    s.incoming(2).jump(2.1).jump(2.15);
    assertEquals(3, s.engine.stats().jumpCandidates);
    s.incoming(3, Sim.C, Attribution.OTHER_ENTITY, true).jump(3.05);
    assertEquals(3, s.engine.stats().jumpCandidates);
    assertEquals(3, s.finish(4).statistics().jumpCandidates);
  }

  @Test void indexedSummaryAgreesWithDetailedPairingAcrossTickResetsAndDuplicates() {
    Random random = new Random(135);
    for (int window : new int[] {0, 1, 4, 10, 20}) {
      List<CombatEvent> events = new ArrayList<>();
      Kind[] kinds = {Kind.JUMP, Kind.DAMAGE_IN, Kind.JUMP_INPUT};
      for (int i = 0; i < 600; i++) {
        var e = MeasurementCorrectionsTest.event(i, random.nextInt(3000), kinds[random.nextInt(kinds.length)]);
        events.add(e);
        if (i % 9 == 0) events.add(e);
      }
      int expected = (int) JumpResets.analyze(events, window, "target").stream()
          .filter(j -> j.grade() == JumpResets.Grade.IDEAL_CANDIDATE
              || j.grade() == JumpResets.Grade.ATTEMPT_CANDIDATE).count();
      assertEquals(expected, JumpResets.countCandidates(events, window, "target"));
      assertEquals(0, JumpResets.countCandidates(events, window, "other"));
    }
  }

  @Test void sameOffsetCanFallOnEitherSideOfTheSavedWindow() {
    var wide = new Sim("unconfigured.test");
    wide.config.jumpWindowTicks = 4;
    var older = wide.hit(.5).incoming(1).jump(1.15).finish(2);
    var narrow = new Sim("unconfigured.test");
    narrow.config.jumpWindowTicks = 1;
    var recent = narrow.hit(.5).incoming(1).jump(1.15).finish(2);
    var newest = new Sim("unconfigured.test").hit(.5).finish(2);
    var data = new Aggregate(List.of(newest, recent, older), FightAnalytics::of).jumps;
    assertTrue(data.mixed());
    assertEquals(-1, data.window());
    assertEquals(2, data.count(3));
    assertEquals(1, data.candidates(3));
    assertEquals(1, data.nearby());
    assertEquals(1, data.outside());
    assertEquals(2, data.peak());
    assertEquals(recent.id(), data.latest().fight.id());
  }

  @Test void retainsTheFullRangeAndIgnoresUnjudgedAirborneOffsets() {
    var fight = new Sim("unconfigured.test").hit(.25).jump(.5).incoming(1.5).incoming(3).jump(4)
        .incomingAir(4.5).incoming(6).jump(6.01).incoming(7.5).finish(8);
    var data = new Aggregate(List.of(fight), FightAnalytics::of).jumps;
    assertEquals(1, data.count(-20));
    assertEquals(1, data.count(20));
    assertEquals(1, data.candidates(0));
    assertEquals(1, data.same());
    assertEquals(1, data.absent());
    assertEquals(1, data.airborne());
    assertEquals(0, data.count(-10));
    assertEquals(4, data.judged());
    assertEquals(5, data.attributed());
  }

  @Test void noJumpAndExcludedHitsDoNotProduceFakeOffsets() {
    var fight = new Sim("unconfigured.test").hit(.5).incoming(1)
        .incoming(2, Sim.B, Attribution.OPPONENT_DIRECT, false)
        .incoming(3, Sim.C, Attribution.OTHER_ENTITY, true).finish(4);
    var data = new Aggregate(List.of(fight), FightAnalytics::of).jumps;
    assertEquals(1, data.absent());
    assertEquals(1, data.unattributed());
    assertEquals(1, data.excluded());
    assertEquals(0, data.peak());
    assertEquals(0, data.count(0));
    assertFalse(data.mixed());
  }
}
