package dev.phenomena;

import static dev.phenomena.Sim.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.combat.events.CombatEvent.Attribution;
import dev.phenomena.combat.events.Confidence;
import dev.phenomena.combat.fights.*;
import dev.phenomena.combat.fights.Resolution.Classification;
import dev.phenomena.combat.fights.Resolution.Scope;
import dev.phenomena.combat.fights.Resolution.Source;
import dev.phenomena.combat.tracking.Announcements;
import dev.phenomena.combat.tracking.Announcements.Origin;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Match lifecycle and result classification with the observed server formats. */
class OutcomeLifecycleTest {
  private static Sim duel() {
    var s = new Sim();
    s.chat(0, MM_START);
    s.hit(3).hit(4);
    return s;
  }

  @Test
  void minemenClubHostIsSupported() {
    assertTrue(
        Announcements.interpret("minemen.club", MM_WIN, Origin.SYSTEM).orElseThrow().trusted());
    assertTrue(
        Announcements.interpret("eu.minemen.club:25565", MM_START, Origin.SYSTEM).isPresent());
    assertTrue(
        Announcements.interpret("minemen.club.evil.example", MM_WIN, Origin.SYSTEM).isEmpty());
  }

  @Test
  void duelStartBlocksForEveryObservedMode() {
    for (String mode :
        new String[] {
          "Sword Duel", "Bow Duel", "Diamond Potion Duel", "Casual Match", "Stick Fight Duel"
        }) {
      var m =
          Announcements.interpret(
                  "minemen.club",
                  "\n" + mode + "\n ● Map: Rome\n ● Opponent: PlayerB\n ● Ping: 9 ms\n",
                  Origin.SYSTEM)
              .orElseThrow();
      assertEquals(Announcements.Kind.START, m.kind());
      assertEquals("PlayerB", m.opponent());
    }
    assertTrue(
        Announcements.interpret(
                "minemen.club",
                "\nDuel Sent\n ● To: PlayerB\n ● Mode: Diamond SMP\n",
                Origin.SYSTEM)
            .isEmpty(),
        "an outgoing duel request is not a start");
  }

  @Test
  void pairedServerResultIsConfirmedAndNamesItsEvidence() {
    var s = duel();
    s.chat(5, MM_WIN);
    var r = s.last().resolution();
    assertEquals(Classification.CONFIRMED_WIN, r.classification());
    assertEquals(Source.SERVER_MATCH_RESULT, r.source());
    assertEquals(Confidence.CONFIRMED, r.confidence());
    assertEquals(Scope.MATCH, r.scope());
    var entry = s.last().matchEvidence().entries().get(r.evidenceIndex());
    assertEquals("RESULT", entry.kind());
    assertTrue(entry.accepted());
  }

  @Test
  void pvphqOneNameWinnerInsideNamedRoundIsConfirmed() {
    var s = new Sim();
    s.host = "pvphq.com:25565";
    s.chat(0, "⚔ UNRANKED MATCH ⚔").chat(0, "► Opponent: PlayerB");
    s.hit(3).hit(4);
    s.chat(5, "🗡 PlayerB has been killed by PlayerA.");
    s.chat(5.01, "🏆 MATCH REPORT 🏆");
    s.chat(5.02, "► Winner: PlayerA (7.9 ❤) [Click]");
    s.chat(5.03, "► Loser: PlayerB [Click]");
    assertEquals(1, s.out.size(), "finalized exactly once");
    var r = s.last().resolution();
    assertEquals(Classification.CONFIRMED_WIN, r.classification());
    assertEquals(Scope.MATCH, r.scope());
  }

  @Test
  void pvphqBestOfRoundLinesAreRoundResultsUntilMatchReport() {
    var s = new Sim();
    s.host = "pvphq.com";
    s.chat(0, "► Opponent: PlayerB");
    s.hit(3);
    s.chat(5, "🗡 PlayerB has been killed by PlayerA.");
    s.chat(5, "► Winner: PlayerA (5.3 ❤, 10/18 ⚗) [Click]");
    s.chat(5, "► Loser: PlayerB (0 ❤, 11/18 ⚗) [Click]");
    s.tick(14);
    assertEquals(1, s.out.size(), "round 1 is its own fight");
    assertEquals(Classification.CONFIRMED_WIN, s.last().resolution().classification());
    assertEquals(Scope.ROUND, s.last().resolution().scope());
    assertTrue(s.engine.engaged());
    s.hit(20).incoming(21);
    s.chat(24, "🗡 PlayerA has been killed by PlayerB.");
    s.chat(24.1, "🏆 MATCH REPORT 🏆");
    s.chat(24.2, "► Winner: PlayerB (6 ❤, 18/18 ⚗) [Click]");
    assertEquals(2, s.out.size());
    assertEquals(FightRecord.Outcome.WIN, s.last().matchEvidence().rounds().getFirst().outcome());
    assertEquals(Classification.CONFIRMED_LOSS, s.last().resolution().classification());
    assertEquals(Scope.MATCH, s.last().resolution().scope());
  }

