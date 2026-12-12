package dev.phenomena;

import static dev.phenomena.Sim.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aurora.client.memory.MemoryClipFile;
import com.aurora.client.memory.MemoryLibrary;
import com.aurora.client.pulsar.PulsarMemory;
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
  void coverageFiltersUsePlayableTimeAndCanFindAnOverlappingSessionByName() {
    var fight = fight(B, Outcome.WIN);
    long ms = fight.durationNanos() / 1_000_000;
    assertTrue(ms > 1);
    var at = java.time.Instant.ofEpochMilli(fight.startEpochMillis() + ms);
    record Clip(String name, MemoryClipFile.Meta meta) implements MemoryLibrary.Item {
      public long bytes() { return 1; }
    }
    var older = new Clip("Archive", new MemoryClipFile.Meta("26.2", 776, at, ms, false, null).forFight(fight.id(), 0));
    var partial = new Clip("Half", new MemoryClipFile.Meta("26.3", 777, at, ms / 2, false, null));
    var full = new Clip("Practice", new MemoryClipFile.Meta("26.3", 777, at, ms, false, null));
    List<Clip> library = new ArrayList<>();
    for (var mode : List.of(PulsarMemory.ReplayFilter.NONE, PulsarMemory.ReplayFilter.OTHER,
        PulsarMemory.ReplayFilter.PARTIAL, PulsarMemory.ReplayFilter.FULL)) {
      var index = new PulsarMemory.Index<>(library, 777);
      var catalog = PulsarMemory.catalog(library, 777, index.coverage(List.of(fight)));
      var options = PulsarMemory.ReplayFilter.options(catalog, List.of(fight));
      for (var filter : PulsarMemory.ReplayFilter.values()) {
        boolean expected = filter == PulsarMemory.ReplayFilter.ALL || filter == mode
            || filter == PulsarMemory.ReplayFilter.PLAYABLE && library.size() >= 2;
        assertEquals(expected, filter.accepts(catalog, fight.id()), mode + " in " + filter);
        assertEquals(filter.label + (expected ? " (1)" : " (0)"), options.get(filter.ordinal()));
      }
      if (mode == PulsarMemory.ReplayFilter.FULL) {
        assertEquals("Practice", catalog.labels().get(fight.id()));
        assertEquals(List.of(fight), new HistoryQuery.Search(List.of(fight)).matching("practice win", catalog.searchNames()));
      } else library.add(List.of(older, partial, full).get(library.size()));
    }
  }

  @Test
  void clearingFiltersRestoresAllResultsAndKeepsSortAndUnrelatedScroll() {
    var state = new dev.phenomena.gui.ui.UiState();
    state.setScroll(49);
    state.select(dev.phenomena.gui.ui.UiState.Tab.HISTORY);
    state.setScroll(167);
    state.historyQuery = "missing";
    state.opponent = "PlayerB";
    state.outcome = HistoryQuery.OutcomeFilter.LOSS;
    state.sort = HistoryQuery.Sort.OLDEST;
    state.replayFilter = PulsarMemory.ReplayFilter.PARTIAL;
    state.selectedFight = "id";
    state.clearHistoryFilters();
    assertEquals("", state.historyQuery);
    assertNull(state.opponent);
    assertNull(state.selectedFight);
    assertEquals(HistoryQuery.OutcomeFilter.ALL, state.outcome);
    assertEquals(HistoryQuery.Sort.OLDEST, state.sort);
    assertEquals(PulsarMemory.ReplayFilter.ALL, state.replayFilter);
    assertEquals(0, state.scroll());
    state.select(dev.phenomena.gui.ui.UiState.Tab.OVERVIEW);
    assertEquals(49, state.scroll());
  }

  @Test
  void maskedSearchUsesOnlyTheVisibleAliasAndForgetsPreviousNames() {
    var win = fight(B, Outcome.WIN);
    var search = new HistoryQuery.Search(List.of(win), ignored -> "Opponent 1");
    assertTrue(search.matching("PlayerB").isEmpty());
    assertEquals(List.of(win), search.matching("opponent 1 win"));
    var state = new dev.phenomena.gui.ui.UiState();
    state.opponent = "PlayerB";
    state.historyQuery = "PlayerB";
    state.maskHistory(true);
    assertNull(state.opponent);
    assertEquals("", state.historyQuery);
    state.historyQuery = "Opponent";
    state.maskHistory(true);
    assertEquals("Opponent", state.historyQuery);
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
  void searchCombinesOnlyVisibleTermsBeforeOutcomeAndOpponentFilters() {
    var win = fight(B, Outcome.WIN);
    var loss = fight(B, Outcome.LOSS);
    var other = fight(C, Outcome.WIN);
    var all = List.of(win, loss, other);
    var search = new HistoryQuery.Search(all);
    assertEquals(all, search.matching("  "));
    assertEquals(List.of(win), search.matching("Win   pLaYeRB"));
    String when = dev.phenomena.analytics.Format.historyTime(loss.startEpochMillis());
    assertEquals(List.of(loss), search.matching(when + " loss"));
    assertEquals(List.of(other), HistoryQuery.apply(search.matching("win"),
        HistoryQuery.OutcomeFilter.WIN, HistoryQuery.Sort.NEWEST, "PlayerC"));
    var saved = Map.of(win.id(), "Ice canyon");
    assertEquals(List.of(win), search.matching("clip canyon win", saved));
    assertTrue(search.matching("canyon").isEmpty(), "library changes must not leave stale names in the search index");
    assertTrue(search.matching("unconfigured.test").isEmpty());
    assertTrue(search.matching(win.id()).isEmpty());
  }

  @Test
  void noResultIsSearchableUsingTheSameLabelAsTheFilter() {
    var s = new Sim("unconfigured.test");
    s.attack(1, B, 3, false, false).hurt(1.01, B).tick(20);
    var fight = s.last();
    var search = new HistoryQuery.Search(List.of(fight));
    assertTrue(HistoryQuery.OutcomeFilter.UNKNOWN.accepts(fight));
    assertEquals(List.of(fight), search.matching(HistoryQuery.OutcomeFilter.UNKNOWN.label));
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
