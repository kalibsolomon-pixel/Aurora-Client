package com.aurora.client.pulsar;

import static org.junit.jupiter.api.Assertions.*;

import com.aurora.client.memory.MemoryClipFile;
import com.aurora.client.memory.MemoryLibrary;
import dev.phenomena.analytics.FightAnalytics;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Which saved Memory clip shows a Pulsar recording, and where in it the fight starts. */
class PulsarMemoryTest {
    private static final long T = Instant.parse("2026-12-10T12:00:00Z").toEpochMilli();

    private record Clip(String name, MemoryClipFile.Meta meta) implements MemoryLibrary.Item {
        @Override public long bytes() { return 1; }
    }

    @Test void attackFiltersKeepTheExactSourceAndSelectionThroughPagingAndChartJumps() {
        var moments = new java.util.ArrayList<PulsarMemory.Moment>();
        var outcomes = PulsarMemory.Outcome.values();
        int size = 1000 * outcomes.length;
        for (int i = 0; i < size; i++)
            moments.add(new PulsarMemory.Moment(i / outcomes.length, i, i, outcomes[i % outcomes.length], Double.NaN, i));
        var attacks = new PulsarMemory.AttackIndex(moments);
        assertEquals(size, attacks.size(null));
        for (var outcome : outcomes) {
            assertEquals(1000, attacks.size(outcome));
            for (int i = 0; i < attacks.size(outcome); i++) {
                int source = attacks.source(outcome, i);
                assertEquals(outcome, moments.get(source).outcome());
                assertEquals(i, attacks.position(outcome, source));
                assertEquals(source, attacks.position(null, source));
            }
        }
        var state = new dev.phenomena.gui.ui.UiState();
        state.openFight("long");
        state.filterAttacks(attacks, PulsarMemory.Outcome.EMPTY);
        int lastHit = size - outcomes.length;
        state.watchAttack(attacks, lastHit + 1);
        assertEquals(PulsarMemory.Outcome.EMPTY, state.attackFilter());
        assertEquals(996, state.firstAttack(1000, 4));
        assertEquals(lastHit + 1, state.watchedAttack());
        state.watchAttack(attacks, lastHit);
        assertNull(state.attackFilter());
        assertEquals(lastHit / 4 * 4, state.firstAttack(size, 4));
        state.filterAttacks(attacks, PulsarMemory.Outcome.HIT);
        assertEquals(999, state.firstAttack(1000, 3));
        state.reconcileAttacks(new PulsarMemory.AttackIndex(moments.subList(1, moments.size())));
        assertEquals(-1, state.watchedAttack());
        state.openFight("other");
        assertNull(state.attackFilter());
        assertEquals(-1, state.watchedAttack());
        assertEquals(0, state.firstAttack(1000, 3));
    }

    @Test void indexedLookupAgreesWithAScanAcrossOverlapsPausesAndDedicatedClips() {
        var items = new java.util.ArrayList<Clip>();
        var random = new java.util.Random(483);
        for (int i = 0; i < 500; i++) {
            long stamp = T + random.nextInt(600) * 1000L;
            long duration = 3_000 + random.nextInt(45_000);
            Clip item = i % 2 == 0 ? clip("clip" + i, stamp, duration) : recording("rec" + i, stamp, duration);
            if (i % 7 == 0) item = new Clip(item.name(), item.meta().forFight("f" + i, 0));
            items.add(item);
        }
        items.add(new Clip("pause", new MemoryClipFile.Meta("26.3", 777, Instant.ofEpochMilli(T), 120_000,
                false, null, MemoryClipFile.KIND_RECORDING, 1, List.of(), 0,
                List.of(new MemoryClipFile.Span(0, 10_000), new MemoryClipFile.Span(30_000, 120_000)))));
        items.add(new Clip("trim", items.getFirst().meta().asTrim(0)));
        items.add(new Clip("other", new MemoryClipFile.Meta("26.2", 776, Instant.ofEpochMilli(T), 800_000, false, null)));
        var index = new PulsarMemory.Index<>(items, 777);
        for (int i = 0; i < 1000; i++) {
            long start = T + random.nextInt(750_000) - 75_000;
            long end = start + (i % 4 == 0 ? 0 : random.nextInt(70_000));
            String fight = i % 2 == 0 ? null : "f" + (i % 500);
            var best = PulsarMemory.find(items, start, end, 777, fight);
            assertEquals(best, index.find(start, end, fight));
            assertEquals(best, index.matches(start, end, fight).stream().findFirst().orElse(null));
        }
    }

