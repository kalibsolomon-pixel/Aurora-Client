package dev.phenomena;

import static dev.phenomena.Sim.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.analytics.HistoryQuery;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.fights.FightRecord.Outcome;
import java.util.*;
import org.junit.jupiter.api.Test;

/** History grouped by opponent: your record against each, and the filter that narrows the list. */
class OpponentRecordTest {
  private static FightRecord fight(String target, Outcome outcome) {
    var s = new Sim("unconfigured.test");
    s.attack(1, target, 3, false, false).hurt(1.01, target).tick(20);
    return s.last().corrected(outcome);
  }

  @Test
  void recordsAreCountedPerOpponentMostFoughtFirst() {
    var all =
        List.of(
            fight(B, Outcome.WIN),
            fight(B, Outcome.LOSS),
            fight(B, Outcome.WIN),
            fight(B, Outcome.UNKNOWN),
            fight(C, Outcome.LOSS));
    var opponents = HistoryQuery.opponents(all);
    assertEquals(List.of("PlayerB", "PlayerC"), opponents.stream().map(o -> o.name()).toList());
    var b = opponents.getFirst();
    assertEquals(4, b.recordings());
    assertEquals(2, b.wins());
    assertEquals(1, b.losses());
    assertEquals(1, b.other());
    assertEquals(b, HistoryQuery.against(all, "PlayerB"));
    assertEquals(0, HistoryQuery.against(all, "Nobody").recordings());
  }

  @Test
  void filterKeepsOnlyTheChosenOpponent() {
    var all = List.of(fight(B, Outcome.WIN), fight(C, Outcome.LOSS), fight(B, Outcome.LOSS));
    var shown =
        HistoryQuery.apply(
            all, HistoryQuery.OutcomeFilter.ALL, HistoryQuery.Sort.NEWEST, "PlayerB");
    assertEquals(2, shown.size());
    assertTrue(shown.stream().allMatch(f -> "PlayerB".equals(HistoryQuery.opponent(f))));
    var lossesToB =
        HistoryQuery.apply(
            all, HistoryQuery.OutcomeFilter.LOSS, HistoryQuery.Sort.NEWEST, "PlayerB");
    assertEquals(1, lossesToB.size());
    assertEquals(
        3,
        HistoryQuery.apply(all, HistoryQuery.OutcomeFilter.ALL, HistoryQuery.Sort.NEWEST, null)
            .size());
  }
}