  @Test
  void minemenBestOfRoundsThenMatchResultUpgradesFinalRound() {
    var s = new Sim();
    s.chat(0, MM_START);
    s.chat(1, "Round 1 started!");
    s.hit(3.5);
    s.chat(6, "PlayerB was killed by PlayerA!");
    s.chat(6, "\nPlayerA (8.5❤) won!\n 1 - 0\n");
    s.chat(12, "Round 2 started!");
    assertEquals(1, s.out.size(), "the next round's start records round 1");
    assertEquals(Classification.CONFIRMED_WIN, s.last().resolution().classification());
    assertTrue(s.engine.engaged());
    s.hit(15);
    s.chat(18, "PlayerB was killed by PlayerA!");
    s.chat(18, "\nPlayerA won!\n 2 - 0\n");
    s.chat(18.5, MM_WIN);
    assertEquals(2, s.out.size());
    assertEquals(2, s.last().matchEvidence().rounds().size());
    assertEquals(Scope.MATCH, s.last().resolution().scope());
    assertEquals(Classification.CONFIRMED_WIN, s.last().resolution().classification());
  }

  @Test
  void eachConfiguredRoundIsItsOwnFight() {
    // Leaving during a round's result wait records the round, then ends the match.
    var left = new Sim("east.catpvp.net");
    left.chat(0, "Opponent: PlayerB ℹ").hit(3).chat(5, "PlayerA won the round.").disconnect(6);
    assertEquals(1, left.out.size());
    assertEquals(Classification.CONFIRMED_WIN, left.last().resolution().classification());
    assertFalse(left.engine.engaged());
    var stopped = new Sim("east.catpvp.net");
    stopped.chat(0, "Opponent: PlayerB ℹ").hit(3).chat(5, "PlayerB won the round.");
    stopped.engine.finish(ns(6), FightRecord.Outcome.INTERRUPTED, "Client stopped");
    assertEquals(1, stopped.out.size());
    assertEquals(Classification.CONFIRMED_LOSS, stopped.last().resolution().classification());
    assertFalse(stopped.engine.engaged());
    // A fought round whose result was never announced is still its own fight.
    var silent = new Sim();
    silent.chat(0, MM_START).chat(1, "Round 1 started!").hit(3.5).chat(12, "Round 2 started!");
    assertEquals(1, silent.out.size());
    assertEquals(Classification.UNKNOWN, silent.last().resolution().classification());
    assertEquals(Scope.ROUND, silent.last().resolution().scope());
    assertTrue(silent.engine.engaged());
  }

  @Test
  void roundScoreMustMatchRoundNumber() {
    var s = new Sim();
    s.chat(0, MM_START);
    s.chat(1, "Round 1 started!");
    s.hit(3.5);
    s.chat(6, "\nPlayerA won!\n 2 - 0\n"); // score claims round 2
    s.tick(100);
    assertTrue(s.out.isEmpty());
    s.engine.finish(ns(101), FightRecord.Outcome.INTERRUPTED, "Client stopped");
    assertNotEquals(Classification.CONFIRMED_WIN, s.last().resolution().classification());
    assertTrue(s.last().resolution().notes().stream().anyMatch(n -> n.contains("does not match")));
  }

  @Test
  void killMessageCannotEndConfiguredMatch() {
    var s = duel();
    s.chat(5, "PlayerB was killed by PlayerA!").tick(1000);
    assertTrue(s.out.isEmpty());
    s.chat(1001, MM_WIN);
    assertEquals(1, s.out.size());
    assertEquals(Classification.CONFIRMED_WIN, s.last().resolution().classification());
  }

  @Test
  void thirdPartyKillNeverBecomesAWin() {
    var s = duel();
    s.chat(5, "PlayerB was killed by PlayerC!").tick(1000);
    assertTrue(s.out.isEmpty());
    s.engine.finish(ns(1001), FightRecord.Outcome.INTERRUPTED, "Client stopped");
    assertEquals(Classification.INTERRUPTED, s.last().resolution().classification());
  }

  @Test
  void thirdPartyDeathCannotClassifyConfiguredMatch() {
    var s = duel();
    s.chat(5, "PlayerA was killed by PlayerC!").tick(1000);
    assertTrue(s.out.isEmpty());
    s.chat(1001, MM_WIN);
    assertEquals(Classification.CONFIRMED_WIN, s.last().resolution().classification());
  }

  @Test
  void contradictoryKillsCannotOverrideMatchResult() {
    var s = duel();
    s.chat(5, "PlayerB was killed by PlayerA!")
        .chat(5.5, "PlayerA was killed by PlayerB!")
        .tick(1000);
    assertTrue(s.out.isEmpty(), "kill observations cannot classify the match");
    s.chat(1001, MM_WIN);
    assertEquals(Classification.CONFIRMED_WIN, s.last().resolution().classification());
  }

