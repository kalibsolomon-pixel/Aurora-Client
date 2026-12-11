package dev.phenomena;

import static dev.phenomena.Sim.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.analytics.Format;
import dev.phenomena.analytics.HistoryQuery;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.fights.FightRecord.Outcome;
import dev.phenomena.combat.fights.Resolution.Classification;
import dev.phenomena.combat.fights.Resolution.Source;
import dev.phenomena.recording.storage.Corrections;
import dev.phenomena.sharing.ReportExporter;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Results you set by hand: applied to loaded copies, never written into recordings. */
class CorrectionsTest {
  @TempDir Path dir;

  private static FightRecord inferredWin() {
    var s = new Sim("unconfigured.test");
    s.hit(1).hit(2).death(2.5, B).tick(7);
    assertEquals(Classification.INFERRED_WIN, s.last().resolution().classification());
    return s.last();
  }

  @Test
  void correctionKeepsAndRestoresTheRecordingsOwnResult() {
    var f = inferredWin();
    var lost = f.corrected(Outcome.LOSS);
    assertEquals(Outcome.LOSS, lost.outcome());
    assertEquals(Classification.SET_LOSS, lost.resolution().classification());
    assertEquals(Source.CORRECTED, lost.resolution().source());
    assertSame(f.resolution(), lost.resolution().original());
    assertEquals("Loss (set by you)", Format.result(lost));

    var draw = lost.corrected(Outcome.DRAW);
    assertSame(f.resolution(), draw.resolution().original(), "one level of correction only");
    assertEquals("Draw (set by you)", Format.result(draw));

    var restored = draw.corrected(null);
    assertEquals(f.resolution(), restored.resolution());
    assertEquals(Outcome.WIN, restored.outcome());
    assertEquals(f.summaryOnly().resolution(), restored.summaryOnly().resolution());
    assertSame(f.resolution(), lost.summaryOnly().resolution().original());
  }

  @Test
  void historyFiltersSeeTheResultYouSet() {
    var lost = inferredWin().corrected(Outcome.LOSS);
    var shown =
        HistoryQuery.apply(
            List.of(lost), HistoryQuery.OutcomeFilter.LOSS, HistoryQuery.Sort.values()[0]);
    assertEquals(1, shown.size());
  }

  @Test
  void correctionsRoundTripAndSkipInvalidEntries() throws Exception {
    var f = inferredWin();
    var c = new Corrections();
    var file = dir.resolve("corrections.json");
    Corrections.write(file, c.set(f.id(), Outcome.LOSS));
    Files.writeString(
        file,
        Files.readString(file)
            .replace("\"results\": {", "\"results\": {\"not-an-id\": \"WIN\", \"" + UUID.randomUUID() + "\": \"MAYBE\","));
    var read = Corrections.read(file);
    assertEquals(Map.of(f.id(), Outcome.LOSS), read);
    var loaded = new Corrections();
    loaded.replaceAll(read);
    assertEquals(Outcome.LOSS, loaded.apply(f).outcome());
    assertEquals(Map.of(), loaded.set(f.id(), null));
    assertSame(f, loaded.apply(f));
  }

  @Test
  void unreadableCorrectionsAreBackedUp() throws Exception {
    var file = dir.resolve("corrections.json");
    Files.writeString(file, "{not json");
    assertThrows(java.io.IOException.class, () -> Corrections.read(file));
    try (var files = Files.list(dir)) {
      assertTrue(files.anyMatch(p -> p.getFileName().toString().contains(".corrupt-")));
    }
    assertEquals("{not json", Files.readString(file));
  }

  @Test
  void anonymizedExportKeepsTheOriginalResult() {
    var lost = inferredWin().corrected(Outcome.LOSS);
    var shared = ReportExporter.prepare(lost, ReportExporter.Options.DEFAULT);
    assertEquals(Classification.SET_LOSS, shared.resolution().classification());
    assertNotNull(shared.resolution().replaced());
    assertEquals(Classification.INFERRED_WIN, shared.resolution().original().classification());
  }
}