    @Test void pickerRetainsEveryPlayableAlternativeInRankOrderWithIndividualOffsets() {
        Clip early = recording("earlier", T - 5_000, 7_000);
        Clip late = recording("later", T + 3_000, 2_000);
        Clip first = recording("first", T, 5_000);
        Clip second = recording("second", T, 5_000);
        var saved = recording("saved", T + 5_000, 5_000).meta();
        Clip dedicated = new Clip("our fight", saved.forFight("ours", 0));
        Clip another = new Clip("other fight", saved.forFight("theirs", 0));
        Clip trimmed = new Clip("copy", first.meta().asTrim(0));
        Clip paused = new Clip("paused", new MemoryClipFile.Meta("26.3", 777, Instant.ofEpochMilli(T - 10_000),
                20_000, false, null, MemoryClipFile.KIND_RECORDING, 1, List.of(), 0,
                List.of(new MemoryClipFile.Span(0, 9_000), new MemoryClipFile.Span(15_000, 20_000))));
        var index = new PulsarMemory.Index<>(List.of(early, first, trimmed, second, dedicated, late, another, paused), 777);
        var choices = index.matches(T, T + 5_000, "ours");
        assertEquals(List.of(dedicated, first, second, late, early), choices.stream().map(PulsarMemory.Match::item).toList());
        assertEquals(2_000, choices.getLast().offsetMs());
        assertEquals(0, choices.get(3).offsetMs());
        assertEquals(2_000, choices.get(3).overlapMs());
        assertEquals(index.find(T, T + 5_000, "ours"), choices.getFirst());
    }

    @Test void indexedSearchNearTheEndOfManyPausesSumsOnlyRecordedTime() {
        var spans = new java.util.ArrayList<MemoryClipFile.Span>();
        for (int i = 0; i < 2_000; i++) spans.add(new MemoryClipFile.Span(i * 1000L + 100, i * 1000L + 700));
        var item = new Clip("pauses", new MemoryClipFile.Meta("26.3", 777, Instant.ofEpochMilli(T), 2_000_000,
                false, null, MemoryClipFile.KIND_RECORDING, 1, List.of(), 0, spans));
        var index = new PulsarMemory.Index<>(List.of(item), 777);
        assertNull(index.find(T + 1_998_700, T + 1_999_100, null));
        var tail = index.find(T + 1_998_600, T + 1_999_400, null);
        assertEquals(400, tail.overlapMs());
        assertEquals(1_998_000, tail.offsetMs());
    }

    @Test void indexPreservesLibraryOrderOnExactTiesAndSkipsUnrepresentableDates() {
        var first = clip("first", T, 8_000);
        var second = clip("second", T, 12_000);
        var bad = new Clip("bad", new MemoryClipFile.Meta("26.3", 777, Instant.MAX, 5_000, true, null));
        var index = new PulsarMemory.Index<>(List.of(first, bad, second), 777);
        assertSame(first, index.find(T - 3_000, T, null).item());
        assertNull(index.find(T, T, null));
        assertNull(new PulsarMemory.Index<>(List.of(bad), 777).find(T, T + 1, null));
    }

    @Test void unrelatedClipsDoNotRequireMetadataReadsPerSelection() {
        class Counted implements MemoryLibrary.Item {
            static int reads;
            final Clip clip;
            Counted(Clip clip) { this.clip = clip; }
            public long bytes() { return 1; }
            public String name() { return clip.name(); }
            public MemoryClipFile.Meta meta() { reads++; return clip.meta(); }
        }
        var items = new java.util.ArrayList<Counted>();
        items.add(new Counted(recording("whole session", T, 100_000_000)));
        for (int i = 0; i < 4096; i++) items.add(new Counted(clip("clip", T + i * 20_000L, 10_000)));
        var index = new PulsarMemory.Index<>(items, 777);
        Counted.reads = 0;
        assertEquals("whole session", index.find(T + 81_902_000, T + 81_905_000, null).item().name());
        assertTrue(Counted.reads < 10, "Only the overlapping recording should be inspected");
    }

    @Test void automaticClipLabelsKeepFileAndReadableTimesSearchable() {
        var entry = new Clip("2026-12-12_03.59.23 manual session", clip("", T, 5_000).meta().forFight("id", T));
        var alternate = new Clip("Icy ravine", entry.meta());
        var library = PulsarMemory.catalog(List.of(entry, alternate), 777);
        assertTrue(library.searchNames().get("id").contains("Icy ravine"));
        assertEquals("Manual session · Saved 03:59:23", library.labels().get("id"));
        assertTrue(library.searchNames().get("id").contains(entry.name()));
        assertTrue(library.searchNames().get("id").contains("03:59:23"));
    }