  @Test
  void delayedResultAfterNextStartBelongsToPreviousRound() {
    var s = duel();
    s.chat(10, MM_START.replace("PlayerB", "PlayerC")); // next match announced first
    s.chat(10.5, MM_WIN); // late result for the PlayerB round
    assertEquals(Classification.CONFIRMED_WIN, s.out.getFirst().resolution().classification());
    assertEquals("PlayerB", s.out.getFirst().opponentLabel());
    assertTrue(s.engine.engaged(), "the queued round started");
  }

  @Test
  void deferredRoundStartsAtItsAnnouncementWhenNoResultArrives() {
    var s = duel();
    s.chat(10, MM_START.replace("PlayerB", "PlayerC"));
    s.tick(12.5);
    assertEquals(1, s.out.size());
    assertEquals(Classification.INTERRUPTED, s.out.getFirst().resolution().classification());
    assertEquals(Source.ROUND_BOUNDARY, s.out.getFirst().resolution().source());
    assertTrue(s.engine.acceptsTarget("C", "PlayerC"));
  }

  @Test
  void disconnectPreservesInterruptedAndLateResultCannotRewrite() {
    var s = duel();
    s.disconnect(5).chat(6, MM_WIN).tick(9);
    assertEquals(1, s.out.size());
    assertEquals(Classification.INTERRUPTED, s.last().resolution().classification());
    assertFalse(s.engine.engaged());
  }

  @Test
  void forfeitDuringCountdownIsAccepted() {
    var s = new Sim();
    s.chat(0, MM_START);
    s.chat(1.5, MM_WIN);
    assertEquals(Classification.CONFIRMED_WIN, s.last().resolution().classification());
    assertTrue(s.last().events().isEmpty(), "no combat statistics invented");
  }

  @Test
  void spectatorSuffixDoesNotBreakResult() {
    var m =
        Announcements.interpret(
                "minemen.club",
                "\n"
                    + "Match Results (Click to view)\n"
                    + " 🏆 Winner: PlayerB  ▏  ☠ Loser: PlayerA\n\n"
                    + " Spectators (1): Someone",
                Origin.SYSTEM)
            .orElseThrow();
    assertEquals("PlayerB", m.winner());
  }

  @Test
  void teleportsAndTitlesDoNotEndOrResolve() {
    var s = duel();
    s.teleport(5);
    s.title(5.5, "VICTORY!");
    assertTrue(s.engine.engaged());
    s.chat(8, MM_LOSS);
    var f = s.last();
    assertEquals(Classification.CONFIRMED_LOSS, f.resolution().classification());
    assertTrue(
        f.matchEvidence().entries().stream()
            .anyMatch(e -> e.kind().equals("NOTE") && !e.accepted()));
  }

  @Test
  void configuredDeathWaitsWhileGenericOpponentDeathIsInferredWin() {
    var s = duel();
    s.death(5, "local").tick(1000);
    assertTrue(s.out.isEmpty());
    var t = new Sim("unconfigured.test");
    t.hit(1).hit(2).death(3, B).tick(7);
    assertEquals(Classification.INFERRED_WIN, t.last().resolution().classification());
    assertEquals(Source.OPPONENT_DEATH, t.last().resolution().source());
    // Vantage verdict: opponent dying during your fight is a win even after a delay or a trade.
    var late = new Sim("unconfigured.test");
    late.hit(1).hit(2).death(5.5, B).tick(10);
    assertEquals(Classification.INFERRED_WIN, late.last().resolution().classification());
    var traded = new Sim("unconfigured.test");
    traded.hit(1).incoming(1.5).death(2, B).tick(6);
    assertEquals(Classification.INFERRED_WIN, traded.last().resolution().classification());
  }

  @Test
  void spectatorSwitchesResolveGenericFights() {
    var lost = new Sim("unconfigured.test");
    lost.hit(1).incoming(2).spectator(2.5, "local").tick(7);
    assertEquals(Classification.INFERRED_LOSS, lost.last().resolution().classification());
    assertEquals(Source.LOCAL_SPECTATOR, lost.last().resolution().source());
    var won = new Sim("unconfigured.test");
    won.hit(1).hit(2).spectator(2.5, B).tick(7);
    assertEquals(Classification.INFERRED_WIN, won.last().resolution().classification());
    assertEquals(Source.OPPONENT_SPECTATOR, won.last().resolution().source());
  }

  @Test
  void pairedTeleportAfterAnExchangeNamesWhoTookTheLastHit() {
    var won = new Sim("unconfigured.test");
    won.incoming(1).hit(2).teleport(2.5, "local", .4).teleport(2.6, B, null).tick(7);
    assertEquals(Classification.INFERRED_WIN, won.last().resolution().classification());
    assertEquals(Source.RESPAWN_TELEPORT, won.last().resolution().source());
    var lost = new Sim("unconfigured.test");
    lost.hit(1).incoming(2).teleport(2.5, B, null).teleport(2.7, "local", .5).tick(7);
    assertEquals(Classification.INFERRED_LOSS, lost.last().resolution().classification());
  }

