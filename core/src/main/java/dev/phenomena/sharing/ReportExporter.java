package dev.phenomena.sharing;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.phenomena.analytics.Aggregate;
import dev.phenomena.analytics.FightAnalytics;
import dev.phenomena.combat.events.CombatEvent;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.fights.MatchEvidence;
import dev.phenomena.combat.metrics.CritsAndCombos;
import dev.phenomena.recording.storage.AtomicJson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Writes a portable, self-contained report folder: report.json (the raw, optionally anonymized
 * recording) and index.html (offline viewer with an embedded payload). The viewer has no network
 * code and a restrictive content security policy. The embedded payload carries only what the viewer
 * shows (reach, aim and jump resets), computed here by the same {@link FightAnalytics} code the
 * in-game GUI uses, so both surfaces show identical numbers.
 */
public final class ReportExporter {
  public static final String PLACEHOLDER = "__PHENOMENA_PAYLOAD__";
  public static final int FORMAT_VERSION = 10;
  private static final Gson COMPACT = new GsonBuilder().disableHtmlEscaping().create();
  private static volatile String cachedTemplate;

  public record Options(boolean anonymize, boolean includeMotion, boolean reducedMotion) {
    public static final Options DEFAULT = new Options(true, true, false);
  }

  public record ExportResult(Path index, String htmlDigest, String jsonDigest) {}

  private ReportExporter() {}

  /** Backward-compatible entry point used by earlier callers and tests. */
  public static void export(Path folder, FightRecord fight, boolean anonymize) throws IOException {
    export(folder, fight, new Options(anonymize, true, false));
  }

  public static Path export(Path folder, FightRecord fight, Options options) throws IOException {
    return exportWithDigests(folder, fight, options).index();
  }

  /**
   * Exports {@code report.json} and {@code index.html} and returns their SHA-256 digests computed
   * from the exact written strings, avoiding redundant disk reads by {@link
   * dev.phenomena.recording.storage.AutoReports}.
   */
  public static ExportResult exportWithDigests(Path folder, FightRecord fight, Options options)
      throws IOException {
    Files.createDirectories(folder);
    AtomicJson.writeString(
        folder.resolve(".phenomena-owner"), dev.phenomena.platform.SafePaths.requireUuid(fight.id()));
    FightRecord shared = prepare(fight, options);
    String jsonText = AtomicJson.GSON.toJson(shared);
    AtomicJson.writeString(folder.resolve("report.json"), jsonText);
    String template = loadTemplate();
    // Derived values use the complete timeline; motion traces may be omitted from report.json.
    String payload = scriptSafe(COMPACT.toJson(payload(fight, shared, options)));
    String htmlText = template.replace(PLACEHOLDER, payload);
    Path index = folder.resolve("index.html");
    AtomicJson.writeString(index, htmlText);
    return new ExportResult(index, sha256(htmlText), sha256(jsonText));
  }

  private static String loadTemplate() throws IOException {
    String t = cachedTemplate;
    if (t != null) return t;
    try (var in = ReportExporter.class.getResourceAsStream("/report-viewer.html")) {
      if (in == null) throw new IOException("Missing viewer template");
      t = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      cachedTemplate = t;
      return t;
    }
  }

  private static String sha256(String text) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  /** Applies privacy and size options without mutating the recording. */
  public static FightRecord prepare(FightRecord f, Options options) {
    return prepare(f, options, aliases(f));
  }

  private static Map<String, String> aliases(FightRecord f) {
    Map<String, String> map = new LinkedHashMap<>();
    if (f.session() != null)
      for (var p : f.session().participants()) {
        String alias = "Participant " + (1 + map.values().stream().distinct().count());
        if (p.id() != null) map.put(p.id(), alias);
        if (p.label() != null) map.put(p.label(), alias);
      }
    if (f.opponent() != null) map.putIfAbsent(f.opponent(), "Opponent");
    if (f.opponentLabel() != null) map.putIfAbsent(f.opponentLabel(), "Opponent");
    return map;
  }

  private static String identity(String id, Map<String, String> names) {
    return id == null
        ? null
        : "local".equals(id) ? "local" : names.getOrDefault(id, "Other entity");
  }

