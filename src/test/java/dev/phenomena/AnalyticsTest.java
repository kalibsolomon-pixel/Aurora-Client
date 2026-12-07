package dev.phenomena;

import static dev.phenomena.Fixtures.attack;
import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.analytics.*;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.quality.JumpResets;
import java.util.*;
import org.junit.jupiter.api.Test;

class AnalyticsTest {
  @Test
  void derivedHitsMatchEngineStatistics() {
    var fight = Fixtures.sample();
    var s = fight.statistics();
    var a = FightAnalytics.of(fight);
    assertEquals(s.hits, a.hits.size());
    assertEquals(5, a.hits.size());
    assertEquals(s.attempts, a.hits.size() + a.misses.size());
    assertEquals(s.emptyMisses, a.misses.stream().filter(FightAnalytics.Miss::empty).count());
    assertEquals(s.uncertain, a.misses.stream().filter(m -> !m.empty()).count());
    assertEquals(s.reachCount, a.hits.stream().filter(h -> h.reach() >= 0).count());
    assertEquals(4, a.center + a.edge + a.high + a.low, "ray-contact hits are placed");
  }

  @Test
  void missesKeepEstimatedDistanceSeparateFromHits() {
    var a = FightAnalytics.of(Fixtures.sample());
    var uncertain = a.misses.stream().filter(m -> !m.empty()).toList();
    assertEquals(1, uncertain.size());
    assertEquals(3.4, uncertain.getFirst().estimatedReach(), 1e-9);
    assertTrue(uncertain.getFirst().geometry());
    assertTrue(a.misses.stream().noneMatch(FightAnalytics.Miss::empty));
    assertEquals(1, a.fight.statistics().excludedSwings, "unrelated empty swing is excluded");
  }

  @Test
  void jumpTimingObservationsAndCandidates() {
    var fight = Fixtures.sample();
    var samples =
        JumpResets.analyze(fight.events(), fight.policy().jumpWindowTicks(), fight.opponent());
    assertEquals(3, samples.size());
    var candidates =
        samples.stream()
            .filter(
                j ->
                    j.grade() == JumpResets.Grade.IDEAL_CANDIDATE
                        || j.grade() == JumpResets.Grade.ATTEMPT_CANDIDATE)
            .toList();
    assertEquals(1, candidates.size());
    assertEquals(fight.statistics().jumpCandidates, candidates.size());
    assertEquals(80, candidates.getFirst().offsetMillis(), 1);
    assertEquals(
        JumpResets.Grade.UNAVAILABLE, samples.getLast().grade(), "jump with no recent damage");
    var a = FightAnalytics.of(fight);
    assertEquals(2, a.incoming.size());
    assertEquals("ATTEMPT_CANDIDATE", a.incoming.getFirst().jumpClass());
    assertEquals(1L, a.incoming.getFirst().jumpOffsetTicks());
  }

  @Test
  void aimUsesContactedFaceCoordinate() {
    var a = FightAnalytics.of(Fixtures.sample());
    var noContact = a.hits.get(3);
    assertFalse(noContact.rayContact());
    assertEquals(-1, noContact.aimHorizontal());
    // z = 0 (on the face) so the horizontal coordinate is x.
    assertEquals(.05, a.hits.get(1).aimHorizontal(), 1e-9);
  }

  @Test
  void aggregatePoolsAndReportsMissingAsNaN() {
    var full = Fixtures.sample();
    var noHits = new Fixtures().attackAt(0, attack(1, 3, .5, .5, false, false, true)).finish(1);
    var summaryOnly = Fixtures.sample().summaryOnly();
    var list = List.of(noHits, summaryOnly, full);
    var agg = new Aggregate(list, FightAnalytics::of);
    assertEquals(3, agg.fights);
    assertEquals(2, agg.timelineFights);
    assertEquals(full.statistics().hits * 2, agg.hits);
    assertEquals(full.statistics().attempts * 2 + 1, agg.attempts);
    assertEquals(FightAnalytics.of(full).reach.eligible(), agg.reachValues.length);
    double[] trend = agg.trend(TrendMetric.REACH);
    assertEquals(3, trend.length);
    assertTrue(Double.isNaN(trend[2]), "fight without hits has no reach sample");
    assertFalse(Double.isNaN(trend[0]));
    assertTrue(Double.isNaN(Aggregate.trendValue(noHits, TrendMetric.REACH)));
    assertEquals(0, Aggregate.trendValue(noHits, TrendMetric.ACCURACY));
    var none = new Aggregate(List.of(), FightAnalytics::of);
    assertTrue(Double.isNaN(none.accuracy()));
    assertTrue(Double.isNaN(none.averageReach()));
    assertTrue(Double.isNaN(none.maxReachOrNaN()));
    assertEquals(Format.NONE, Format.percent(none.accuracy()));
  }

  @Test
  void timelineFreeRecordHasNoDerivedSamples() {
    var a = FightAnalytics.of(Fixtures.sample().summaryOnly());
    assertTrue(a.hits.isEmpty());
    assertTrue(a.misses.isEmpty());
    assertTrue(a.incoming.isEmpty());
  }

  @Test
  void historyFilteringAndSorting() {
    var a = withTime(Fixtures.sample(), 100, FightRecord.Outcome.UNKNOWN);
    var b =
        withTime(
            new Fixtures().attackAt(0, attack(1, 3, .5, .5, false, false, true)).finish(1),
            200,
            FightRecord.Outcome.LOSS);
    var c = withTime(Fixtures.sample(), 300, FightRecord.Outcome.INTERRUPTED);
    var all = List.of(c, b, a);
    assertEquals(
        List.of(c, b, a),
        HistoryQuery.apply(all, HistoryQuery.OutcomeFilter.ALL, HistoryQuery.Sort.NEWEST));
    assertEquals(
        List.of(a, b, c),
        HistoryQuery.apply(all, HistoryQuery.OutcomeFilter.ALL, HistoryQuery.Sort.OLDEST));
    assertEquals(
        List.of(b),
        HistoryQuery.apply(all, HistoryQuery.OutcomeFilter.LOSS, HistoryQuery.Sort.NEWEST));
    var byReach =
        HistoryQuery.apply(all, HistoryQuery.OutcomeFilter.ALL, HistoryQuery.Sort.REACH);
    assertEquals(b, byReach.getLast(), "missing reach sorts last");
    var byHits =
        HistoryQuery.apply(all, HistoryQuery.OutcomeFilter.ALL, HistoryQuery.Sort.HITS);
    assertEquals(c, byHits.getFirst(), "ties fall back to newest");
    assertTrue(
        HistoryQuery.apply(all, HistoryQuery.OutcomeFilter.WIN, HistoryQuery.Sort.NEWEST)
            .isEmpty());
  }

  @Test
  void opponentLabelRecordedAndFormatted() {
    var f = Fixtures.sample();
    assertEquals("Husk", f.opponentLabel());
    assertEquals("Husk", Format.opponent(f.opponentLabel(), f.opponent()));
    assertEquals("Entity 11111111", Format.opponent(null, f.opponent()));
    assertEquals("Unknown", Format.opponent(null, null));
  }

  static FightRecord withTime(FightRecord f, long start, FightRecord.Outcome outcome) {
    return new FightRecord(
        f.schemaVersion(),
        UUID.randomUUID().toString(),
        start,
        start + 1,
        f.durationNanos(),
        f.opponent(),
        outcome,
        f.reason(),
        f.statistics(),
        f.events(),
        f.policy(),
        f.evaluations(),
        f.opponentLabel());
  }
}
