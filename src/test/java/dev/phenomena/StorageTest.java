package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.combat.events.*;
import dev.phenomena.combat.fights.*;
import dev.phenomena.combat.metrics.*;
import dev.phenomena.combat.tracking.*;
import dev.phenomena.config.Config;
import dev.phenomena.recording.storage.*;
import dev.phenomena.sharing.ReportExporter;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class StorageTest {
  @TempDir Path dir;

  FightRecord sample(long time) {
    return new FightRecord(
        1,
        UUID.randomUUID().toString(),
        time,
        time + 1000,
        1_000_000_000L,
        "private-opponent",
        FightRecord.Outcome.UNKNOWN,
        "test",
        new Statistics(),
        List.of());
  }

  @Test
  void lookupTracksTheLoadedFileAndFallsBackWhenItsFolderChanges() throws Exception {
    var fight = sample(7);
    var nested = Files.createDirectories(dir.resolve("training"));
    var file = nested.resolve(fight.id() + ".json");
    AtomicJson.write(file, fight);
    try (var store = new FightStore(dir, message -> fail(message))) {
      assertEquals(1, store.readAll().size());
      assertEquals(file, store.recordingFile(fight.id()));
      var renamed = Files.move(nested, dir.resolve("renamed"));
      assertEquals(renamed.resolve(file.getFileName()), store.recordingFile(fight.id()));
      assertEquals(fight.id(), store.readOne(fight.id()).id());
      var done = new java.util.concurrent.CountDownLatch(1);
      store.delete(fight.id(), done::countDown);
      assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS));
      assertTrue(store.readAll().isEmpty());
    }
  }

  @Test
  void roundtripAndRetention() throws Exception {
    List<String> errors = new ArrayList<>();
    try (var store = new FightStore(dir, errors::add)) {
      var one = sample(1);
      var two = sample(2);
      store.save(one, 1, 1_000_000);
      store.save(two, 1, 1_000_000);
      assertTrue(store.await(5000));
      var loaded = store.readAll();
      assertEquals(1, loaded.size());
      assertEquals(two.id(), loaded.getFirst().id());
      assertTrue(errors.isEmpty());
    }
  }

  @Test
  void unsupportedAndCorruptPreserved() throws Exception {
    Files.writeString(dir.resolve("future.json"), "{schemaVersion:99}");
    Files.writeString(dir.resolve("bad.json"), "{");
    List<String> errors = new ArrayList<>();
    try (var store = new FightStore(dir, errors::add)) {
      assertTrue(store.readAll().isEmpty());
      assertEquals(2, errors.size());
      assertTrue(Files.exists(dir.resolve("future.json")));
      assertTrue(Files.exists(dir.resolve("bad.json")));
    }
  }

  @Test
  void atomicWriteLeavesNoTemporaryFiles() throws Exception {
    var p = dir.resolve("report.json");
    AtomicJson.write(p, sample(1));
    AtomicJson.write(p, sample(2));
    try (var files = Files.list(dir)) {
      assertEquals(1, files.count());
    }
    assertEquals(2, FightStore.decode(Files.readString(p)).startEpochMillis());
  }

  @Test
  void exportIsPortableAndAnonymized() throws Exception {
    ReportExporter.export(dir, sample(1), true);
    String html = Files.readString(dir.resolve("index.html"));
    assertTrue(html.contains("Aurora Pulsar Fight Report"));
    assertFalse(html.contains("private-opponent"));
    assertFalse(html.contains(ReportExporter.PLACEHOLDER));
    assertFalse(Files.readString(dir.resolve("report.json")).contains("private-opponent"));
  }

  @Test
  void exportScriptBreakoutEscaped() throws Exception {
    var f = sample(1);
    var injection =
        new FightRecord(
            1,
            f.id(),
            1,
            2,
            1,
            "</script><script>alert(1)</script>",
            f.outcome(),
            "</script>",
            f.statistics(),
            List.of());
    ReportExporter.export(dir, injection, false);
    String html = Files.readString(dir.resolve("index.html"));
    assertFalse(html.contains("<script>alert(1)"));
  }

  @Test
  void rawStreamRecalculatesStats() throws Exception {
    var config = new Config();
    List<FightRecord> records = new ArrayList<>();
    var first = new CombatEngine(config, records::add);
    first.keepUnexchanged = true;
    var a = new CombatEvent.Attack(2.5, .5, .5, 0, true);
    first.accept(
        new CombatEvent(
            1, 1, CombatEvent.Kind.ATTACK, "local", "target", Confidence.OBSERVED, a, ""));
    first.accept(
        new CombatEvent(
            2,
            50_000_000,
            CombatEvent.Kind.HURT,
            "local",
            "target",
            Confidence.CONFIRMED,
            null,
            "local-melee-source"));
    first.finish(100_000_000, FightRecord.Outcome.UNKNOWN, "test");
    var saved = FightStore.decode(AtomicJson.GSON.toJson(records.getFirst()));
    var replay = new CombatEngine(config, f -> {});
    saved.events().forEach(replay::accept);
    replay.finish(100_000_000, FightRecord.Outcome.UNKNOWN, "replay");
    assertEquals(
        AtomicJson.GSON.toJson(saved.statistics()), AtomicJson.GSON.toJson(replay.stats()));
  }

  @Test
  void deleteLimitedToUuid() throws Exception {
    List<String> errors = new ArrayList<>();
    try (var store = new FightStore(dir, errors::add)) {
      Files.writeString(dir.resolve("keep.txt"), "keep");
      store.delete("../keep.txt", () -> fail("Should not delete"));
      assertTrue(store.await(5000));
      assertEquals("keep", Files.readString(dir.resolve("keep.txt")));
      assertEquals(1, errors.size());
    }
  }

  /**
   * A schema 5 recording written before the reach/aim/jump-reset simplification: retired event
   * kinds (crit, health, teleport, sprint, jump input), attack timing and cooldown fields, combo
   * and momentum evaluations and statistics all decode, and the kept numbers read unchanged.
   */
  @Test
  void recordingWithRetiredMeasurementsStillDecodes() throws Exception {
    String box = "{\"minX\":-0.3,\"minY\":0,\"minZ\":2.7,\"maxX\":0.3,\"maxY\":1.8,\"maxZ\":3.3}";
    String eye = "{\"x\":0,\"y\":1.62,\"z\":0}";
    String region =
        "{\"nearest\":{\"x\":0,\"y\":1.62,\"z\":2.7},\"ideal\":{\"x\":0,\"y\":1.5,\"z\":2.7},"
            + "\"idealRadius\":0.2,\"goodRadius\":0.4,\"peripheralRadius\":0.6,\"reachable\":true}";
    java.util.function.BiFunction<Double, String, String> attack =
        (reach, grade) ->
            "{\"cooldown\":1.0,\"reach\":" + reach + ",\"aimX\":0.5,\"aimY\":0.7,\"aimZ\":0.0,"
                + "\"sprinting\":true,\"criticalConditions\":false,\"rayContact\":true,"
                + "\"measurement\":{\"weapon\":\"minecraft:diamond_sword;slot=0;attributes=0\","
                + "\"attackSpeed\":1.6,\"cooldownTicks\":12.5,"
                + "\"timing\":{\"grade\":\"PERFECT\",\"intervalTicks\":13,\"expectedTicks\":12.5},"
                + "\"eye\":" + eye + ",\"box\":" + box + ",\"idealRegion\":" + region
                + ",\"aimQuality\":\"" + grade + "\",\"mode\":\"MELEE_ATTEMPT\"}}";
    String target = "11111111-2222-3333-4444-555555555555";
    String[] events = {
      "{\"sequence\":1,\"nanoTime\":1000000000,\"kind\":\"SPRINT\",\"actor\":\"local\","
          + "\"confidence\":\"OBSERVED\",\"detail\":\"true\",\"clientTick\":20}",
      "{\"sequence\":2,\"nanoTime\":1050000000,\"kind\":\"ATTACK\",\"actor\":\"local\",\"target\":\""
          + target + "\",\"confidence\":\"OBSERVED\",\"attack\":" + attack.apply(2.95, "GOOD")
          + ",\"detail\":\"test\",\"clientTick\":21,\"context\":{\"targetBlocking\":false,"
          + "\"targetFacing\":false}}",
      "{\"sequence\":3,\"nanoTime\":1060000000,\"kind\":\"HURT\",\"actor\":\"local\",\"target\":\""
          + target + "\",\"confidence\":\"CONFIRMED\",\"detail\":\"local-melee-source\","
          + "\"clientTick\":21}",
      "{\"sequence\":4,\"nanoTime\":1070000000,\"kind\":\"CRIT\",\"target\":\"" + target
          + "\",\"confidence\":\"CONFIRMED\",\"detail\":\"crit\",\"clientTick\":21,"
          + "\"context\":{\"subject\":\"opponent\"}}",
      "{\"sequence\":5,\"nanoTime\":1500000000,\"kind\":\"ATTACK\",\"actor\":\"local\",\"target\":\""
          + target + "\",\"confidence\":\"OBSERVED\",\"attack\":" + attack.apply(3.4, "PERIPHERAL")
          + ",\"detail\":\"test\",\"clientTick\":30}",
      "{\"sequence\":6,\"nanoTime\":2000000000,\"kind\":\"ATTACK\",\"actor\":\"local\",\"target\":\""
          + target + "\",\"confidence\":\"OBSERVED\",\"attack\":" + attack.apply(2.8, "IDEAL")
          + ",\"detail\":\"test\",\"clientTick\":40}",
      "{\"sequence\":7,\"nanoTime\":2030000000,\"kind\":\"SHIELD\",\"confidence\":\"OBSERVED\","
          + "\"detail\":\"shield\",\"clientTick\":40,\"context\":{\"shield\":\"BLOCK\","
          + "\"subject\":\"opponent\",\"distance\":0.8}}",
      "{\"sequence\":8,\"nanoTime\":3000000000,\"kind\":\"DAMAGE_IN\",\"actor\":\"" + target
          + "\",\"target\":\"local\",\"confidence\":\"CONFIRMED\",\"detail\":\"in\","
          + "\"clientTick\":60,\"context\":{\"attribution\":\"OPPONENT_DIRECT\",\"ground\":true,"
          + "\"sprinting\":false,\"movementValid\":true}}",
      "{\"sequence\":9,\"nanoTime\":3001000000,\"kind\":\"JUMP_INPUT\",\"actor\":\"local\","
          + "\"confidence\":\"OBSERVED\",\"detail\":\"jump pressed\",\"clientTick\":60}",
      "{\"sequence\":10,\"nanoTime\":3002000000,\"kind\":\"JUMP\",\"actor\":\"local\","
          + "\"confidence\":\"OBSERVED\",\"detail\":\"jump\",\"clientTick\":60}",
      "{\"sequence\":11,\"nanoTime\":3010000000,\"kind\":\"HEALTH\",\"actor\":\"local\","
          + "\"confidence\":\"OBSERVED\",\"detail\":\"health\",\"clientTick\":60,"
          + "\"context\":{\"health\":17.0,\"absorption\":0.0}}",
      "{\"sequence\":12,\"nanoTime\":3500000000,\"kind\":\"TELEPORT\",\"actor\":\"local\","
          + "\"confidence\":\"OBSERVED\",\"detail\":\"teleport\",\"clientTick\":70,"
          + "\"context\":{\"distance\":20.0}}"
    };
    String json =
        "{\"schemaVersion\":5,\"id\":\"" + UUID.randomUUID() + "\",\"startEpochMillis\":1,"
            + "\"endEpochMillis\":5000,\"durationNanos\":4000000000,\"opponent\":\"" + target
            + "\",\"outcome\":\"WIN\",\"reason\":\"test\",\"statistics\":{"
            + "\"measurementVersion\":1,\"totalInputs\":3,\"uniqueAttacks\":3,"
            + "\"attackCanonicalIds\":{\"2\":2,\"5\":5,\"6\":6},\"attackSamples\":{\"2\":2,\"5\":5,\"6\":6},"
            + "\"attackClassifications\":{\"2\":\"HIT\",\"5\":\"UNRESOLVED\",\"6\":\"SHIELD_BLOCK\"},"
            + "\"attackTimings\":{\"2\":{\"grade\":\"OPENER\",\"intervalTicks\":0,\"expectedTicks\":12.5}},"
            + "\"exchangeTimeoutSeconds\":3.0,\"combatExchanges\":[{\"startNanos\":1050000000,"
            + "\"endNanos\":4000000000,\"endedBy\":\"RECORDING_END\"}],"
            + "\"attempts\":3,\"hits\":1,\"emptyMisses\":0,\"uncertain\":1,\"contacts\":3,"
            + "\"criticalConditions\":0,\"sprintHits\":1,\"jumpCandidates\":1,\"currentCombo\":0,"
            + "\"longestCombo\":1,\"incoming\":1,\"perfectReachHits\":1,\"shieldBlocks\":1,"
            + "\"serverCrits\":1,\"comboCount\":0,\"damageTaken\":3.0,\"reachDistribution\":[0,0,1,0,0,0,0,0],"
            + "\"recentReach\":[2.95],\"reachSum\":2.95,\"maxReach\":2.95,\"reachCount\":1,"
            + "\"cooldownSum\":1.0,\"intervalCount\":0,\"momentum\":0.2},"
            + "\"events\":[" + String.join(",", events) + "],"
            + "\"policy\":{\"correlationMillis\":250,\"comboSeconds\":3,\"jumpWindowMillis\":150,"
            + "\"perfectCooldown\":0.95,\"greatCooldown\":0.85,\"perfectReachTarget\":3.0,"
            + "\"perfectReachTolerance\":0.06,\"timingToleranceTicks\":1,\"jumpWindowTicks\":4},"
            + "\"evaluations\":[{\"attackSequence\":2,\"evidenceSequence\":3,\"readiness\":\"PERFECT\","
            + "\"confidence\":\"INFERRED\",\"combo\":1,\"momentum\":0.2,\"result\":\"HIT\"},"
            + "{\"attackSequence\":6,\"evidenceSequence\":7,\"confidence\":\"INFERRED\",\"combo\":0,"
            + "\"momentum\":0.1,\"result\":\"SHIELD_BLOCK\"}],\"opponentLabel\":\"Husk\"}";
    var f = FightStore.decode(json);
    assertEquals(12, f.events().size());
    assertEquals(CombatEvent.Kind.CRIT, f.events().get(3).kind());
    assertEquals(4, f.policy().jumpWindowTicks());
    assertEquals(250, f.policy().correlationMillis());
    assertEquals(50, f.statistics().accuracy(), 1e-9, "1 hit / (3 attempts - 1 shield block)");
    assertEquals(2.95, f.statistics().averageReach(), 1e-9);
    var a = dev.phenomena.analytics.FightAnalytics.of(f);
    assertEquals(1, a.hits.size());
    assertEquals(1, a.misses.size());
    assertEquals(1, a.shieldBlocks);
    assertEquals(50, a.accuracy(), 1e-9);
    assertEquals(1, a.reach.eligible());
    assertEquals(1, a.reach.within());
    assertEquals(3, a.aim.samples().size());
    assertEquals(1, a.aim.grades()[1], "the confirmed hit was graded GOOD");
    assertEquals("IDEAL_CANDIDATE", a.incoming.getFirst().jumpClass());
    var report =
        ReportExporter.export(dir.resolve("legacy"), f, ReportExporter.Options.DEFAULT);
    assertTrue(Files.readString(report).contains("\"accuracyDenominator\""));
  }
}