  private static FightRecord prepare(FightRecord f, Options options, Map<String, String> names) {
    String opponent = f.opponent();
    List<CombatEvent> events = new ArrayList<>();
    for (var e : f.events()) {
      if (!options.includeMotion() && e.kind() == CombatEvent.Kind.MOTION) continue;
      if (options.anonymize())
        e =
            new CombatEvent(
                e.sequence(),
                e.nanoTime(),
                e.kind(),
                identity(e.actor(), names),
                identity(e.target(), names),
                e.confidence(),
                e.attack(),
                redact(e.detail(), f),
                e.clientTick(),
                e.context());
      events.add(e);
    }
    return new FightRecord(
        f.schemaVersion(),
        f.id(),
        f.startEpochMillis(),
        f.endEpochMillis(),
        f.durationNanos(),
        options.anonymize() ? identity(opponent, names) : opponent,
        f.outcome(),
        options.anonymize() ? redact(f.reason(), f) : f.reason(),
        f.statistics(),
        events,
        f.policy(),
        f.evaluations(),
        options.anonymize()
            ? (f.manual() ? null : identity(opponent != null ? opponent : f.opponentLabel(), names))
            : f.opponentLabel(),
        options.anonymize()
            ? new MatchEvidence(
                null,
                null,
                f.matchEvidence().roundId(),
                f.matchEvidence().confidence(),
                f.matchEvidence().entries().stream()
                    .map(
                        e ->
                            new MatchEvidence.Entry(
                                e.nanoTime(),
                                e.kind(),
                                e.rule(),
                                e.origin(),
                                "Announcement text redacted",
                                e.accepted()))
                    .toList(),
                f.matchEvidence().timelineStartNanos(),
                f.matchEvidence().matchId(),
                f.matchEvidence().roundNumber(),
                f.matchEvidence().rounds(),
                f.matchEvidence().serverSessionId())
            : f.matchEvidence(),
        options.anonymize() ? redactResolution(f) : f.resolution(),
        f.session() == null
            ? null
            : new dev.phenomena.combat.fights.SessionInfo(
                f.session().startTick(),
                f.session().endTick(),
                options.anonymize() ? null : f.session().world(),
                options.anonymize()
                    ? redact(f.session().termination(), f)
                    : f.session().termination(),
                f.session().participants().stream()
                    .map(
                        p ->
                            options.anonymize()
                                ? new dev.phenomena.combat.fights.SessionInfo.Participant(
                                    identity(p.id(), names), identity(p.id(), names))
                                : p)
                    .toList(),
                f.session().exchanges().stream().map(ex -> prepare(ex, options, names)).toList(),
                f.session().announcements().stream()
                    .map(
                        e ->
                            options.anonymize()
                                ? new MatchEvidence.Entry(
                                    e.nanoTime(),
                                    e.kind(),
                                    e.rule(),
                                    e.origin(),
                                    "Announcement text redacted",
                                    e.accepted())
                                : e)
                    .toList(),
                f.session().manualStartEpochMillis(),
                f.session().manualStartTick()));
  }

  private static dev.phenomena.combat.fights.Resolution redactResolution(FightRecord f) {
    return redactResolution(f.resolution(), f);
  }

  /** Redacts a resolution and the recording's own result inside a correction. */
  private static dev.phenomena.combat.fights.Resolution redactResolution(
      dev.phenomena.combat.fights.Resolution r, FightRecord f) {
    if (r == null) return null;
    return new dev.phenomena.combat.fights.Resolution(
        r.classification(),
        r.source(),
        r.confidence(),
        r.scope(),
        r.establishedNanos(),
        r.evidenceIndex(),
        r.eventSequence(),
        r.notes().stream().map(n -> redact(n, f)).toList(),
        r.derived(),
        redactResolution(r.replaced(), f));
  }

  private static String redact(String text, FightRecord f) {
    if (text == null) return null;
    for (String identity :
        new String[] {
          f.opponent(),
          f.opponentLabel(),
          f.matchEvidence().localPlayer(),
          f.matchEvidence().server()
        }) if (identity != null && !identity.isEmpty()) text = text.replace(identity, "[redacted]");
    if (f.session() != null)
      for (var p : f.session().participants()) {
        if (p.id() != null && !p.id().isEmpty()) text = text.replace(p.id(), "[redacted]");
        if (p.label() != null && !p.label().isEmpty()) text = text.replace(p.label(), "[redacted]");
      }
    return text;
  }

