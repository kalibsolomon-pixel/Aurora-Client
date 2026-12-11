package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.combat.events.*;
import dev.phenomena.combat.events.CombatEvent.*;
import dev.phenomena.combat.fights.*;
import dev.phenomena.combat.tracking.*;
import dev.phenomena.config.Config;
import java.util.*;
import org.junit.jupiter.api.*;

class CombatTest {
  Config c;
  CombatEngine engine;
  List<FightRecord> records;
  long seq;
  final Attack attack = new Attack(2.7, .5, .6, 0, true);

  @BeforeEach
  void setup() {
    c = new Config();
    records = new ArrayList<>();
    engine = new CombatEngine(c, records::add);
    engine.keepUnexchanged = true;
  }

  CombatEvent event(
      long ms,
      Kind k,
      String actor,
      String target,
      Confidence confidence,
      Attack a,
      String detail) {
    return new CombatEvent(++seq, ms * 1_000_000, k, actor, target, confidence, a, detail, ms / 50);
  }

  void attack(long ms) {
    engine.accept(event(ms, Kind.ATTACK, "local", "opponent", Confidence.OBSERVED, attack, ""));
  }

  void hit(long ms) {
    engine.accept(
        event(
            ms, Kind.HURT, "local", "opponent", Confidence.CONFIRMED, null, "local-melee-source"));
  }

  @Test
  void emptySwingsOutsideFightIgnored() {
    engine.accept(event(1, Kind.ATTACK, "local", null, Confidence.OBSERVED, null, ""));
    assertFalse(engine.engaged());
    assertEquals(0, engine.stats().attempts);
  }

  @Test
  void oneAttackCannotCountTwice() {
    attack(1);
    hit(100);
    hit(120);
    assertEquals(1, engine.stats().hits);
    assertEquals(0, engine.stats().uncertain);
  }

  @Test
  void sequenceDuplicatesIgnored() {
    var e = event(1, Kind.ATTACK, "local", "opponent", Confidence.OBSERVED, attack, "");
    engine.accept(e);
    engine.accept(e);
    assertEquals(1, engine.stats().attempts);
  }

  @Test
  void animationAndForeignDamageNeverConfirm() {
    attack(1);
    engine.accept(
        event(10, Kind.HURT, "other", "opponent", Confidence.OBSERVED, null, "hurt animation"));
    assertEquals(0, engine.stats().hits);
    assertEquals(1, engine.stats().uncertain);
  }

  @Test
  void expiredAttackRemainsUncertain() {
    attack(1);
    hit(600);
    assertEquals(0, engine.stats().hits);
    assertEquals(1, engine.stats().uncertain);
  }

  @Test
  void unrelatedOpponentIgnored() {
    attack(1);
    engine.accept(
        event(20, Kind.HURT, "local", "other", Confidence.CONFIRMED, null, "local-melee-source"));
    assertEquals(0, engine.stats().hits);
  }

  @Test
  void inactivityTransitionsAndFinalizesOnce() {
    attack(1);
    engine.tick(7_000_000_000L);
    assertEquals(CombatEngine.State.ENDING, engine.state());
    engine.tick(9_000_000_000L);
    engine.tick(10_000_000_000L);
    assertEquals(1, records.size());
    assertEquals(FightRecord.Outcome.UNKNOWN, records.getFirst().outcome());
  }

  @Test
  void opponentDeathIsAWinOnlyRightAfterYourHit() {
    attack(1);
    hit(20);
    engine.accept(event(30, Kind.DEATH, null, "opponent", Confidence.OBSERVED, null, ""));
    assertTrue(records.isEmpty(), "death waits for a scoped result announcement");
    engine.tick(4_000_000_000L);
    assertEquals(FightRecord.Outcome.WIN, records.getFirst().outcome());
    assertEquals(Confidence.INFERRED, records.getFirst().resolution().confidence());
  }

  @Test
  void opponentDeathIsInferredWinEvenWithoutConfirmedHurt() {
    attack(1);
    engine.accept(event(30, Kind.DEATH, null, "opponent", Confidence.OBSERVED, null, ""));
    engine.tick(4_000_000_000L);
    assertEquals(FightRecord.Outcome.WIN, records.getFirst().outcome());
    assertEquals(Confidence.INFERRED, records.getFirst().resolution().confidence());
  }

  @Test
  void jumpRequiresNearbyDamage() {
    attack(1);
    engine.accept(event(10, Kind.JUMP, "local", null, Confidence.OBSERVED, null, ""));
    assertEquals(0, engine.stats().jumpCandidates);
    engine.accept(event(20, Kind.DAMAGE_IN, "opponent", "local", Confidence.CONFIRMED, null, ""));
    engine.accept(event(100, Kind.JUMP, "local", null, Confidence.OBSERVED, null, ""));
    assertEquals(
        2, engine.stats().jumpCandidates, "both early and late actual jumps are candidates");
  }

  @Test
  void interruptedOnTargetSwitch() {
    attack(1);
    engine.accept(event(200, Kind.ATTACK, "local", "other", Confidence.OBSERVED, attack, ""));
    assertEquals(FightRecord.Outcome.INTERRUPTED, records.getFirst().outcome());
    assertEquals(1, engine.stats().attempts);
  }

  @Test
  void snapshotNotChangedByNextFight() {
    attack(1);
    hit(20);
    engine.finish(30_000_000, FightRecord.Outcome.UNKNOWN, "test");
    attack(100);
    assertEquals(1, records.getFirst().statistics().hits);
    assertEquals(0, engine.stats().hits);
  }

  @Test
  void backwardsTimeRejected() {
    attack(100);
    engine.accept(event(50, Kind.ATTACK, "local", "opponent", Confidence.OBSERVED, attack, ""));
    assertEquals(1, engine.stats().attempts);
  }

  @Test
  void zeroDenominatorsSafe() {
    assertEquals(0, engine.stats().accuracy());
    assertEquals(0, engine.stats().averageReach());
  }

  @Test
  void duplicatePlausibleEmptyDoesNotCreateAMiss() {
    attack(1);
    engine.accept(
        event(
            10,
            Kind.ATTACK,
            "local",
            "opponent",
            Confidence.OBSERVED,
            attack,
            "empty-swing; plausible opponent"));
    hit(30);
    hit(40);
    assertEquals(1, engine.stats().attempts);
    assertEquals(0, engine.stats().emptyMisses);
    assertEquals(1, engine.stats().deduplicatedAttacks);
    assertEquals(1, engine.stats().hits);
    assertEquals(0, engine.stats().uncertain);
  }

  @Test
  void perFightPolicyFrozen() {
    attack(1);
    c.correlationMillis = 50;
    hit(200);
    assertEquals(1, engine.stats().hits);
    attack(700);
    hit(900);
    assertEquals(2, engine.stats().hits, "the live 50 ms window does not apply to this fight");
  }

  @Test
  void boundedStreamInterrupts() {
    attack(1);
    for (int i = 0; i < 10000; i++)
      engine.accept(event(i + 2, Kind.MOTION, "local", null, Confidence.OBSERVED, null, "trace"));
    assertTrue(
        engine.engaged(), "dense motion traces are thinned before interrupting a long round");
    for (int i = 0; i < 1001; i++) attack(10002 + i);
    assertFalse(engine.engaged());
    assertEquals(10000, records.getFirst().events().size());
    assertEquals(FightRecord.Outcome.INTERRUPTED, records.getFirst().outcome());
  }
}