  @Test
  void loneRespawnTeleportsInferWinOrLossAndStaleTeleportsDoNot() {
    // Vantage verdict: a respawn teleport right after taking a hit is a loss even without healing.
    var lost = new Sim("unconfigured.test");
    lost.hit(1).incoming(2).teleport(2.5, "local", .6).tick(7);
    assertEquals(Classification.INFERRED_LOSS, lost.last().resolution().classification());
    assertEquals(Source.RESPAWN_TELEPORT, lost.last().resolution().source());
    var reset = new Sim("unconfigured.test");
    reset.hit(1).incoming(2).teleport(2.5, "local", 1.0).tick(7);
    assertEquals(Classification.INFERRED_LOSS, reset.last().resolution().classification());
    // Opponent teleporting back to FFA spawn right after your hit is an inferred win.
    var oppRespawn = new Sim("unconfigured.test");
    oppRespawn.incoming(1).hit(2).teleport(2.5, B, null).tick(7);
    assertEquals(Classification.INFERRED_WIN, oppRespawn.last().resolution().classification());
    assertEquals(Source.RESPAWN_TELEPORT, oppRespawn.last().resolution().source());
    // Stale teleports (>3 s after the last exchange) never decide a fight.
    var stale = new Sim("unconfigured.test");
    stale.hit(1).incoming(2).hit(3).teleport(8, "local", 1.0).teleport(8.1, B, null).tick(30);
    assertEquals(Source.INACTIVITY, stale.last().resolution().source());
  }

  @Test
  void serverEvidenceOutranksLastExchangeInference() {
    var t = new Sim("unconfigured.test");
    t.hit(1).hit(2).spectator(2.5, B).chat(3, "You Lost!");
    assertEquals(Source.GENERIC_RESULT, t.last().resolution().source());
    assertEquals(Classification.INFERRED_LOSS, t.last().resolution().classification());
    var s = duel();
    s.spectator(5, B).teleport(5.5, "local", 1.0).teleport(5.6, B, null).tick(1000);
    assertTrue(s.out.isEmpty());
    s.chat(1001, MM_LOSS);
    assertEquals(Classification.CONFIRMED_LOSS, s.last().resolution().classification());
  }

  @Test
  void finalizationHappensOnce() {
    var s = duel();
    s.chat(5, MM_WIN);
    s.engine.finish(ns(6), FightRecord.Outcome.INTERRUPTED, "again");
    s.chat(6.5, MM_WIN.replace("\n", " "));
    s.tick(100);
    assertEquals(1, s.out.size());
  }

  @Test
  void shutdownDoesNotPromoteKillToMatchVictory() {
    var s = duel();
    s.chat(5, "PlayerB was killed by PlayerA!");
    s.engine.finish(ns(5.5), FightRecord.Outcome.INTERRUPTED, "Client stopped");
    assertEquals(Classification.INTERRUPTED, s.last().resolution().classification());
  }

  private static Sim removed(Sim s, double at) {
    return s.emit(
        at,
        dev.phenomena.combat.events.CombatEvent.Kind.REMOVED,
        null,
        B,
        Confidence.OBSERVED,
        null,
        "removed",
        null);
  }

  @Test
  void undecidedTargetSwitchIsDiscardedUnlessResolved() {
    // Opponent vanished within 2 s of your hit -> inferred win, kept when switching to C.
    var s = new Sim("unconfigured.test").discarding();
    s.hit(1).incoming(1.5);
    removed(s, 2.5);
    s.attack(4, C, 3, false, false);
    assertEquals(1, s.out.size());
    assertEquals(Source.OPPONENT_REMOVED, s.out.getFirst().resolution().source());
    assertEquals(Classification.INFERRED_WIN, s.out.getFirst().resolution().classification());
    // Switching targets mid-fight without any win/loss discards the undecided fight.
    var t = new Sim("unconfigured.test").discarding();
    t.hit(1).hit(1.5).attack(2, C, 3, false, false).attack(2.5, C, 3, false, false).tick(20);
    assertTrue(t.out.isEmpty(), "undecided automatic fights are not saved");
  }