    @Test void catalogUsesVisibleClipNamesForBothPlayableAndIncompatibleFiles() {
        var entry = new MemoryLibrary.Item() {
            public String name() { return "vs PlayerB"; }
            public String displayName() { return "fight"; }
            public MemoryClipFile.Meta meta() { return clip(name(), T, 5_000).meta().forFight("id", T); }
            public long bytes() { return 1; }
        };
        assertEquals("fight", PulsarMemory.catalog(List.of(entry), 777).labels().get("id"));
        assertEquals("MC 26.3 · fight", PulsarMemory.catalog(List.of(entry), 888).labels().get("id"));
    }

    private static Clip clip(String name, long savedAt, long durationMs) {
        return new Clip(name, new MemoryClipFile.Meta("26.3", 777, Instant.ofEpochMilli(savedAt), durationMs, true, null));
    }

    private static Clip recording(String name, long startedAt, long durationMs) {
        return new Clip(name, new MemoryClipFile.Meta("26.3", 777, Instant.ofEpochMilli(startedAt), durationMs, true, null)
                .asRecording(1));
    }

    private static FightAnalytics.Hit hit(double at) {
        return new FightAnalytics.Hit(0, at, at + 0.25, 2, false, 0, 0, null, "", null, 0, null);
    }

    @Test void attacksUseSwingTimesInChronologicalOrderAndStayInsideTheClip() {
        var meta = clip("highlight", T, 5_000).meta().forFight("fight", 18_000);
        var miss = new FightAnalytics.Miss(0, 1.25, false, false, -1, false, 0, 0);
        var moments = PulsarMemory.moments(meta, T - 6_000, List.of(hit(3.25), hit(0.95), hit(6), hit(6.1)),
                List.of(miss));
        assertEquals(List.of(1250L, 3250L, 6000L), moments.stream().map(PulsarMemory.Moment::fightMs).toList());
        assertEquals(List.of(0L, 1250L, 4000L), moments.stream().map(PulsarMemory.Moment::offsetMs).toList());
        assertEquals(PulsarMemory.Outcome.UNCONFIRMED, moments.getFirst().outcome());
        var flags = PulsarMemory.reviewMarkers(moments);
        assertEquals(List.of(250L, 2250L, 5000L), flags.stream().map(m -> m.timeMs()).toList());
        assertEquals("Unconfirmed", flags.getFirst().label());
        assertTrue(flags.getLast().label().startsWith("Hit"));
        assertTrue(Double.isNaN(moments.getFirst().reach()));
        assertEquals(PulsarMemory.Outcome.HIT, moments.getLast().outcome());
    }

    @Test void inspectionKeepsUncoveredSwingsAndOnlyMarksPlayableOnes() {
        var hits = List.of(hit(1), hit(9));
        var block = new FightAnalytics.Blocked(2, 3.35);
        var empty = new FightAnalytics.Miss(3, 2, true, false, -1, false, 0, 0);
        var all = PulsarMemory.attacks(null, T, hits, List.of(empty), List.of(block));
        assertEquals(4, all.size());
        assertTrue(all.stream().noneMatch(PulsarMemory.Moment::playable));
        assertTrue(PulsarMemory.reviewMarkers(all).isEmpty());
        var partial = PulsarMemory.attacks(recording("partial", T, 5000).meta(), T, hits, List.of(empty), List.of(block));
        assertEquals(all.stream().map(PulsarMemory.Moment::sequence).toList(),
                partial.stream().map(PulsarMemory.Moment::sequence).toList());
        assertEquals(PulsarMemory.Outcome.BLOCKED, partial.get(2).outcome());
        assertFalse(partial.getLast().playable());
        var flags = PulsarMemory.reviewMarkers(partial);
        assertEquals(3, flags.size());
        assertEquals(3350, flags.getLast().timeMs());
        assertEquals(com.aurora.client.memory.MemoryTimeline.Cue.BLOCKED, flags.getLast().cue());
    }