  /**
   * Escapes characters that could end the embedding script element or break JavaScript parsing.
   * They only occur inside JSON strings, where the escapes decode to the same text.
   */
  public static String scriptSafe(String json) {
    StringBuilder out = new StringBuilder(json.length() + 64);
    for (int i = 0; i < json.length(); i++) {
      char c = json.charAt(i);
      switch (c) {
        case '<' -> out.append("\\u003c");
        case '>' -> out.append("\\u003e");
        case '&' -> out.append("\\u0026");
        case '\u2028' -> out.append("\\u2028");
        case '\u2029' -> out.append("\\u2029");
        default -> out.append(c);
      }
    }
    return out.toString();
  }

  private static Double n(double v) {
    return Double.isFinite(v) ? v : null;
  }

  private static Map<String, Object> resolution(FightRecord shared) {
    var r = shared.resolution();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("classification", r.classification().name());
    m.put("label", r.classification().label);
    m.put("source", r.source().label);
    m.put("derived", r.derived());
    m.put("corrected", r.corrected());
    if (r.corrected()) {
      // A result you set keeps the one the recording established; the report shows both.
      var own = r.original();
      m.put(
          "original",
          Map.of(
              "classification", own.classification().name(),
              "label", own.classification().label,
              "source", own.source().label));
    }
    return m;
  }

  /**
   * Your critical hits and combos, and each combo's hits in time order, for recordings that counted
   * them; null otherwise, so the viewer shows them as unavailable rather than zero.
   */
  private static Map<String, Object> critsAndCombos(
      FightRecord full, FightAnalytics a, CritsAndCombos.Result cc) {
    var s = full.statistics();
    if (s.crits == null) return null;
    Map<Long, Double> hitTime = new HashMap<>();
    for (var h : a.hits) hitTime.put(h.attackSequence(), h.time());
    List<Map<String, Object>> combos = new ArrayList<>();
    for (var combo : cc == null ? List.<List<Long>>of() : cc.combos()) {
      List<Double> times = new ArrayList<>();
      for (long seq : combo) times.add(hitTime.get(seq));
      combos.add(Map.of("hits", combo.size(), "times", times));
    }
    List<Double> incoming = new ArrayList<>();
    for (var in : a.incoming) if (in.attributed()) incoming.add(in.time());
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("crits", s.crits);
    m.put("hits", s.hits);
    m.put("combos", s.combos);
    m.put("best", s.bestCombo);
    m.put("comboList", combos);
    m.put("incoming", incoming);
    return m;
  }

  /** Reach of confirmed hits plus estimated reach of misses that had geometry. */
  private static Map<String, Object> reach(FightAnalytics a) {
    var r = a.reach;
    Map<String, Object> reach = new LinkedHashMap<>();
    reach.put("target", r.target());
    reach.put("tolerance", r.tolerance());
    reach.put("eligible", r.eligible());
    reach.put("within", r.within());
    reach.put("withinPercent", n(r.withinPercent()));
    reach.put("mean", n(r.mean()));
    reach.put("max", n(r.max()));
    reach.put("values", r.values());
    List<Double> missValues = new ArrayList<>();
    for (var m : a.misses)
      if (m.geometry() && m.estimatedReach() >= 0 && Double.isFinite(m.estimatedReach()))
        missValues.add(m.estimatedReach());
    reach.put("missValues", missValues);
    return reach;
  }