  @Test
  void aSingleHitOnAPasserByDoesNotSplitTheFight() {
    var brawl = new Sim("unconfigured.test").discarding();
    brawl.hit(1).incoming(1.5).attack(2, C, 3, false, false).hurt(2.01, C);
    brawl.hit(3).incoming(3.5).hit(4);
    removed(brawl, 4.03).tick(12);
    assertEquals(1, brawl.out.size());
    assertEquals(Classification.INFERRED_WIN, brawl.last().resolution().classification());
    assertEquals(3, brawl.last().statistics().hits, "the stray hit is not counted");
    // A second hit on the passer-by means you switched to them; the undecided B fight is dropped
    // and only the decided C fight is recorded.
    var switched = new Sim("unconfigured.test").discarding();
    switched.hit(1).incoming(1.5);
    switched.attack(2, C, 3, false, false).hurt(2.01, C);
    switched.attack(2.5, C, 3, false, false).hurt(2.51, C);
    switched.incoming(3, C, Attribution.OPPONENT_DIRECT, true).death(3.2, C).tick(10);
    assertEquals(List.of("C"), switched.out.stream().map(FightRecord::opponent).toList());
    assertEquals(Classification.INFERRED_WIN, switched.last().resolution().classification());
    // Once the exchange has gone quiet, the first hit on someone else starts their fight.
    var moved = new Sim("unconfigured.test").discarding();
    moved.hit(1).incoming(1.5).attack(5, C, 3, false, false).hurt(5.01, C);
    moved.incoming(5.5, C, Attribution.OPPONENT_DIRECT, true).death(5.7, C).tick(12);
    assertEquals(List.of("C"), moved.out.stream().map(FightRecord::opponent).toList());
    // A swing aimed past a passer-by stays with the opponent while you are trading hits.
    var aim = new Sim("unconfigured.test");
    aim.hit(1).incoming(1.5);
    assertFalse(aim.engine.acceptsTarget(C, "PlayerC"));
    assertTrue(aim.engine.acceptsTarget(B, "PlayerB"));
    aim.motion(6, 0, 0);
    assertTrue(aim.engine.acceptsTarget(C, "PlayerC"));
  }

  @Test
  void yourDeathAfterTheOpponentIsOutDoesNotTurnTheWinIntoALoss() {
    // FFA: a third party catches you right after your kill (including via chat death line).
    var caught = new Sim("unconfigured.test").discarding();
    caught.incoming(1).hit(2);
    removed(caught, 2.03);
    caught
        .incoming(3, C, Attribution.OTHER_ENTITY, true)
        .chat(3.4, "PlayerA was killed by PlayerC.")
        .death(3.5, "local")
        .tick(10);
    assertEquals(1, caught.out.size());
    assertEquals(Classification.INFERRED_WIN, caught.last().resolution().classification());
    // An opponent who vanished and came back can still beat you.
    var back = new Sim("unconfigured.test").discarding();
    back.hit(1).incoming(1.5);
    removed(back, 1.6);
    back.incoming(5).incoming(5.6).death(5.7, "local").tick(12);
    assertEquals(Classification.INFERRED_LOSS, back.last().resolution().classification());
    var lost = new Sim("unconfigured.test").discarding();
    lost.hit(1).incoming(1.5).death(1.6, "local").tick(8);
    assertEquals(Classification.INFERRED_LOSS, lost.last().resolution().classification());
  }

  private static Sim emptySwing(Sim s, double at, String target) {
    return s.emit(
        at,
        dev.phenomena.combat.events.CombatEvent.Kind.ATTACK,
        "local",
        target,
        Confidence.OBSERVED,
        target == null ? null : Sim.attack(3.5, "minecraft:diamond_sword"),
        "empty-swing; plausible recent opponent",
        null);
  }

  @Test
  void missesNeverMoveTheFightOrCutAResultShort() {
    var aimed = new Sim("unconfigured.test").discarding();
    aimed.hit(1).incoming(1.5);
    emptySwing(aimed, 5, C).hit(6).incoming(6.5).death(6.7, B).tick(12);
    assertEquals(List.of("B"), aimed.out.stream().map(FightRecord::opponent).toList());
    var spam = new Sim("unconfigured.test").discarding();
    spam.incoming(1).hit(2);
    removed(spam, 2.03);
    emptySwing(spam, 2.2, null);
    assertEquals(dev.phenomena.combat.tracking.CombatEngine.State.ENDING, spam.engine.state(), "clicking air keeps the wait");
    assertTrue(spam.out.isEmpty());
  }

  @Test
  void genericResultTextDecidesUnconfiguredFights() {
    var won = new Sim("unconfigured.test").discarding();
    won.incoming(1).hit(2).chat(2.02, "You Won!");
    assertEquals(1, won.out.size());
    assertEquals(Classification.INFERRED_WIN, won.last().resolution().classification());
    assertEquals(Source.GENERIC_RESULT, won.last().resolution().source());
    var lost = new Sim("unconfigured.test").discarding();
    lost.hit(1).incoming(2).chat(2.02, "You Lost!");
    assertEquals(1, lost.out.size());
    assertEquals(Classification.INFERRED_LOSS, lost.last().resolution().classification());
  }