    @Test void attacksDuringSetupAndPausesAreHiddenAndTheLeadInStopsAtResume() {
        var meta = new MemoryClipFile.Meta("26.3", 777, Instant.ofEpochMilli(T), 20_000, false, null,
                MemoryClipFile.KIND_RECORDING, 1, List.of(), 0,
                List.of(new MemoryClipFile.Span(2_000, 7_000), new MemoryClipFile.Span(15_000, 20_000)));
        var empty = new FightAnalytics.Miss(0, 15.5, true, true, 2.7, false, 0, 0);
        var moments = PulsarMemory.moments(meta, T, List.of(hit(1.9), hit(2), hit(7), hit(10), hit(14.99),
                hit(18), hit(Double.NaN)), List.of(empty));
        assertEquals(List.of(0L, 4000L, 13000L, 15000L), moments.stream().map(PulsarMemory.Moment::offsetMs).toList());
        assertEquals(PulsarMemory.Outcome.EMPTY, moments.get(2).outcome());
        assertEquals(2.7, moments.get(2).reach());
        assertTrue(PulsarMemory.moments(meta.asTrim(5_000), T, List.of(hit(3)), List.of()).isEmpty());
    }

    @Test void chartPicksOnlyAnExactPlayableSwingAndDistinguishesOverlappingSeries() {
        var meta = clip("fight", T, 5_000).meta();
        var miss = new FightAnalytics.Miss(4, 3, false, true, 2.3, false, 0, 0);
        var empty = new FightAnalytics.Miss(2, 3.0001, true, false, -1, false, 0, 0);
        var moments = PulsarMemory.moments(meta, T - 5_000, List.of(hit(3), hit(3.1), hit(1)), List.of(miss, empty));
        assertEquals(0, PulsarMemory.momentIndex(moments, 1, 0));
        assertEquals(1, PulsarMemory.momentIndex(moments, 3, 0));
        assertEquals(2, PulsarMemory.momentIndex(moments, 3.0001, 2));
        assertEquals(3, PulsarMemory.momentIndex(moments, 3, 4));
        assertEquals(4, PulsarMemory.momentIndex(moments, 3.1, 0));
        assertEquals(-1, PulsarMemory.momentIndex(moments, 3.1, 4));
        assertEquals(-1, PulsarMemory.momentIndex(moments, 3.01, 0));
        assertEquals(-1, PulsarMemory.momentIndex(moments, Double.NaN, 0));
        assertEquals(-1, PulsarMemory.momentIndex(List.of(), 0, 1));
    }

    @Test void fixedLengthBufferSavesHaveKnownEndTimesButTheirEditorCopiesDoNot() {
        var meta = clip("short", T, 15_000).meta().forWindow(80_000);
        var saved = new Clip("short", meta);
        assertEquals(7_000, PulsarMemory.find(List.of(saved), T - 5_000, T).offsetMs());
        assertNull(PulsarMemory.find(List.of(saved), T - 30_000, T - 16_000));
        assertNull(PulsarMemory.find(List.of(new Clip("trim", meta.asTrim(82_000))), T - 5_000, T));
        assertNull(PulsarMemory.find(List.of(new Clip("trim", meta.asTrim(0))), T - 5_000, T));
    }

    @Test
    void clipSavedAfterTheFightOpensJustBeforeIt() {
        // Saved at T with 120 s of buffer: it covers T-120 s to T. The fight ran from T-60 s for 10 s.
        var m = PulsarMemory.find(List.of(clip("buffer", T, 120_000)), T - 60_000, T - 50_000);
        assertNotNull(m);
        assertEquals(60_000 - PulsarMemory.LEAD_IN_MS, m.offsetMs());
    }

    @Test
    void recordingsStartWhenTheyWereStarted() {
        var m = PulsarMemory.find(List.of(recording("rec", T, 600_000)), T + 30_000, T + 40_000);
        assertEquals(30_000 - PulsarMemory.LEAD_IN_MS, m.offsetMs());
        var early = PulsarMemory.find(List.of(recording("rec", T, 600_000)), T + 1_000, T + 5_000);
        assertEquals(0, early.offsetMs(), "lead-in never goes before the first frame");
    }

    @Test
    void theClipShowingMostOfTheFightWins() {
        var partial = clip("partial", T - 55_000, 30_000); // covers T-85..T-55: 5 s of the fight
        var whole = clip("whole", T, 120_000);
        var m = PulsarMemory.find(List.of(partial, whole), T - 60_000, T - 50_000);
        assertEquals("whole", m.item().name());
    }

    @Test
    void historyFindsDedicatedClipsFromOtherVersionsButPrefersLocalCopiesInEitherOrder() {
        var older = new Clip("ice", new MemoryClipFile.Meta("26.2", 776,
                Instant.ofEpochMilli(T), 10_000, true, null).forFight("a", 12_000));
        var local = new Clip("ice again", clip("current", T, 10_000).meta().forFight("a", 12_000));
        var library = PulsarMemory.catalog(List.of(older, clip("unrelated", T, 10_000)), 777);
        assertEquals(java.util.Map.of("a", "MC 26.2 · ice"), library.labels());
        assertSame(older, library.incompatible().get("a"));
        for (var files : List.of(List.of(older, local), List.of(local, older))) {
            var both = PulsarMemory.catalog(files, 777);
            assertEquals("ice again", both.labels().get("a"));
            assertTrue(both.incompatible().isEmpty());
        }
    }