  /** Aim grades, placement counts and every confirmed hit's measured hitbox contact. */
  private static Map<String, Object> aim(FightAnalytics a) {
    Map<Long, FightAnalytics.Hit> hitBySeq = new HashMap<>();
    for (var h : a.hits) hitBySeq.put(h.attackSequence(), h);
    List<Map<String, Object>> samples = new ArrayList<>();
    for (var sm : a.aim.samples()) {
      if (!sm.hit()) continue;
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("seq", sm.sequence());
      m.put("t", sm.time());
      m.put("face", sm.face());
      m.put("x", sm.x());
      m.put("y", sm.y());
      m.put("z", sm.z());
      m.put("grade", sm.grade());
      m.put("distance", n(sm.distance()));
      var h = hitBySeq.get(sm.sequence());
      var ms = h == null ? null : h.measurement();
      if (ms != null && ms.idealRegion() != null && ms.box() != null) {
        var r = ms.idealRegion();
        var b = ms.box();
        Map<String, Object> region = new LinkedHashMap<>();
        region.put("size", new double[] {b.maxX() - b.minX(), b.maxY() - b.minY(), b.maxZ() - b.minZ()});
        region.put("ideal", new double[] {r.ideal().x(), r.ideal().y(), r.ideal().z()});
        region.put("idealRadius", r.idealRadius());
        region.put("goodRadius", r.goodRadius());
        region.put("peripheralRadius", r.peripheralRadius());
        region.put("reachable", r.reachable());
        m.put("region", region);
      }
      samples.add(m);
    }
    Map<String, Object> aim = new LinkedHashMap<>();
    aim.put("grades", a.aim.grades());
    aim.put("meanDistance", n(a.aim.meanDistance()));
    aim.put(
        "placement", Map.of("center", a.center, "edge", a.edge, "high", a.high, "low", a.low));
    aim.put("samples", samples);
    return aim;
  }

  /**
   * Jump-reset counts over attributed incoming hits, plus each hit's tick and jump offset for the
   * timeline. A successful reset is an ideal (same tick) or attempt (within the window) candidate;
   * excluded movement and hits without client ticks are not eligible.
   */
  private static Map<String, Object> jumpResets(FightRecord full, FightAnalytics a) {
    int ideal = 0, attempt = 0, outside = 0, noJump = 0, airborne = 0, excluded = 0, unavailable = 0;
    List<Map<String, Object>> hits = new ArrayList<>();
    for (var in : a.incoming) {
      if (!in.attributed()) continue;
      String jc = in.jumpClass() == null ? "UNAVAILABLE" : in.jumpClass();
      switch (jc) {
        case "IDEAL_CANDIDATE" -> ideal++;
        case "ATTEMPT_CANDIDATE" -> attempt++;
        case "OUTSIDE_WINDOW" -> outside++;
        case "NO_JUMP" -> noJump++;
        case "AIRBORNE" -> airborne++;
        case "EXCLUDED" -> excluded++;
        default -> unavailable++;
      }
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("t", in.time());
      m.put("tick", in.tick());
      m.put("cls", jc);
      m.put("offset", in.jumpOffsetTicks());
      hits.add(m);
    }
    List<Long> jumpTicks = new ArrayList<>();
    for (var e : full.events())
      if (e.kind() == CombatEvent.Kind.JUMP && e.clientTick() != null) jumpTicks.add(e.clientTick());
    Map<String, Object> j = new LinkedHashMap<>();
    j.put("successful", ideal + attempt);
    j.put("eligible", ideal + attempt + outside + noJump);
    j.put("ideal", ideal);
    j.put("attempt", attempt);
    j.put("outside", outside);
    j.put("noJump", noJump);
    j.put("airborne", airborne);
    j.put("excluded", excluded);
    j.put("unavailable", unavailable);
    j.put("windowTicks", full.policy().jumpWindowTicks());
    j.put("hits", hits);
    j.put("jumpTicks", jumpTicks);
    j.put(
        "effect",
        a.jumpEffect == null
            ? null
            : Map.of(
                "candidates", a.jumpEffect.candidates(),
                "candidateSpeed", a.jumpEffect.candidateSpeed(),
                "others", a.jumpEffect.others(),
                "otherSpeed", a.jumpEffect.otherSpeed()));
    return j;
  }