  @Test
  void pearlsDoNotDecideFightsWhenCombatContinues() {
    // A pearl onto the opponent before the killing hit does not hide the kill.
    var dive = new Sim("unconfigured.test").discarding();
    dive.incoming(1).teleport(5, "local", .5).hit(5.5);
    removed(dive, 5.55).tick(12);
    assertEquals(Classification.INFERRED_WIN, dive.last().resolution().classification());
    // Pearls in a chase where combat resumes with the same opponent cancel the tentative teleport
    // and keep everything as one fight.
    var chase = new Sim("unconfigured.test").discarding();
    chase.hit(1).incoming(2).teleport(2.4, B, null).hit(3.2).teleport(3.6, "local", .6);
    chase.hit(4).incoming(4.5).death(5, B).tick(12);
    assertEquals(1, chase.out.size());
    assertEquals(Classification.INFERRED_WIN, chase.last().resolution().classification());
    assertEquals(Source.OPPONENT_DEATH, chase.last().resolution().source());
    assertEquals(3, chase.last().statistics().hits, "all hits stayed in one fight");
  }

  @Test
  void leavingTheServerOrWorldDropsUndecidedAndKeepsDecidedFights() {
    // Disconnecting with no result drops the undecided fight rather than saving Interrupted.
    var dropped = new Sim("unconfigured.test").discarding();
    dropped.hit(1).incoming(1.5).disconnect(2);
    assertTrue(dropped.out.isEmpty(), "undecided fight on disconnect is not saved");
    // A win already observed before leaving is kept immediately.
    var wonThenLeft = new Sim("unconfigured.test").discarding();
    wonThenLeft.incoming(1).hit(2);
    removed(wonThenLeft, 2.03).disconnect(2.5);
    assertEquals(1, wonThenLeft.out.size());
    assertEquals(Classification.INFERRED_WIN, wonThenLeft.last().resolution().classification());
    // A world change separates fights; only fights decided as Win/Loss are saved.
    var moved = new Sim("unconfigured.test").discarding();
    moved.hit(1).incoming(1.5);
    moved.emit(
        2,
        dev.phenomena.combat.events.CombatEvent.Kind.WORLD_CHANGE,
        "local",
        null,
        Confidence.OBSERVED,
        null,
        "world changed",
        null);
    moved.hit(3).incoming(3.5).death(3.7, B).tick(12);
    assertEquals(1, moved.out.size(), "undecided pre-world-change fight dropped; decided one saved");
    assertEquals(Classification.INFERRED_WIN, moved.last().resolution().classification());
  }

  @Test
  void aRespawnedOpponentHittingFirstStartsTheNextFight() {
    var s = new Sim("unconfigured.test").discarding();
    s.incoming(1).hit(2);
    removed(s, 2.03);
    s.incoming(3).hit(3.5).incoming(4).hit(4.5);
    removed(s, 4.53).tick(12);
    assertEquals(2, s.out.size());
    assertTrue(
        s.out.stream()
            .allMatch(f -> f.resolution().classification() == Classification.INFERRED_WIN));
    assertEquals(1, s.out.getFirst().statistics().incoming, "each life keeps its own exchange");
  }

  @Test
  void opponentVanishingRightAfterYourHitIsAnInferredWin() {
    // FFA servers respawn a killed player at once: the client sees a removal, never a death.
    var won = new Sim("unconfigured.test").discarding();
    won.incoming(1).hit(2);
    removed(won, 2.03).tick(8);
    assertEquals(Classification.INFERRED_WIN, won.last().resolution().classification());
    assertEquals(Source.OPPONENT_REMOVED, won.last().resolution().source());
    var rematch = new Sim("unconfigured.test").discarding();
    rematch.incoming(1).hit(2);
    removed(rematch, 2.03);
    rematch.hit(5).incoming(5.5).hit(6);
    removed(rematch, 6.03).tick(12);
    assertEquals(2, rematch.out.size());
    assertTrue(
        rematch.out.stream()
            .allMatch(f -> f.resolution().classification() == Classification.INFERRED_WIN));
    // Vantage verdict: removal within 2 s of your hit is a win even after a hit trade.
    var traded = new Sim("unconfigured.test").discarding();
    traded.hit(1).incoming(1.5);
    removed(traded, 1.6).tick(8);
    assertEquals(Classification.INFERRED_WIN, traded.last().resolution().classification());
    // Removal more than 2 s after your last hit is undecided and not saved.
    var lateRemoved = new Sim("unconfigured.test").discarding();
    lateRemoved.incoming(1).hit(2);
    removed(lateRemoved, 4.5).tick(20);
    assertTrue(lateRemoved.out.isEmpty());
    // Paired reset (you teleported + opponent removed) credits whoever landed the last hit.
    var sentAwayWon = new Sim("unconfigured.test").discarding();
    sentAwayWon.incoming(1).hit(2).teleport(2.5, "local", .5);
    removed(sentAwayWon, 2.5).tick(8);
    assertEquals(Classification.INFERRED_WIN, sentAwayWon.last().resolution().classification());
    assertEquals(Source.RESPAWN_TELEPORT, sentAwayWon.last().resolution().source());
    var sentAwayLost = new Sim("unconfigured.test").discarding();
    sentAwayLost.hit(1).incoming(2).teleport(2.5, "local", .5);
    removed(sentAwayLost, 2.5).tick(8);
    assertEquals(Classification.INFERRED_LOSS, sentAwayLost.last().resolution().classification());
  }