    @Test
    void incompatibleFilesCannotDisplaceAPlayablePartialReplay() {
        var partial = clip("opening", T - 55_000, 30_000);
        var wrong = new Clip("old version", new MemoryClipFile.Meta("26.2", 776,
                Instant.ofEpochMilli(T), 120_000, true, null));
        var items = List.of(wrong, partial);
        var match = PulsarMemory.find(items, T - 60_000, T - 50_000, 777);
        assertSame(partial, match.item());
        assertEquals(5_000, match.overlapMs());
        assertFalse(match.covers(10_000));
        assertTrue(PulsarMemory.find(items, T - 60_000, T - 50_000, 776).covers(10_000));
        assertNull(PulsarMemory.find(items, T - 60_000, T - 50_000, 775));
    }

    @Test
    void aSavedHighlightStaysWithItsOwnFightAfterRename() {
        var exact = new Clip("practice", clip("highlight", T, 10_000).meta().forFight("round-a", 18_000));
        var other = new Clip("other", clip("next", T + 500, 10_000).meta().forFight("round-b", 18_500));
        var longer = clip("recent", T + 1000, 120_000);
        var match = PulsarMemory.find(List.of(longer, exact, other), T - 7000, T - 1000, 777, "round-a");
        assertSame(exact, match.item());
        assertTrue(match.covers(6000));
        assertEquals(0, match.offsetMs());
        assertNull(PulsarMemory.find(List.of(other), T - 7000, T - 1000, 777, "round-a"));
        assertNull(PulsarMemory.find(List.of(exact), T - 7000, T - 1000, 776, "round-a"));
    }

    @Test
    void aFightClipReachesBackToJustBeforeTheFight() {
        assertEquals(45_000 + PulsarMemory.LEAD_IN_MS, PulsarMemory.fightClipMs(T - 45_000, T));
        assertEquals(PulsarMemory.LEAD_IN_MS, PulsarMemory.fightClipMs(T + 1_000, T), "a clock step back never goes negative");
        // A clip cut that long reaches the fight's start with the same lead-in Watch in Memory uses.
        var cut = clip("cut", T, PulsarMemory.fightClipMs(T - 45_000, T));
        assertEquals(0, PulsarMemory.find(List.of(cut), T - 45_000, T).offsetMs());
    }

    private static dev.phenomena.combat.events.CombatEvent event(long seq, double s,
            dev.phenomena.combat.events.CombatEvent.Kind kind) {
        return new dev.phenomena.combat.events.CombatEvent(seq, (long) (s * 1e9), kind, "local", "B",
                dev.phenomena.combat.events.Confidence.OBSERVED, null, "test");
    }

    @Test
    void aFightEndsAtItsLastActionNotItsLastMovement() {
        var events = List.of(
                event(1, 1, dev.phenomena.combat.events.CombatEvent.Kind.ATTACK),
                event(2, 1.01, dev.phenomena.combat.events.CombatEvent.Kind.HURT),
                event(3, 2, dev.phenomena.combat.events.CombatEvent.Kind.DAMAGE_IN),
                event(4, 2.5, dev.phenomena.combat.events.CombatEvent.Kind.DEATH),
                event(5, 6, dev.phenomena.combat.events.CombatEvent.Kind.MOTION),
                event(6, 9, dev.phenomena.combat.events.CombatEvent.Kind.VELOCITY));
        assertEquals(2_500_000_000L, PulsarMemory.lastActionNanos(events));
        assertEquals(-1, PulsarMemory.lastActionNanos(List.of(event(1, 3, dev.phenomena.combat.events.CombatEvent.Kind.MOTION))));
    }

    @Test
    void clipsElsewhereInTimeAndTrimmedCopiesAreNotUsed() {
        assertNull(PulsarMemory.find(List.of(clip("old", T - 3_600_000, 120_000)), T - 60_000, T - 50_000));
        var trimmed = new Clip("trim", clip("buffer", T, 120_000).meta().asTrim(5_000));
        assertNull(PulsarMemory.find(List.of(trimmed), T - 60_000, T - 50_000));
        assertNull(PulsarMemory.find(List.of(), T, T + 1));
    }
}