  /**
   * One row per eligible attempt in time order: hit or miss, reach and aim grade, and for hits
   * whether it was critical and which combo it belongs to.
   */
  private static List<Map<String, Object>> attacks(FightAnalytics a, CritsAndCombos.Result cc) {
    Map<Long, String> grade = new HashMap<>();
    for (var sm : a.aim.samples()) grade.put(sm.sequence(), sm.grade());
    List<Map<String, Object>> rows = new ArrayList<>();
    for (var h : a.hits) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("t", h.time());
      m.put("outcome", "HIT");
      m.put("reach", h.reach() >= 0 ? h.reach() : null);
      m.put("grade", grade.get(h.attackSequence()));
      if (cc != null) {
        m.put("crit", cc.crits().contains(h.attackSequence()));
        int combo = cc.comboOf(h.attackSequence());
        m.put("combo", combo == 0 ? null : combo);
      }
      rows.add(m);
    }
    for (var miss : a.misses) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("t", miss.time());
      m.put("outcome", a.attemptOutcomes.getOrDefault(miss.sequence(), miss.empty() ? "EMPTY" : "UNCERTAIN"));
      m.put("reach", miss.geometry() && miss.estimatedReach() >= 0 ? miss.estimatedReach() : null);
      m.put("grade", grade.get(miss.sequence()));
      rows.add(m);
    }
    rows.sort(Comparator.comparingDouble(m -> (Double) m.get("t")));
    return rows;
  }

  /**
   * The few recording fields the viewer shows. The complete (optionally anonymized) recording is
   * report.json next to index.html; it is not embedded a second time.
   */
  private static Map<String, Object> header(FightRecord shared) {
    Map<String, Object> f = new LinkedHashMap<>();
    f.put("schemaVersion", shared.schemaVersion());
    f.put("startEpochMillis", shared.startEpochMillis());
    f.put("opponent", shared.opponent());
    f.put("server", shared.matchEvidence().server());
    if (shared.session() != null) {
      Map<String, Object> session = new LinkedHashMap<>();
      session.put("termination", shared.session().termination());
      session.put("participants", shared.session().participants());
      List<Map<String, Object>> exchanges = new ArrayList<>();
      for (var ex : shared.session().exchanges()) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("opponent", ex.opponentLabel() != null ? ex.opponentLabel() : ex.opponent());
        m.put("result", ex.resolution().classification().label);
        m.put("hits", ex.statistics().hits);
        m.put("duration", ex.durationNanos() / 1e9);
        exchanges.add(m);
      }
      session.put("exchanges", exchanges);
      f.put("session", session);
    }
    return f;
  }

  static Map<String, Object> payload(FightRecord full, FightRecord shared, Options options) {
    var a = FightAnalytics.of(full);
    var s = full.statistics();
    boolean measured = s.measurementVersion > 0;
    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("duration", a.duration);
    summary.put("combatActiveSeconds", measured ? a.combatActiveSeconds : null);
    summary.put("hits", s.hits);
    summary.put("accuracyDenominator", s.accuracyDenominator());
    summary.put("accuracy", n(100 * Aggregate.ratio(s.hits, s.accuracyDenominator())));
    summary.put("misses", Math.max(0, s.accuracyDenominator() - s.hits));
    summary.put("emptyMisses", s.emptyMisses);
    summary.put("shieldBlocks", full.schemaVersion() >= 3 ? s.shieldBlocks : null);
    summary.put("measurementVersion", s.measurementVersion);
    summary.put("contextAvailable", a.contextAvailable);
    // Per-hit marks need one opponent; a whole manual session shows its exchanges' totals only.
    var cc = s.crits == null || full.manual() ? null : CritsAndCombos.of(full);

    Map<String, Object> derived = new LinkedHashMap<>();
    derived.put("schema", full.schemaVersion());
    derived.put("resolution", resolution(shared));
    derived.put("summary", summary);
    derived.put("reach", reach(a));
    derived.put("aim", aim(a));
    derived.put("jumpResets", jumpResets(full, a));
    derived.put("critsAndCombos", critsAndCombos(full, a, cc));
    derived.put("attacks", attacks(a, cc));

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("format", "phenomena-report");
    payload.put("version", FORMAT_VERSION);
    payload.put("anonymized", options.anonymize());
    payload.put("motionIncluded", options.includeMotion());
    payload.put("reducedMotion", options.reducedMotion());
    payload.put("opponentLabel", shared.opponentLabel());
    payload.put("fight", header(shared));
    payload.put("derived", derived);
    if (full.manual()) {
      List<Map<String, Object>> scopes = new ArrayList<>();
      for (int i = 0; i < full.session().exchanges().size(); i++)
        scopes.add(
            payload(full.session().exchanges().get(i), shared.session().exchanges().get(i), options));
      payload.put("scopes", scopes);
    }
    return payload;
  }
}