  @Test
  void onlyDecidedWinOrLossAutomaticFightsAreRecorded() {
    var tap = new Sim("unconfigured.test").discarding();
    tap.attack(1, B, 2, false, false, "fist").hurt(1.01, B).attack(4, C, 3, false, false);
    tap.tick(30);
    assertTrue(tap.out.isEmpty());
    var hitOnce = new Sim("unconfigured.test").discarding();
    hitOnce.incoming(1).tick(20);
    assertTrue(hitOnce.out.isEmpty());
    var chase = new Sim("unconfigured.test").discarding();
    chase.hit(1).hit(2).tick(20);
    assertTrue(chase.out.isEmpty(), "inactivity with no win or loss is not recorded");
    var knockout = new Sim("unconfigured.test").discarding();
    knockout.attack(1, B, 2, false, false, "fist").hurt(1.01, B);
    removed(knockout, 1.05).tick(8);
    assertEquals(1, knockout.out.size());
    assertEquals(Classification.INFERRED_WIN, knockout.last().resolution().classification());
  }

  @Test
  void vantageChatVerdictsResolvePvphqAndGenericServers() {
    // play.pvphq.com kill feed and match report lines resolve immediately.
    var pvphqKill = new Sim("play.pvphq.com").discarding();
    pvphqKill.hit(1).incoming(1.5).chat(2, "🗡 PlayerB has been killed by PlayerA.");
    assertEquals(1, pvphqKill.out.size());
    assertEquals(Classification.INFERRED_WIN, pvphqKill.last().resolution().classification());
    assertEquals(Source.SERVER_KILL_MESSAGE, pvphqKill.last().resolution().source());
    // Follow-up winner/loser lines after the kill do not create a duplicate fight.
    pvphqKill.chat(2.05, "► Winner: PlayerA (7.9 ❤) [Click]").chat(2.06, "► Loser: PlayerB [Click]");
    assertEquals(1, pvphqKill.out.size());

    var pvphqWinner = new Sim("play.pvphq.com").discarding();
    pvphqWinner.hit(1).incoming(1.5).chat(2, "► Winner: PlayerB (5.3 ❤, 10/18 ⚗) [Click]");
    assertEquals(1, pvphqWinner.out.size());
    assertEquals(Classification.INFERRED_LOSS, pvphqWinner.last().resolution().classification());

    // Cancelled lethal damage event: melee ATTACK without HURT followed by removal/teleport.
    var cancelledLethal = new Sim("play.pvphq.com").discarding();
    cancelledLethal.incoming(1).attack(2);
    removed(cancelledLethal, 2.05).tick(8);
    assertEquals(1, cancelledLethal.out.size());
    assertEquals(Classification.INFERRED_WIN, cancelledLethal.last().resolution().classification());

    // Health drop (noteLocalHurt) + unhealed respawn teleport infers a loss.
    var hurtTeleport = new Sim("play.pvphq.com").discarding();
    hurtTeleport.hit(1);
    hurtTeleport.engine.noteLocalHurt(ns(2));
    hurtTeleport.teleport(2.2, "local", .4).tick(8);
    assertEquals(1, hurtTeleport.out.size());
    assertEquals(Classification.INFERRED_LOSS, hurtTeleport.last().resolution().classification());
  }

  @Test
  void lateKillChatWithinSixSecondsResolvesUndecidedFightWithoutAffectingNextFight() {
    // FFA: you switch from B to C, then 1.5 s later chat announces B was killed by you.
    var s = new Sim("play.pvphq.com").discarding();
    s.hit(1).incoming(1.5);
    s.attack(2, C, 3, false, false).hurt(2.01, C);
    s.attack(2.5, C, 3, false, false).hurt(2.51, C); // switches to C; B held for 6 s
    assertTrue(s.out.isEmpty(), "undecided B is held, not saved as Interrupted");
    s.chat(3.5, "🗡 PlayerB has been killed by PlayerA.");
    assertEquals(1, s.out.size(), "late kill message resolves and saves B");
    assertEquals(B, s.out.getFirst().opponent());
    assertEquals(Classification.INFERRED_WIN, s.out.getFirst().resolution().classification());
    assertTrue(s.engine.engaged(), "active fight against C continues unaffected");
    assertEquals(C, s.engine.opponent());
    s.chat(5, "🗡 PlayerA has been killed by PlayerC.");
    assertEquals(2, s.out.size());
    assertEquals(C, s.last().opponent());
    assertEquals(Classification.INFERRED_LOSS, s.last().resolution().classification());

    // A kill message arriving after the 6 s window expires is ignored.
    var expired = new Sim("play.pvphq.com").discarding();
    expired.hit(1).incoming(1.5).tick(20);
    assertTrue(expired.out.isEmpty());
    expired.chat(27, "🗡 PlayerB has been killed by PlayerA.");
    assertTrue(expired.out.isEmpty());
  }

  @Test
  void readChatHandlesKillFormatsAndRejectsSpoofingOrThirdParties() {
    var sys = Origin.SYSTEM;
    assertEquals(
        FightRecord.Outcome.WIN,
        Announcements.readChat("🗡 zerangee has been killed by Spxcterr.", "Spxcterr", "zerangee", sys)
            .orElseThrow()
            .outcome());
    assertEquals(
        FightRecord.Outcome.LOSS,
        Announcements.readChat("🗡 Spxcterr has been killed by zerangee.", "Spxcterr", "zerangee", sys)
            .orElseThrow()
            .outcome());
    assertEquals(
        FightRecord.Outcome.WIN,
        Announcements.readChat("► Winner: Spxcterr (7.9 ❤) [Click]", "Spxcterr", "zerangee", sys)
            .orElseThrow()
            .outcome());
    assertEquals(
        FightRecord.Outcome.WIN,
        Announcements.readChat("► Loser: zerangee [Click]", "Spxcterr", "zerangee", sys)
            .orElseThrow()
            .outcome());
    assertEquals(
        FightRecord.Outcome.WIN,
        Announcements.readChat("Spxcterr defeated zerangee", "Spxcterr", "zerangee", sys)
            .orElseThrow()
            .outcome());
    assertEquals(
        FightRecord.Outcome.WIN,
        Announcements.readChat("zerangee fell into the void", "Spxcterr", "zerangee", sys)
            .orElseThrow()
            .outcome());
    assertEquals(
        FightRecord.Outcome.LOSS,
        Announcements.readChat("You died!", "Spxcterr", "zerangee", sys).orElseThrow().outcome());
    assertEquals(
        FightRecord.Outcome.WIN,
        Announcements.readChat("VICTORY!", "Spxcterr", "zerangee", Origin.TITLE)
            .orElseThrow()
            .outcome());
    // Player chat spoofing and third-party kills must not decide the fight.
    assertTrue(
        Announcements.readChat("<zerangee> You died!", "Spxcterr", "zerangee", sys).isEmpty());
    assertTrue(
        Announcements.readChat("zerangee: you lost", "Spxcterr", "zerangee", sys).isEmpty());
    assertTrue(
        Announcements.readChat("zerangee was slain by RandomGuy", "Spxcterr", "zerangee", sys)
            .isEmpty());
    assertTrue(
        Announcements.readChat("RandomGuy was slain by zerangee", "Spxcterr", "zerangee", sys)
            .isEmpty());
    assertTrue(
        Announcements.readChat("RandomGuy was slain by Spxcterr", "Spxcterr", "zerangee", sys)
            .isEmpty());
    // Word boundary safety: "bob" must not match "bobby".
    assertTrue(Announcements.readChat("bobby died", "PlayerA", "bob", sys).isEmpty());
  }

  @Test
  void legacyRecordingsDeriveResolutionReadOnly() {
    var legacy =
        new FightRecord(
            2,
            UUID.randomUUID().toString(),
            0,
            1,
            1,
            "x",
            FightRecord.Outcome.LOSS,
            "Local death",
            new dev.phenomena.combat.metrics.Statistics(),
            List.of());
    assertTrue(legacy.resolution().derived());
    assertEquals(Classification.INFERRED_LOSS, legacy.resolution().classification());
    var confirmed =
        new FightRecord(
            2,
            UUID.randomUUID().toString(),
            0,
            1,
            1,
            "x",
            FightRecord.Outcome.WIN,
            "Server",
            new dev.phenomena.combat.metrics.Statistics(),
            List.of(),
            null,
            List.of(),
            null,
            new MatchEvidence(
                null,
                null,
                "r",
                Confidence.CONFIRMED,
                List.of(
                    new MatchEvidence.Entry(0, "RESULT", "minemen-result", "SYSTEM", "t", true))));
    assertEquals(Classification.CONFIRMED_WIN, confirmed.resolution().classification());
    assertEquals(0, confirmed.resolution().evidenceIndex());
  }

  @Test
  void drawTextNeedsEndpointAndIsSeparateClass() {
    var s = new Sim();
    s.host = "unknown.example";
    s.hit(1);
    s.chat(2, "Draw!");
    assertTrue(s.engine.engaged(), "generic text alone cannot resolve");
    s.death(3, B);
    s.chat(4, "Draw!");
    assertEquals(Classification.DRAW, s.last().resolution().classification());
    assertEquals(FightRecord.Outcome.DRAW, s.last().outcome());
  }
}
