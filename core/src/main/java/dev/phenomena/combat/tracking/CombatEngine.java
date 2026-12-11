package dev.phenomena.combat.tracking;

import dev.phenomena.combat.events.*;
import dev.phenomena.combat.events.CombatEvent.*;
import dev.phenomena.combat.fights.*;
import dev.phenomena.combat.fights.FightRecord.Outcome;
import dev.phenomena.combat.fights.Resolution.Classification;
import dev.phenomena.combat.fights.Resolution.Scope;
import dev.phenomena.combat.fights.Resolution.Source;
import dev.phenomena.combat.metrics.CritsAndCombos;
import dev.phenomena.combat.metrics.Statistics;
import dev.phenomena.combat.quality.*;
import dev.phenomena.config.Config;
import java.util.*;
import java.util.function.*;

/**
 * Client-thread confined. Event IDs must increase, times must be monotonic.
 *
 * <p>Configured capture follows the match from its start announcement to its end/result and
 * records each round as its own fight; a round result closes its round. Generic/manual measurement scopes retain ranked
 * conservative endpoint candidates. Each recording finalizes once and is never rewritten.
 */
public final class CombatEngine {
  public enum State {
    IDLE,
    ENGAGED,
    ENDING,
    FINALIZED
  }

  /** Evidence strength; a later candidate replaces the pending one only when stronger. */
  static final int RANK_MATCH = 6,
      RANK_ROUND = 5,
      RANK_KILL = 4,
      RANK_WEAK_RESULT = 3,
      RANK_THIRD_PARTY = 2,
      RANK_LAST_EXCHANGE = 1,
      RANK_ENDPOINT = 0;

  /** Grace after a round result; PVPHQ's match report followed the last round by up to 4 s. */
  static final long ROUND_RESULT_GRACE_NANOS = 8_000_000_000L;

  /**
   * How recent the last exchange must be for a death, spectator switch or respawn teleport to name
   * a winner, as vanilla credits a kill to the last attacker within a few seconds.
   */
  static final long LAST_EXCHANGE_NANOS = 3_000_000_000L;

  /**
   * Both players teleporting within this window is one reset, as a duel round ending. A server
   * reset moves both in the same tick and the client sees the opponent's move within a few ticks;
   * two pearls thrown in a chase rarely land this close together.
   */
  static final long PAIRED_TELEPORT_NANOS = 500_000_000L;

  /**
   * How soon after your hit the opponent must vanish for it to count as a kill (Vantage uses 2 s).
   * FFA servers respawn a killed player at once, so the client sees the entity removed and no
   * death.
   */
  static final long REMOVAL_AFTER_HIT_NANOS = 2_000_000_000L;

  /** How long generic result text waits for the endpoint observed in the same or next tick. */
  static final long HELD_RESULT_NANOS = 250_000_000L;

  /**
   * How long an undecided automatic fight waits in memory for a late kill/result chat message
   * (Vantage uses 6 s) before being discarded without saving.
   */
  static final long POST_END_CHAT_NANOS = 6_000_000_000L;

  private static final int MAX_HELD_UNDECIDED = 4;

  private record Candidate(
      Classification classification,
      Source source,
      Confidence confidence,
      Scope scope,
      long at,
      Integer evidenceIndex,
      Long eventSequence,
      int rank,
      String reason) {}

  private record HeldFight(
      String server,
      String localPlayer,
      String opponent,
      String opponentLabel,
      String matchName,
      long start,
      long startEpoch,
      long endedAt,
      long durationNanos,
      Statistics stats,
      List<CombatEvent> events,
      FightRecord.Policy policy,
      List<FightRecord.Evaluation> evaluations,
      List<MatchEvidence.Entry> matchEntries,
      List<String> notes,
      String roundId,
      String matchId,
      Integer roundNumber,
      String serverSessionId) {}

  private final Config config;
  private final Consumer<FightRecord> recorder;
  private final Function<String, String> labeler;
  private final ArrayList<CombatEvent> events = new ArrayList<>();
  private final ArrayDeque<CombatEvent> jumpWindow = new ArrayDeque<>();
  private final Set<Long> liveJumpCandidates = new HashSet<>();
  private final ArrayDeque<CombatEvent> prelude = new ArrayDeque<>();
  private final ArrayDeque<CombatEvent> pending = new ArrayDeque<>();
  private final ArrayList<FightRecord.Evaluation> evaluations = new ArrayList<>();
  private final ArrayDeque<HeldFight> pendingUndecided = new ArrayDeque<>();
  private FightRecord.Policy policy;
  private Statistics stats = new Statistics();
  private AttackObservations attacks;

  private String opponent, opponentLabel;
  private Long lastConfirmedTick, lastIncomingTick;
  private long lastHitAt = -1,
      lastConfirmedHitAt = -1,
      lastIncomingAt = -1,
      lastHurtAt = -1,
      localTeleportAt = -1,
      opponentTeleportAt = -1,
      opponentRemovedAt = -1;
  private long start, lastActivity, lastSequence = -1, lastTime = -1, startEpoch;
  private State state = State.IDLE;
  private boolean opponentGone, tentativeLoneTeleport;

  /** The passer-by you last hit once during a live exchange, and when; see {@link #holds}. */
  private String strayTarget;

  private long strayAt = -1;

  /**
   * Generic result text ("You Won!") that arrived just before the endpoint it needs: chat packets
   * are handled before the tick that observes the death or removal they announce.
   */
  private Announcements.Message heldResult;

  private long heldAt;
  public boolean manualExchanges;

  /**
   * Records engagements without an exchange too. Off in play; measurement tests turn it on to keep
   * their single-hit fixtures.
   */
  public boolean keepUnexchanged;
  private boolean configuredMatch, roundClosed, missingEndNoted;

  /** Rounds of the current configured match already recorded as their own fights. */
  private int roundsRecorded;
  private final List<MatchEvidence.Round> rounds = new ArrayList<>();
  private final LinkedHashMap<String, Long> recentConfiguredResults = new LinkedHashMap<>();
  private String captureLimitation = "Waiting for start evidence";
  private String serverSessionId;
  private long decisionAt = -1;
  private String decision;

  public CapturePolicy capturePolicy() {
    return CapturePolicy.resolve(server, config.tracking, manualExchanges);
  }

  public Integer currentRound() {
    return configuredMatch ? roundNumber : null;
  }

  public String captureLimitation() {
    return switch (capturePolicy().mode()) {
      case MANUAL -> "Manual session controlled by Start/End";
      case GENERIC_COMBAT -> "Combat uses the configured inactivity timeout";
      case DISABLED -> "Manual recording remains available";
      case CONFIGURED_SERVER -> captureLimitation;
    };
  }

  private boolean configured() {
    return !manualExchanges && config.tracking && Announcements.environment(server) != null;
  }

  public long startNanos() {
    return start;
  }

  public long startEpochMillis() {
    return startEpoch;
  }

  public FightRecord checkpoint(long now) {
    return new FightRecord(
        FightRecord.SCHEMA,
        UUID.randomUUID().toString(),
        startEpoch,
        System.currentTimeMillis(),
        Math.max(0, now - start),
        opponent,
        Outcome.INTERRUPTED,
        "Active exchange at checkpoint",
        countedStats(),
        List.copyOf(events),
        policy,
        List.copyOf(evaluations),
        opponentLabel,
        new MatchEvidence(
            server,
            localPlayer,
            roundId,
            Confidence.OBSERVED,
            List.copyOf(matchEntries),
            start,
            matchId,
            roundNumber,
            configuredMatch ? configuredRounds(now) : List.of(),
            serverSessionId));
  }

  public List<CombatEvent> observations() {
    return List.copyOf(events);
  }

  public List<FightRecord.Evaluation> evaluations() {
    return List.copyOf(evaluations);
  }

  public void clearMatchContext() {
    configuredMatch = false;
    roundsRecorded = 0;
    rounds.clear();
    roundClosed = false;
    roundNumber = null;
    roundId = null;
    roundStart = -1;
    announcedOpponent = null;
    matchId = null;
    queuedStart = null;
    matchEndMarker = -1;
    lastRoundOpponent = null;
    lastRoundResolved = true;
    announcements.clear();
    matchEntries.clear();
    notes.clear();
    pendingUndecided.clear();
  }

  private final List<MatchEvidence.Entry> matchEntries = new ArrayList<>();
  private String server, localPlayer, matchId, roundId, announcedOpponent;
  private Integer roundNumber;
  private long roundStart = -1, endDeadline = -1, endpointAt = -1;
  private Candidate candidate;
  private final List<String> notes = new ArrayList<>();
  private boolean ambiguousRematch;
  private String lastRoundOpponent;
  private boolean lastRoundResolved = true;
  private Announcements.Message queuedStart;
  private long matchEndMarker = -1;
  private long queuedAt;
  private final LinkedHashMap<String, Long> announcements = new LinkedHashMap<>();

  public CombatEngine(Config c, Consumer<FightRecord> recorder) {
    this(c, recorder, id -> null);
  }

  /** The labeler resolves a display label (entity type or player name) for a new opponent. */
  public CombatEngine(
      Config c, Consumer<FightRecord> recorder, Function<String, String> labeler) {
    this.config = c;
    this.recorder = recorder;
    this.labeler = labeler;
  }

  // ---- announcements -----------------------------------------------------------------------

  /** Announcement interpretation lives in adapters; the tracker only applies scoped evidence. */
  public void announcement(String host, String local, Announcements.Message message, long now) {
    if ((!config.tracking && !manualExchanges) || now < lastTime) return;
    if (!manualExchanges
        && CapturePolicy.resolve(host, config.tracking, false).mode()
            == CapturePolicy.Mode.CONFIGURED_SERVER) {
      configuredAnnouncement(host, local, message, now);
      return;
    }
    if (engaged() && !Objects.equals(server, host)) {
      // A result from another connection must never resolve the previous server's fight.
      if (message.kind() != Announcements.Kind.START) return;
      finish(now, Outcome.INTERRUPTED, "Server changed");
      clearMatchContext();
    }
    boolean system = message.origin() == Announcements.Origin.SYSTEM;
    String fingerprint =
        host + ":" + message.rule() + ":" + Announcements.normalize(message.original());
    Long seen = announcements.get(fingerprint);
    if (seen != null && now - seen < 2_000_000_000L) return;
    announcements.put(fingerprint, now);
    if (announcements.size() > 128) announcements.remove(announcements.keySet().iterator().next());

    if (message.kind() == Announcements.Kind.NOTE) {
      if (engaged()) addEvidence(message, now, false);
      return;
    }
    boolean startMessage =
        message.kind() == Announcements.Kind.START
            || message.kind() == Announcements.Kind.ROUND_START;
    if (startMessage && system) {
      startRound(host, local, message, now);
      return;
    }
    boolean scopedHere =
        system
            && message.trusted()
            && namedRound()
            && Objects.equals(server, host)
            && Objects.equals(localPlayer, local);
    if (!engaged() && scopedHere && message.kind() == Announcements.Kind.END)
      matchEndMarker = now; // Remembered for the result lines that follow it.
    if (!engaged()
        && scopedHere
        && (message.kind() == Announcements.Kind.RESULT
            || message.kind() == Announcements.Kind.KILL)
        && namesParticipant(message, local)) {
      // A best-of match continues between rounds without a fight in progress (for example a
      // forfeit after a round result). Open the scoped round so its result is not lost.
      long at = roundStart;
      begin("announced:" + announcedOpponent, Math.max(at, lastTime));
    }
    if (!engaged()) {
      if (message.kind() == Announcements.Kind.RESULT || message.kind() == Announcements.Kind.KILL)
        resolveHeldByChat(
            Announcements.normalizeHost(host), local, message.original(), message.origin(), now);
      return;
    }
    if (message.kind() == Announcements.Kind.BEGIN) {
      addEvidence(message, now, Objects.equals(server, host) && roundStart >= 0);
      return;
    }
    // Early results (forfeits during the countdown) are accepted unless an earlier round's result
    // is still outstanding and could be the message that just arrived.
    boolean pairNamesNewOpponent = message.paired() && !Objects.equals(lastRoundOpponent, other());
    boolean early = roundStart >= 0 && now - roundStart < 2_000_000_000L;
    boolean context =
        system
            && Objects.equals(server, host)
            && Objects.equals(localPlayer, local)
            && (!early || queuedStart != null || lastRoundResolved || pairNamesNewOpponent);
    if (message.kind() == Announcements.Kind.END) {
      boolean fresh = endDeadline >= 0 ? now <= endDeadline : now - lastActivity <= graceNanos();
      int index = addEvidence(message, now, context && fresh);
      if (context && fresh && message.trusted()) matchEndMarker = now;
      if (context && fresh)
        endpoint(
            now,
            new Candidate(
                Classification.UNKNOWN,
                Source.ROUND_BOUNDARY,
                Confidence.OBSERVED,
                Scope.MATCH,
                now,
                index,
                null,
                RANK_ENDPOINT,
                "Server match end; awaiting result"));
      return;
    }
    if (message.kind() == Announcements.Kind.KILL) {
      kill(message, local, now, context);
      return;
    }
    result(message, local, now, context);
  }

  private boolean namesParticipant(Announcements.Message m, String local) {
    for (String n : new String[] {m.winner(), m.loser()})
      if (n != null && ("local".equals(n) || n.equals(local) || n.equals(announcedOpponent)))
        return true;
    return false;
  }

  private long graceNanos() {
    return (long) (config.resultGraceSeconds * 1e9);
  }

  private boolean namedRound() {
    return roundStart >= 0 && announcedOpponent != null;
  }

  private String other() {
    return opponentLabel != null ? opponentLabel : announcedOpponent;
  }

  private void startRound(String host, String local, Announcements.Message message, long now) {
    boolean round = message.kind() == Announcements.Kind.ROUND_START;
    String named = round ? null : message.opponent();
    // A new round of the same match keeps its announced opponent.
    boolean sameMatch =
        round && matchId != null && Objects.equals(server, host) && announcedOpponent != null;
    if (round && !sameMatch && !engaged()) {
      // A bare round marker without a named match cannot identify an opponent; keep it as context.
      server = host;
      localPlayer = local;
    }
    if (engaged() && sameMatch && candidate == null && endDeadline < 0 && !hasCombat()) {
      // "Round 1 started!" after the match block: the countdown recording simply continues.
      roundNumber = message.roundNumber();
      roundStart = now;
      addEvidence(message, now, true);
      return;
    }
    if (engaged()) {
      if (candidate == null && endDeadline < 0 && queuedStart == null && hasCombat()) {
        // No result yet: a late result for the old round may still arrive shortly. Defer the
        // boundary instead of guessing which round a delayed announcement belongs to.
        queuedStart = message;
        queuedAt = now;
        server = host;
        localPlayer = local;
        addEvidence(message, now, true);
        endpoint(
            now,
            new Candidate(
                Classification.UNKNOWN,
                Source.ROUND_BOUNDARY,
                Confidence.OBSERVED,
                Scope.ROUND,
                now,
                null,
                null,
                RANK_ENDPOINT,
                "New round boundary"),
            Math.min(graceNanos(), 2_000_000_000L));
        return;
      }
      flush(now, "New round boundary");
    }
    applyStart(host, local, message, now, sameMatch, named);
  }

  private void applyStart(
      String host,
      String local,
      Announcements.Message message,
      long now,
      boolean sameMatch,
      String named) {
    boolean round = message.kind() == Announcements.Kind.ROUND_START;
    String nextOpponent = sameMatch ? announcedOpponent : named;
    boolean rematch =
        !round
            && nextOpponent != null
            && Objects.equals(server, host)
            && Objects.equals(nextOpponent, lastRoundOpponent);
    matchEntries.clear();
    prelude.clear();
    notes.clear();
    server = host;
    localPlayer = local;
    if (!sameMatch) {
      matchId = UUID.randomUUID().toString();
      announcedOpponent = named;
    }
    roundNumber = message.roundNumber();
    roundId = UUID.randomUUID().toString();
    roundStart = now;
    matchEndMarker = -1;
    // A rematch is ambiguous only when the previous round against this opponent was never
    // resolved: an outstanding late result could then belong to either round.
    ambiguousRematch = rematch && !lastRoundResolved;
    if (rematch && !ambiguousRematch)
      notes.add("Rematch against the same opponent; the previous round was resolved first");
    addEvidence(message, now, true);
    if (announcedOpponent != null) begin("announced:" + announcedOpponent, now);
  }

  private void kill(Announcements.Message m, String local, long now, boolean context) {
    String killer = "local".equals(m.winner()) ? local : m.winner();
    String victim = "local".equals(m.loser()) ? local : m.loser();
    String other = other();
    boolean fresh = endDeadline >= 0 ? now <= endDeadline : now - lastActivity <= graceNanos() * 4;
    boolean localWins = Objects.equals(killer, local) && Objects.equals(victim, other);
    boolean localLoses = Objects.equals(victim, local) && Objects.equals(killer, other);
    boolean opponentByThird =
        Objects.equals(victim, other) && killer != null && !Objects.equals(killer, local);
    boolean localByThird =
        Objects.equals(victim, local) && killer != null && !Objects.equals(killer, other);
    boolean accepted =
        context
            && fresh
            && m.trusted()
            && (localWins || localLoses || opponentByThird || localByThird);
    int index = addEvidence(m, now, accepted);
    if (!accepted) return;
    if (localWins || localLoses)
      endpoint(
          now,
          new Candidate(
              localWins ? Classification.INFERRED_WIN : Classification.INFERRED_LOSS,
              Source.SERVER_KILL_MESSAGE,
              Confidence.INFERRED,
              namedRound() ? Scope.ROUND : Scope.ENGAGEMENT,
              now,
              index,
              null,
              RANK_KILL,
              "Server kill message / " + m.rule()));
    else if (opponentByThird)
      endpoint(
          now,
          new Candidate(
              Classification.UNKNOWN,
              Source.THIRD_PARTY_KILL,
              Confidence.OBSERVED,
              Scope.ENGAGEMENT,
              now,
              index,
              null,
              RANK_THIRD_PARTY,
              "Opponent killed by a third party / " + m.rule()));
    else
      endpoint(
          now,
          new Candidate(
              Classification.INFERRED_LOSS,
              Source.SERVER_KILL_MESSAGE,
              Confidence.INFERRED,
              Scope.ENGAGEMENT,
              now,
              index,
              null,
              RANK_WEAK_RESULT,
              "Killed by a third party / " + m.rule()));
  }

  private void result(Announcements.Message m, String local, long now, boolean context) {
    String other = other();
    String winner = "local".equals(m.winner()) ? local : m.winner();
    String loser = "local".equals(m.loser()) ? local : m.loser();
    boolean pair = winner != null && loser != null;
    boolean participants =
        m.draw()
            || (pair
                ? (Objects.equals(winner, local) && Objects.equals(loser, other))
                    || (Objects.equals(loser, local) && Objects.equals(winner, other))
                : Objects.equals(winner, local)
                    || Objects.equals(winner, other)
                    || Objects.equals(loser, local)
                    || Objects.equals(loser, other));
    boolean named = namedRound();
    boolean fresh =
        endDeadline >= 0
            ? now <= endDeadline
            : now - lastActivity
                <= ((pair || (m.trusted() && named)) && roundStart >= 0
                    ? config.serverInactivitySeconds * 1e9
                    : graceNanos());
    // A one-name trusted result identifies both participants only inside a round whose start named
    // the opponent. Generic win/loss result text is accepted directly on unconfigured hosts (as in
    // Vantage); generic draw text still requires an endpoint.
    boolean scoped =
        m.trusted() ? pair || named || endDeadline >= 0 : !m.draw() || endDeadline >= 0;
    boolean rematchOk = !ambiguousRematch || endDeadline >= 0;
    String scoreNote = null;
    boolean scoreOk = true;
    if (m.scope() == Scope.ROUND && m.score() != null && roundNumber != null) {
      int total = m.score()[0] + m.score()[1];
      scoreOk = total == roundNumber;
      if (!scoreOk) scoreNote = "Round score " + total + " does not match round " + roundNumber;
    }
    boolean accepted = context && fresh && participants && scoped && rematchOk && scoreOk;
    if (!accepted && !m.trusted() && endDeadline < 0 && context && participants && scoreOk) {
      heldResult = m;
      heldAt = now;
    }
    int index = addEvidence(m, now, accepted);
    if (scoreNote != null) notes.add(scoreNote);
    if (!accepted) return;
    Classification c;
    if (m.draw()) c = Classification.DRAW;
    else {
      boolean win = Objects.equals(winner, local) || Objects.equals(loser, other);
      boolean confirmed = m.trusted() && (pair || named) && !ambiguousRematch;
      c =
          win
              ? confirmed ? Classification.CONFIRMED_WIN : Classification.INFERRED_WIN
              : confirmed ? Classification.CONFIRMED_LOSS : Classification.INFERRED_LOSS;
    }
    boolean confirmed = c == Classification.CONFIRMED_WIN || c == Classification.CONFIRMED_LOSS;
    // A trusted round-scoped line right after the server's match-end marker is the match result.
    boolean round =
        m.scope() == Scope.ROUND
            && !(m.trusted() && matchEndMarker >= 0 && now - matchEndMarker <= 2_000_000_000L);
    var cand =
        new Candidate(
            c,
            !m.trusted()
                ? Source.GENERIC_RESULT
                : round ? Source.SERVER_ROUND_RESULT : Source.SERVER_MATCH_RESULT,
            confirmed ? Confidence.CONFIRMED : Confidence.INFERRED,
            round ? Scope.ROUND : named || pair ? Scope.MATCH : Scope.ENGAGEMENT,
            now,
            index,
            null,
            !m.trusted() ? RANK_WEAK_RESULT : round ? RANK_ROUND : RANK_MATCH,
            "Server " + m.kind().name().toLowerCase(Locale.ROOT) + " / " + m.rule());
    // A round result waits longer: the server's match result often follows within seconds and
    // should upgrade this recording rather than start an empty one. The next attack or round
    // start ends the wait early.
    if (round) endpoint(now, cand, Math.max(graceNanos(), ROUND_RESULT_GRACE_NANOS));
    else {
      offer(cand);
      flush(now, cand.reason());
    }
  }

  /**
   * Vantage-adapted chat verdict reader for generic/unconfigured hosts. Checks the active fight
   * first, then any recently ended undecided fight within {@link #POST_END_CHAT_NANOS}.
   */
  public void chat(String host, String local, String raw, Announcements.Origin origin, long now) {
    if ((!config.tracking && !manualExchanges) || now < lastTime) return;
    host = Announcements.normalizeHost(host);
    expireHeld(now);
    if (!manualExchanges
        && CapturePolicy.resolve(host, config.tracking, false).mode()
            == CapturePolicy.Mode.CONFIGURED_SERVER) return;
    if (origin != Announcements.Origin.SYSTEM
        && origin != Announcements.Origin.TITLE
        && origin != Announcements.Origin.SUBTITLE) return;
    if (engaged()
        && !configuredMatch
        && Objects.equals(server, host)
        && Objects.equals(localPlayer, local)) {
      var parsed = Announcements.readChat(raw, local, other(), origin);
      if (parsed.isPresent()) {
        var r = parsed.get();
        boolean win = r.outcome() == Outcome.WIN;
        // If the opponent was already out and a third party kills you in FFA, do not let that
        // unrelated kill line turn your win against this opponent into a loss.
        if (!win && opponentGone && !Announcements.mentions(raw, other())) {
          outlived("chat death");
          return;
        }
        var kind = r.killMessage() ? Announcements.Kind.KILL : Announcements.Kind.RESULT;
        var msg =
            new Announcements.Message(
                kind,
                win ? local : other(),
                win ? other() : local,
                null,
                r.killMessage() ? "chat-kill" : "chat-result",
                raw,
                origin,
                false);
        int index = addEvidence(msg, now, true);
        tentativeLoneTeleport = false;
        var cand =
            new Candidate(
                win ? Classification.INFERRED_WIN : Classification.INFERRED_LOSS,
                r.killMessage() ? Source.SERVER_KILL_MESSAGE : Source.GENERIC_RESULT,
                Confidence.INFERRED,
                namedRound() ? Scope.ROUND : Scope.ENGAGEMENT,
                now,
                index,
                null,
                r.killMessage() ? RANK_KILL : RANK_WEAK_RESULT,
                (r.killMessage() ? "Chat kill message" : "Chat result") + " / " + msg.rule());
        offer(cand);
        flush(now, cand.reason());
        return;
      }
    }
    resolveHeldByChat(host, local, raw, origin, now);
  }

  /** Local player health drop observed on a tick; updates lastHurtAt for respawn-teleport checks. */
  public void noteLocalHurt(long now) {
    if (!engaged() || now < lastTime) return;
    lastHurtAt = Math.max(lastHurtAt, now);
  }

  public String evidenceDecision(long now) {
    if (decisionAt == now) return decision;
    for (int i = matchEntries.size() - 1; i >= 0; i--) {
      var e = matchEntries.get(i);
      if (e.nanoTime() == now)
        return e.accepted()
            ? "Accepted in scoped lifecycle"
            : "Rejected: no matching fresh participant/context, or non-authoritative surface";
    }
    return "Not accepted: duplicate, idle, different server, or inactive tracking";
  }

  private int addEvidence(Announcements.Message m, long now, boolean accepted) {
    if (matchEntries.size() >= 512) return -1;
    matchEntries.add(
        new MatchEvidence.Entry(
            now, m.kind().name(), m.rule(), m.origin().name(), m.original(), accepted));
    return matchEntries.size() - 1;
  }

  // ---- result candidates -------------------------------------------------------------------

  private static boolean decisive(Classification c) {
    return c.outcome() == Outcome.WIN || c.outcome() == Outcome.LOSS || c == Classification.DRAW;
  }

  private static boolean winOrLoss(Classification c) {
    return c.outcome() == Outcome.WIN || c.outcome() == Outcome.LOSS;
  }

  private void offer(Candidate c) {
    if (candidate == null) {
      candidate = c;
      if (c.rank() > RANK_LAST_EXCHANGE) tentativeLoneTeleport = false;
      return;
    }
    boolean contradicts =
        decisive(c.classification())
            && decisive(candidate.classification())
            && c.classification().outcome() != candidate.classification().outcome();
    if (c.rank() > candidate.rank()) {
      tentativeLoneTeleport = false;
      if (contradicts)
        notes.add(
            c.source().label
                + " ("
                + c.classification().label
                + ") overrode weaker "
                + candidate.source().label
                + " ("
                + candidate.classification().label
                + ")");
      candidate = c;
    } else if (c.rank() == candidate.rank() && contradicts) {
      notes.add(
          "Contradictory "
              + c.source().label
              + ": "
              + candidate.classification().label
              + " vs "
              + c.classification().label);
      candidate =
          new Candidate(
              Classification.UNKNOWN,
              Source.CONFLICT,
              Confidence.OBSERVED,
              candidate.scope(),
              c.at(),
              c.evidenceIndex(),
              c.eventSequence(),
              c.rank(),
              "Contradictory server evidence");
    } else if (contradicts)
      notes.add(
          "Weaker contradictory " + c.source().label + " ignored: " + c.classification().label);
  }

  private void endpoint(long now, Candidate c) {
    endpoint(now, c, graceNanos());
  }

  private void endpoint(long now, Candidate c, long grace) {
    if (!engaged()) return;
    var before = candidate;
    offer(c);
    if (endDeadline < 0) {
      lastActivity = Math.max(lastActivity, now);
      endDeadline = now + grace;
      endpointAt = now;
      state = State.ENDING;
      var held = heldResult;
      heldResult = null;
      if (held != null && now - heldAt <= HELD_RESULT_NANOS) result(held, localPlayer, now, true);
    } else if (candidate != before && candidate == c) {
      // Only stronger evidence extends the wait; rank strictly increases, so this is bounded.
      endDeadline = Math.max(endDeadline, now + grace);
    }
  }

  /** Finalizes with the strongest pending candidate, then applies a deferred round start. */
  private void flush(long now, String fallbackReason) {
    if (!engaged()) return;
    var c =
        candidate != null
            ? candidate
            : new Candidate(
                Classification.UNKNOWN,
                Source.ROUND_BOUNDARY,
                Confidence.OBSERVED,
                Scope.ROUND,
                now,
                null,
                null,
                RANK_ENDPOINT,
                fallbackReason);
    finalizeWith(now, c);
    var q = queuedStart;
    if (q != null) {
      queuedStart = null;
      applyStart(
          server,
          localPlayer,
          q,
          queuedAt,
          q.kind() == Announcements.Kind.ROUND_START
              && matchId != null
              && announcedOpponent != null,
          q.kind() == Announcements.Kind.START ? q.opponent() : null);
    }
  }

  // ---- lifecycle helpers --------------------------------------------------------------------

  public void context(String host, String local) {
    host = Announcements.normalizeHost(host);
    if (serverSessionId == null
        || !Objects.equals(server, host)
        || !Objects.equals(localPlayer, local)) serverSessionId = UUID.randomUUID().toString();
    if (!engaged()) {
      if (!Objects.equals(server, host) || !Objects.equals(localPlayer, local)) {
        roundStart = -1;
        announcedOpponent = null;
        matchId = null;
        ambiguousRematch = false;
        lastRoundOpponent = null;
        lastRoundResolved = true;
        matchEntries.clear();
      }
      server = host;
      localPlayer = local;
    }
  }

  public State state() {
    return state;
  }

  public boolean engaged() {
    return state == State.ENGAGED || state == State.ENDING;
  }

  public Statistics stats() {
    return stats;
  }

  public String opponent() {
    return opponent;
  }

  /** Whether a swing aimed at this entity belongs to the current engagement. */
  public boolean acceptsTarget(String id, String name) {
    return manualExchanges
        || !engaged()
        || (configuredMatch && opponentLabel == null)
        || (roundStart < 0 && !holds(lastTime))
        || Objects.equals(id, opponent)
        || (opponent != null
            && opponent.startsWith("announced:")
            && Objects.equals(name, announcedOpponent))
        || (queuedStart != null
            && queuedStart.opponent() != null
            && Objects.equals(name, queuedStart.opponent()));
  }

  // ---- combat events ------------------------------------------------------------------------

  public void accept(CombatEvent e) {
    if ((!config.tracking && !manualExchanges)
        || e.sequence() <= lastSequence
        || e.nanoTime() < lastTime) return;
    lastSequence = e.sequence();
    lastTime = e.nanoTime();
    if (e.kind() == Kind.DISCONNECT) {
      pendingUndecided.clear();
      if (engaged() && events.size() < 10000) events.add(e);
      if (configuredMatch) {
        endMatch(
            e.nanoTime(),
            new Candidate(
                Classification.INTERRUPTED,
                Source.DISCONNECT,
                Confidence.OBSERVED,
                Scope.MATCH,
                e.nanoTime(),
                null,
                e.sequence(),
                RANK_ENDPOINT,
                "Disconnected: " + e.detail()));
        serverSessionId = null;
        return;
      }
      if (engaged()) {
        // Nothing more arrives from a closed connection: finish now, keeping any stronger result,
        // so a quick reconnect or server switch cannot join or relabel this fight.
        queuedStart = null;
        offer(
            new Candidate(
                Classification.INTERRUPTED,
                Source.DISCONNECT,
                Confidence.OBSERVED,
                Scope.ENGAGEMENT,
                e.nanoTime(),
                null,
                e.sequence(),
                RANK_ENDPOINT,
                "Disconnected: " + e.detail()));
        finalizeWith(e.nanoTime(), candidate);
      }
      serverSessionId = null;
      return;
    }
    if (e.kind() == Kind.WORLD_CHANGE
        && engaged()
        && !configuredMatch
        && !manualExchanges
        && roundStart < 0
        && hasCombat())
      // An unannounced opponent cannot follow you into another world; the next attack starts a
      // new fight instead of joining this one.
      endpoint(
          e.nanoTime(),
          new Candidate(
              Classification.UNKNOWN,
              Source.DISCONNECT,
              Confidence.OBSERVED,
              Scope.ENGAGEMENT,
              e.nanoTime(),
              null,
              e.sequence(),
              RANK_ENDPOINT,
              "World changed"));
    // If a lone unhealed teleport (ender pearl) was pending and combat continues with the same
    // opponent, cancel the tentative endpoint rather than splitting the fight.
    if (engaged()
        && tentativeLoneTeleport
        && (e.kind() == Kind.ATTACK
                && !AttackObservations.empty(e)
                && Objects.equals(e.target(), opponent)
            || e.kind() == Kind.DAMAGE_IN && e.attributedTo(opponent))) {
      candidate = null;
      endDeadline = -1;
      endpointAt = -1;
      tentativeLoneTeleport = false;
      state = State.ENGAGED;
    }
    // The next attack on someone ends a pending result's wait, as does a hit from an opponent who
    // was out: that is their next life and a new fight. Clicking air after a kill does not, so a
    // server message a moment later can still decide it.
    if (engaged()
        && endDeadline >= 0
        && (e.kind() == Kind.ATTACK && e.target() != null && !AttackObservations.empty(e)
            || (opponentGone || configuredMatch && roundClosed) && e.attributedTo(opponent)))
      flush(e.nanoTime(), "Ended");
    if (!engaged()) {
      if (configured()) {
        captureLimitation = "Missing start announcement; combat capture suppressed";
        return;
      }
      if (e.kind() == Kind.JUMP || e.kind() == Kind.JUMP_INPUT) {
        if (prelude.size() == 32) prelude.removeFirst();
        prelude.addLast(e);
        return;
      }
      if (AttackObservations.outgoing(e) && (e.target() != null || manualExchanges))
        begin(Objects.toString(e.target(), "unattributed"), e.nanoTime());
      else if (e.kind() == Kind.DAMAGE_IN
          && e.actor() != null
          && (e.context() == null
              || e.context().attribution() == null
              || e.context().attribution() != Attribution.UNATTRIBUTED))
        begin(e.actor(), e.nanoTime());
      else return;
    }
    if (configuredMatch && opponentLabel == null) {
      String id =
          e.kind() == Kind.ATTACK ? e.target() : e.kind() == Kind.DAMAGE_IN ? e.actor() : null;
      String name = id == null ? null : labeler.apply(id);
      if (name != null) {
        opponent = id;
        opponentLabel = announcedOpponent = name;
        notes.add("Opponent bound from combat observation; start announcement did not name it");
      }
    }
    if (opponent != null && opponent.startsWith("announced:")) {
      String id =
          e.kind() == Kind.ATTACK ? e.target() : e.kind() == Kind.DAMAGE_IN ? e.actor() : null;
      if (id != null && Objects.equals(labeler.apply(id), announcedOpponent)) {
        opponent = id;
        opponentLabel = labeler.apply(id);
      }
    }
    // A swing at someone else is a stray, uncounted, when it missed (no attack reached the server)
    // or is a lone hit during a live exchange; otherwise it starts a fight with them.
    boolean stray = false;
    if (AttackObservations.outgoing(e)
        && e.target() != null
        && !e.target().equals(opponent)
        && !attacks.duplicate(e)
        && (roundStart < 0 || manualExchanges)
        && !(stray = !manualExchanges && AttackObservations.empty(e) || straysFrom(e))) {
      if (manualExchanges) {
        finish(e.nanoTime(), Outcome.INTERRUPTED, "Manual exchange target changed");
        clearMatchContext();
      }
      if (opponentGone)
        finalizeWith(
            e.nanoTime(),
            new Candidate(
                Classification.UNKNOWN,
                Source.OPPONENT_REMOVED,
                Confidence.OBSERVED,
                Scope.ENGAGEMENT,
                e.nanoTime(),
                null,
                null,
                RANK_ENDPOINT,
                "Opponent died or left; new target"));
      else
        finalizeWith(
            e.nanoTime(),
            new Candidate(
                Classification.INTERRUPTED,
                Source.TARGET_CHANGE,
                Confidence.OBSERVED,
                Scope.ENGAGEMENT,
                e.nanoTime(),
                null,
                e.sequence(),
                RANK_ENDPOINT,
                "Target changed"));
      begin(e.target(), e.nanoTime());
    }
    if ((e.kind() == Kind.HURT || e.kind() == Kind.CRIT) && !Objects.equals(e.target(), opponent))
      return;
    if (e.kind() == Kind.REMOVED
        && e.target() != null
        && !"local".equals(e.target())
        && !Objects.equals(e.target(), opponent)) return;
    if ((e.kind() == Kind.SPECTATOR || e.kind() == Kind.TELEPORT)
        && !"local".equals(e.target())
        && !Objects.equals(e.target(), opponent)) return;
    // One server damage observation per actor and tick: duplicates cannot double count.
    if (e.kind() == Kind.DAMAGE_IN
        && e.attributedTo(opponent)
        && e.clientTick() != null
        && Objects.equals(lastIncomingTick, e.clientTick())) return;
    if (events.size() >= 9000
        && (e.kind() == Kind.MOTION
            || e.kind() == Kind.JUMP_INPUT
            || e.kind() == Kind.VELOCITY)) return;
    if (events.size() >= 10000 && manualExchanges) {
      // A manual parent owns these nested scopes. Never split an outgoing two-tick group,
      // drop its boundary input, or cut off a still-pending bounded confirmation window.
      expirePending(e.nanoTime());
      if (pending.isEmpty() && !attacks.duplicate(e)) {
        String target = opponent;
        finish(e.nanoTime(), Outcome.INTERRUPTED, "Manual measurement event limit");
        clearMatchContext();
        begin(target, e.nanoTime());
      }
    } else if (events.size() >= 10000) {
      finalizeWith(
          e.nanoTime(),
          new Candidate(
              Classification.INTERRUPTED,
              Source.EVENT_LIMIT,
              Confidence.OBSERVED,
              Scope.ENGAGEMENT,
              e.nanoTime(),
              null,
              e.sequence(),
              RANK_ENDPOINT,
              "Event limit"));
      return;
    }
    events.add(e);
    AttackObservations.Observation observation = null;
    if (e.kind() == Kind.ATTACK) {
      if (!AttackObservations.outgoing(e)) return;
      observation =
          attacks.observe(
              e, (!configuredMatch && !stray) || Objects.equals(e.target(), opponent));
      e = observation.event();
      if (observation.upgraded()) {
        var canonical = e;
        var kept = new ArrayList<>(pending);
        pending.clear();
        for (var p : kept) pending.addLast(p.sequence() == canonical.sequence() ? canonical : p);
      }
      if (!observation.newlyEligible()) return; // duplicates remain raw; no analytic side effects
    }
    if (configuredMatch
        && roundClosed
        && ((e.kind() == Kind.ATTACK && e.target() != null && e.target().equals(opponent))
            || (e.kind() == Kind.DAMAGE_IN && e.attributedTo(opponent))))
      openConfiguredRound(roundNumber + 1, e.nanoTime());
    if (e.kind() == Kind.JUMP || e.attributedTo(opponent)) {
      if (jumpWindow.size() == 128) jumpWindow.removeFirst();
      jumpWindow.addLast(e);
      while (!jumpWindow.isEmpty()
          && e.clientTick() != null
          && jumpWindow.peekFirst().clientTick() != null
          && e.clientTick() - jumpWindow.peekFirst().clientTick() > 20) jumpWindow.removeFirst();
    }
    expirePending(e.nanoTime());
    switch (e.kind()) {
      case ATTACK -> {
        if (e.attack().rayContact()) stats.contacts++;
        if (e.attack() != null) {
          long attackId = e.sequence();
          pending.removeIf(p -> p.sequence() == attackId);
          if (pending.size() == 64) pending.removeFirst();
          pending.addLast(e);
        }
        // Track melee hits on the opponent for kill/respawn timing (as in Vantage's FightTracker),
        // even when a server cancels the lethal damage event before teleporting or removing them.
        if (!AttackObservations.empty(e) && Objects.equals(e.target(), opponent))
          lastHitAt = Math.max(lastHitAt, e.nanoTime());
        lastActivity = e.nanoTime();
        state = State.ENGAGED;
      }
      case HURT -> confirm(e);
      case DAMAGE_IN -> {
        if (e.attributedTo(opponent)) {
          opponentGone = false; // They are back.
          opponentRemovedAt = -1;
          lastIncomingTick = e.clientTick();
          lastIncomingAt = e.nanoTime();
          lastHurtAt = Math.max(lastHurtAt, e.nanoTime());
          stats.incoming++;
          updateJumpCandidates();
          lastActivity = e.nanoTime();
          state = State.ENGAGED;
        } else if (e.actor() != null) stats.thirdPartyIncoming++;
        else {
          stats.unattributedIncoming++;
          lastHurtAt = Math.max(lastHurtAt, e.nanoTime());
        }
      }
      case SHIELD -> shield(e);
      case REMOVED -> {
        if (Objects.equals(e.target(), opponent)) {
          opponentGone = true;
          opponentRemovedAt = e.nanoTime();
          if (!configuredMatch) opponentRemoved(e);
        }
      }
      case JUMP -> updateJumpCandidates();
      case DEATH -> {
        if (configuredMatch) {
          if (Objects.equals(e.target(), opponent)) opponentGone = true;
          break; // A death is an observation within a match, never its boundary.
        }
        if ("local".equals(e.target())) {
          if (outlived("death")) break;
          tentativeLoneTeleport = false;
          endpoint(
              e.nanoTime(),
              new Candidate(
                  Classification.INFERRED_LOSS,
                  Source.LOCAL_DEATH,
                  Confidence.INFERRED,
                  namedRound() ? Scope.ROUND : Scope.ENGAGEMENT,
                  e.nanoTime(),
                  null,
                  e.sequence(),
                  RANK_WEAK_RESULT,
                  "Local death observed; killer not confirmed"));
        } else if (Objects.equals(e.target(), opponent))
          opponentOut(e, Source.OPPONENT_DEATH, "Opponent death observed");
      }
      case SPECTATOR -> {
        if (configuredMatch) break; // The server's announcement decides a configured match.
        if ("local".equals(e.target())) {
          if (outlived("spectator switch")) break;
          tentativeLoneTeleport = false;
          endpoint(
              e.nanoTime(),
              new Candidate(
                  Classification.INFERRED_LOSS,
                  Source.LOCAL_SPECTATOR,
                  Confidence.INFERRED,
                  namedRound() ? Scope.ROUND : Scope.ENGAGEMENT,
                  e.nanoTime(),
                  null,
                  e.sequence(),
                  RANK_LAST_EXCHANGE,
                  "Switched to spectator mode"));
        } else opponentOut(e, Source.OPPONENT_SPECTATOR, "Opponent switched to spectator mode");
      }
      case TELEPORT -> {
        if (!configuredMatch) teleport(e);
      }
      default -> {}
    }
  }

  /** You hit the opponent within {@link #LAST_EXCHANGE_NANOS} before {@code at}. */
  private boolean recentlyHit(long at) {
    return lastHitAt >= 0 && at - lastHitAt <= LAST_EXCHANGE_NANOS;
  }

  /** You took damage within {@link #LAST_EXCHANGE_NANOS} before {@code at}. */
  private boolean recentlyHurt(long at) {
    return lastHurtAt >= 0 && at - lastHurtAt <= LAST_EXCHANGE_NANOS;
  }

  /**
   * Your death or spectator switch after the opponent was already out (an FFA third party catching
   * you after a kill) is not this opponent's doing and does not decide the fight.
   */
  private boolean outlived(String what) {
    if (!opponentGone) return false;
    notes.add("Your " + what + " came after the opponent was out; not counted against you");
    return true;
  }

  /** You are still trading hits with the opponent: the last exchange is recent and they are here. */
  private boolean holds(long at) {
    long last = Math.max(lastConfirmedHitAt, lastIncomingAt);
    return !opponentGone && last >= 0 && at - last <= LAST_EXCHANGE_NANOS;
  }

  /**
   * One hit on a passer-by during a live exchange stays inside the fight, uncounted, so a brawl does
   * not split one fight in two. A second hit on the same target soon after means you switched.
   */
  private boolean straysFrom(CombatEvent e) {
    if (manualExchanges || !holds(e.nanoTime())) return false;
    if (Objects.equals(strayTarget, e.target())
        && e.nanoTime() - strayAt <= LAST_EXCHANGE_NANOS) return false;
    strayTarget = e.target();
    strayAt = e.nanoTime();
    return true;
  }

  /**
   * The opponent died or switched to spectator during the fight (Vantage verdict): an inferred win
   * that any server kill or match message outranks.
   */
  private void opponentOut(CombatEvent e, Source source, String reason) {
    opponentGone = true;
    tentativeLoneTeleport = false;
    endpoint(
        e.nanoTime(),
        new Candidate(
            Classification.INFERRED_WIN,
            source,
            Confidence.INFERRED,
            Scope.ENGAGEMENT,
            e.nanoTime(),
            null,
            e.sequence(),
            RANK_LAST_EXCHANGE,
            reason));
  }

  /**
   * Opponent vanished from the client world (Vantage verdict): paired with your teleport it is a
   * round/arena reset decided by who took the last hit; alone within 2 s of your hit it is a win.
   */
  private void opponentRemoved(CombatEvent e) {
    long now = e.nanoTime();
    boolean pairedWithLocal =
        localTeleportAt >= 0 && Math.abs(now - localTeleportAt) <= PAIRED_TELEPORT_NANOS;
    if (pairedWithLocal) {
      long at = Math.min(localTeleportAt, now);
      if (recentlyHit(at) || recentlyHurt(at)) {
        Classification c =
            lastHurtAt > lastHitAt ? Classification.INFERRED_LOSS : Classification.INFERRED_WIN;
        pairedTeleportEndpoint(
            now, e.sequence(), c, "Both players reset right after the last exchange");
      }
      return;
    }
    if (lastHitAt >= 0 && now - lastHitAt <= REMOVAL_AFTER_HIT_NANOS) {
      tentativeLoneTeleport = false;
      endpoint(
          now,
          new Candidate(
              Classification.INFERRED_WIN,
              Source.OPPONENT_REMOVED,
              Confidence.INFERRED,
              Scope.ENGAGEMENT,
              now,
              null,
              e.sequence(),
              RANK_LAST_EXCHANGE,
              "Opponent vanished right after your hit"));
    }
  }

  /**
   * A large position change (>16 blocks), adapted from Vantage's FightTracker.verdict (MIT):
   * paired resets (both moved, or you moved and the opponent vanished) credit whoever landed the
   * last hit; a lone teleport right after taking/landing a hit is a respawn loss/win (cancelled if
   * combat with the same opponent continues during the grace window, so ender pearls do not split
   * fights).
   */
  private void teleport(CombatEvent e) {
    boolean local = "local".equals(e.target());
    long now = e.nanoTime();
    if (local) localTeleportAt = now;
    else opponentTeleportAt = now;
    boolean pairedTeleports =
        localTeleportAt >= 0
            && opponentTeleportAt >= 0
            && Math.abs(localTeleportAt - opponentTeleportAt) <= PAIRED_TELEPORT_NANOS;
    boolean pairedWithRemoval =
        local
            && opponentRemovedAt >= 0
            && Math.abs(now - opponentRemovedAt) <= PAIRED_TELEPORT_NANOS;
    if (pairedTeleports || pairedWithRemoval) {
      long otherAt = pairedTeleports ? opponentTeleportAt : opponentRemovedAt;
      long at = Math.min(localTeleportAt, otherAt);
      if (recentlyHit(at) || recentlyHurt(at)) {
        Classification c =
            lastHurtAt > lastHitAt ? Classification.INFERRED_LOSS : Classification.INFERRED_WIN;
        pairedTeleportEndpoint(
            now, e.sequence(), c, "Both players sent back right after the last exchange");
      }
      return;
    }
    if (opponentGone) return; // A reset after they were out names no one.
    boolean healed =
        local && e.context() != null && e.context().health() != null && e.context().health() >= 1;
    if (local && recentlyHurt(now)) {
      tentativeLoneTeleport = !healed;
      endpoint(
          now,
          new Candidate(
              Classification.INFERRED_LOSS,
              Source.RESPAWN_TELEPORT,
              Confidence.INFERRED,
              namedRound() ? Scope.ROUND : Scope.ENGAGEMENT,
              now,
              null,
              e.sequence(),
              RANK_LAST_EXCHANGE,
              "You sent back right after taking a hit"));
    } else if (!local && recentlyHit(now)) {
      tentativeLoneTeleport = true;
      endpoint(
          now,
          new Candidate(
              Classification.INFERRED_WIN,
              Source.RESPAWN_TELEPORT,
              Confidence.INFERRED,
              namedRound() ? Scope.ROUND : Scope.ENGAGEMENT,
              now,
              null,
              e.sequence(),
              RANK_LAST_EXCHANGE,
              "Opponent sent back right after your hit"));
    }
  }

  private void pairedTeleportEndpoint(long now, Long seq, Classification c, String reason) {
    tentativeLoneTeleport = false;
    var next =
        new Candidate(
            c,
            Source.RESPAWN_TELEPORT,
            Confidence.INFERRED,
            namedRound() ? Scope.ROUND : Scope.ENGAGEMENT,
            now,
            null,
            seq,
            RANK_LAST_EXCHANGE,
            reason);
    // Completing a paired reset replaces the first half's tentative lone-teleport/removal candidate
    // rather than treating the two halves of one reset as contradictory evidence.
    if (candidate != null
        && (candidate.source() == Source.RESPAWN_TELEPORT
            || candidate.source() == Source.OPPONENT_REMOVED)
        && candidate.rank() == RANK_LAST_EXCHANGE
        && Math.abs(now - candidate.at()) <= PAIRED_TELEPORT_NANOS) {
      candidate = next;
      if (endDeadline < 0) {
        endDeadline = now + graceNanos();
        endpointAt = now;
        state = State.ENDING;
      }
      return;
    }
    endpoint(now, next);
  }

  private void expirePending(long now) {
    while (!pending.isEmpty()
        && now - pending.peekFirst().nanoTime() > policy.correlationMillis() * 1e6) {
      var expired = pending.removeFirst();
      attacks.expire(expired);
    }
  }

  private CombatEvent matchPending(String target) {
    return matchPending(target, false);
  }

  private CombatEvent matchPending(String target, boolean allowShieldUpgrade) {
    // An empty swing sends no attack packet, so server evidence can never confirm one; matching it
    // would credit the next real hit with the swing's out-of-range miss distance.
    for (var p : pending)
      if (Objects.equals(p.target(), target)
          && !AttackObservations.empty(p)
          && (!attacks.resolved(p.sequence())
              || allowShieldUpgrade
                  && "SHIELD_BLOCK".equals(stats.attackClassifications.get(p.sequence()))))
        return p;
    return null;
  }

  private void confirm(CombatEvent e) {
    if (e.clientTick() != null && Objects.equals(lastConfirmedTick, e.clientTick())) return;
    if (e.confidence() != Confidence.CONFIRMED
        || !"local".equals(e.actor())
        || !"local-melee-source".equals(e.detail())) return;
    CombatEvent match = matchPending(e.target(), true);
    if (match == null) return;
    pending.remove(match);
    lastConfirmedTick = e.clientTick();
    var old =
        "SHIELD_BLOCK".equals(stats.attackClassifications.get(match.sequence()))
            ? evaluations.stream()
                .filter(ev -> ev.attackSequence() == match.sequence() && ev.shield())
                .findFirst()
                .orElse(null)
            : null;
    if (old != null) evaluations.remove(old);
    attacks.classify(match.sequence(), AttackObservations.Classification.HIT);
    stats.hit(match.attack());
    opponentGone = false; // They are back.
    opponentRemovedAt = -1;
    lastConfirmedHitAt = e.nanoTime();
    lastHitAt = Math.max(lastHitAt, e.nanoTime());
    lastActivity = e.nanoTime();
    state = State.ENGAGED;
    evaluations.add(
        new FightRecord.Evaluation(
            match.sequence(), e.sequence(), Confidence.INFERRED, FightRecord.Evaluation.HIT));
  }

  /**
   * Shield sounds. An opponent BLOCK or DISABLE consumes the oldest pending local attack against
   * the opponent within the correlation window; vanilla 1.21.11 sends no damage event for a blocked
   * hit, so the attack is no longer uncertain. Local blocks are defensive observations whose
   * attacker is not reported.
   */
  private void shield(CombatEvent e) {
    var ctx = e.context();
    if (ctx == null) return;
    boolean disable = "DISABLE".equals(ctx.shield());
    if ("opponent".equals(ctx.subject())) {
      CombatEvent match = matchPending(opponent);
      if (match == null) return;
      attacks.classify(match.sequence(), AttackObservations.Classification.SHIELD_BLOCK);
      stats.blocked();
      lastActivity = e.nanoTime();
      evaluations.add(
          new FightRecord.Evaluation(
              match.sequence(),
              e.sequence(),
              Confidence.INFERRED,
              disable
                  ? FightRecord.Evaluation.SHIELD_DISABLE
                  : FightRecord.Evaluation.SHIELD_BLOCK));
    } else if ("local".equals(ctx.subject())) {
      // Sound locality does not identify an attacker; it only keeps the engagement alive.
      lastActivity = e.nanoTime();
    }
  }

  private void updateJumpCandidates() {
    for (var j : JumpResets.analyze(List.copyOf(jumpWindow), policy.jumpWindowTicks(), opponent))
      if (j.grade() == JumpResets.Grade.IDEAL_CANDIDATE
          || j.grade() == JumpResets.Grade.ATTEMPT_CANDIDATE)
        liveJumpCandidates.add(j.jumpSequence());
    stats.jumpCandidates = liveJumpCandidates.size();
  }

  private void begin(String target, long time) {
    opponent = target;
    opponentLabel = target.startsWith("announced:") ? announcedOpponent : labeler.apply(target);
    // Announced names are checked against resolved entity names before attaching a round.
    if (announcedOpponent != null && !Objects.equals(announcedOpponent, opponentLabel)) {
      roundStart = -1;
      announcedOpponent = null;
      matchId = null;
      matchEntries.clear();
      roundId = null;
      notes.clear();
    }
    if (roundStart < 0) {
      matchEntries.clear();
      roundId = null;
      matchId = null;
      roundNumber = null;
      notes.clear();
      ambiguousRematch = false;
    }
    freshRecording(time);
  }

  /**
   * A configured match continues after its round was recorded: the next round is its own fight
   * against the same opponent, with fresh observations and evidence.
   */
  private void nextRound(long time) {
    freshRecording(time);
    roundId = UUID.randomUUID().toString();
    matchEntries.clear();
    notes.clear();
  }

  private void freshRecording(long time) {
    endDeadline = -1;
    endpointAt = -1;
    candidate = null;
    opponentGone = false;
    tentativeLoneTeleport = false;
    strayTarget = null;
    strayAt = -1;
    heldResult = null;
    start = lastActivity = time;
    startEpoch = System.currentTimeMillis();
    stats = new Statistics();
    stats.countCritsAndCombos();
    attacks = new AttackObservations(stats);
    events.clear();
    for (var e : prelude) if (time - e.nanoTime() <= 250_000_000L) events.add(e);
    prelude.clear();
    jumpWindow.clear();
    jumpWindow.addAll(events);
    liveJumpCandidates.clear();
    if (!events.isEmpty()) {
      start = events.getFirst().nanoTime();
      startEpoch -= (time - start) / 1_000_000;
    }
    evaluations.clear();
    policy = FightRecord.Policy.of(config);
    pending.clear();
    lastConfirmedTick = null;
    lastIncomingTick = null;
    lastHitAt =
        lastConfirmedHitAt =
            lastIncomingAt =
                lastHurtAt = localTeleportAt = opponentTeleportAt = opponentRemovedAt = -1;
    state = State.ENGAGED;
  }

  public void tick(long now) {
    expireHeld(now);
    if (!engaged()) return;
    expirePending(now);
    if (configuredMatch && !manualExchanges) {
      if (!config.tracking) finish(now, Outcome.INTERRUPTED, "Automatic capture disabled");
      else if (endDeadline >= 0 && now >= endDeadline) finalizeWith(now, candidate);
      else if (queuedStart != null && now - queuedAt >= 2_000_000_000L) {
        endMatch(
            now,
            new Candidate(
                Classification.INTERRUPTED,
                Source.ROUND_BOUNDARY,
                Confidence.OBSERVED,
                Scope.MATCH,
                queuedAt,
                null,
                null,
                RANK_ENDPOINT,
                "New named match; previous end announcement missing"));
      } else if (matchEndMarker >= 0 && now - matchEndMarker >= graceNanos()) {
        endMatch(
            now,
            new Candidate(
                Classification.UNKNOWN,
                Source.SERVER_MATCH_RESULT,
                Confidence.OBSERVED,
                Scope.MATCH,
                matchEndMarker,
                null,
                null,
                RANK_MATCH,
                "Observed match end; result announcement missing"));
      } else if (!missingEndNoted && now - lastActivity > config.inactivitySeconds * 1e9) {
        missingEndNoted = true;
        captureLimitation = "Awaiting match end; inactivity ignored on configured server";
        notes.add(captureLimitation);
      }
      return;
    }
    if (endDeadline >= 0) {
      if (now >= endDeadline) flush(now, "Ended");
      return;
    }
    double inactivity =
        manualExchanges && roundStart >= 0
            ? config.serverInactivitySeconds
            : config.inactivitySeconds;
    if (now - lastActivity > inactivity * 1e9)
      finalizeWith(
          now,
          new Candidate(
              Classification.UNKNOWN,
              Source.INACTIVITY,
              Confidence.OBSERVED,
              Scope.ENGAGEMENT,
              now,
              null,
              null,
              RANK_ENDPOINT,
              "Inactivity"));
    else if (now - lastActivity > inactivity * .75e9) state = State.ENDING;
  }

  /**
   * External finalization (client stop, configuration reset, tests). A pending result already
   * established by evidence is kept; the external reason is noted.
   */
  public void finish(long now, Outcome outcome, String reason) {
    if (!engaged()) return;
    if (candidate != null && candidate.rank() > RANK_ENDPOINT) {
      notes.add("Finalized early: " + reason);
      String match = matchId;
      finalizeWith(now, candidate);
      // A recorded round leaves its match open for the next round; finishing ends the match too.
      if (!engaged() || !configuredMatch || !Objects.equals(match, matchId)) return;
    }
    finalizeWith(
        now,
        new Candidate(
            Classification.of(outcome, false),
            reason != null && reason.startsWith("Client") ? Source.CLIENT : Source.EXTERNAL,
            outcome == Outcome.WIN || outcome == Outcome.LOSS
                ? Confidence.INFERRED
                : Confidence.OBSERVED,
            Scope.ENGAGEMENT,
            now,
            null,
            null,
            RANK_ENDPOINT,
            reason));
  }

  /**
   * Ends a configured match. A round result still waiting for its grace is recorded first as that
   * round's fight; the match then closes without recording the empty next round.
   */
  private void endMatch(long now, Candidate c) {
    if (candidate != null && candidate.scope() == Scope.ROUND && candidate.rank() > RANK_ENDPOINT) {
      String match = matchId;
      finalizeWith(now, candidate);
      if (!engaged() || !Objects.equals(match, matchId)) return;
    }
    finalizeWith(now, c);
  }

  /** A copy of the statistics with critical hits and combos counted from the observations. */
  private Statistics countedStats() {
    var copy = stats.copy();
    CritsAndCombos.of(events, evaluations, opponent).countInto(copy);
    return copy;
  }

  private boolean hasCombat() {
    for (var e : events)
      if (e.kind() == Kind.ATTACK || e.kind() == Kind.HURT || e.kind() == Kind.DAMAGE_IN)
        return true;
    return false;
  }

  private void finalizeWith(long now, Candidate c) {
    if (!engaged()) return;
    state = State.FINALIZED;
    // Automatic fights are saved only when decided as Win or Loss; manual sessions and
    // measurement-fixture callers (keepUnexchanged) keep undecided scopes.
    boolean keep = manualExchanges || keepUnexchanged || winOrLoss(c.classification());
    // A configured match whose last round is already recorded: a result or end arriving after that
    // round's grace finds an empty next round, which is not a fight.
    boolean recorded = keep && !(configuredMatch && roundsRecorded > 0 && !hasCombat());
    if (recorded) {
      record(now, c);
    } else if (!configuredMatch
        && !manualExchanges
        && !keepUnexchanged
        && hasCombat()
        && c.source() != Source.DISCONNECT
        && c.source() != Source.CLIENT) {
      // Hold briefly so a kill or result message arriving up to 6 s later (as in Vantage) can
      // still decide and save this fight; otherwise it is dropped without saving.
      holdUndecided(now);
    }
    endDeadline = -1;
    endpointAt = -1;
    candidate = null;
    tentativeLoneTeleport = false;
    matchEndMarker = -1;
    pending.clear();
    if (configuredMatch) {
      if (c.scope() == Scope.ROUND && queuedStart == null) {
        // Each round is its own fight; the match stays open for the next one.
        if (recorded) roundsRecorded++;
        nextRound(now);
        return;
      }
      var next = queuedStart;
      long nextAt = queuedAt;
      String nextHost = server, nextLocal = localPlayer;
      clearMatchContext();
      captureLimitation = "Waiting for next start announcement";
      if (next != null
          && config.tracking
          && !manualExchanges
          && (c.source() == Source.SERVER_MATCH_RESULT
              || c.source() == Source.SERVER_ROUND_RESULT
              || c.source() == Source.ROUND_BOUNDARY))
        configuredAnnouncement(nextHost, nextLocal, next, nextAt);
      return;
    }
    if (queuedStart == null) {
      if (c.scope() == Scope.ROUND && announcedOpponent != null && matchId != null) {
        // A best-of match continues: the next engagement belongs to the same scoped match even
        // when the server sends no round-start message (PVPHQ best-of formats).
        roundStart = now;
        roundId = UUID.randomUUID().toString();
        roundNumber = roundNumber == null ? null : roundNumber + 1;
        matchEntries.clear();
        notes.clear();
        ambiguousRematch = false;
      } else {
        roundStart = -1;
        announcedOpponent = null;
      }
    }
  }

  private void holdUndecided(long now) {
    expirePending(Long.MAX_VALUE);
    stats.jumpCandidates =
        (int)
            JumpResets.analyze(events, policy.jumpWindowTicks(), opponent).stream()
                .filter(
                    j ->
                        j.grade() == JumpResets.Grade.IDEAL_CANDIDATE
                            || j.grade() == JumpResets.Grade.ATTEMPT_CANDIDATE)
                .count();
    while (pendingUndecided.size() >= MAX_HELD_UNDECIDED) pendingUndecided.removeFirst();
    pendingUndecided.addLast(
        new HeldFight(
            server,
            localPlayer,
            opponent,
            opponentLabel,
            other(),
            start,
            startEpoch,
            now,
            Math.max(0, now - start),
            countedStats(),
            List.copyOf(events),
            policy,
            List.copyOf(evaluations),
            List.copyOf(matchEntries),
            List.copyOf(notes),
            roundId,
            matchId,
            roundNumber,
            serverSessionId));
  }

  private void expireHeld(long now) {
    while (!pendingUndecided.isEmpty()
        && now - pendingUndecided.peekFirst().endedAt() > POST_END_CHAT_NANOS)
      pendingUndecided.removeFirst();
  }

  private void resolveHeldByChat(
      String host, String local, String raw, Announcements.Origin origin, long now) {
    expireHeld(now);
    if (pendingUndecided.isEmpty()) return;
    var list = new ArrayList<>(pendingUndecided);
    for (int i = list.size() - 1; i >= 0; i--) {
      var held = list.get(i);
      if (!Objects.equals(held.server(), host) || !Objects.equals(held.localPlayer(), local))
        continue;
      var parsed = Announcements.readChat(raw, local, held.matchName(), origin);
      if (parsed.isEmpty()) continue;
      pendingUndecided.remove(held);
      var r = parsed.get();
      boolean win = r.outcome() == Outcome.WIN;
      var entries = new ArrayList<>(held.matchEntries());
      int index = -1;
      if (entries.size() < 512) {
        entries.add(
            new MatchEvidence.Entry(
                now,
                r.killMessage() ? Announcements.Kind.KILL.name() : Announcements.Kind.RESULT.name(),
                r.killMessage() ? "chat-kill" : "chat-result",
                origin.name(),
                raw,
                true));
        index = entries.size() - 1;
      }
      var resolution =
          new Resolution(
              win ? Classification.INFERRED_WIN : Classification.INFERRED_LOSS,
              r.killMessage() ? Source.SERVER_KILL_MESSAGE : Source.GENERIC_RESULT,
              Confidence.INFERRED,
              Scope.ENGAGEMENT,
              now,
              index < 0 ? null : index,
              null,
              held.notes(),
              false);
      recorder.accept(
          new FightRecord(
              FightRecord.SCHEMA,
              UUID.randomUUID().toString(),
              held.startEpoch(),
              System.currentTimeMillis(),
              held.durationNanos(),
              held.opponent(),
              resolution.outcome(),
              (r.killMessage() ? "Chat kill message" : "Chat result") + " after fight ended",
              held.stats(),
              held.events(),
              held.policy(),
              held.evaluations(),
              held.opponentLabel(),
              new MatchEvidence(
                  held.server(),
                  held.localPlayer(),
                  held.roundId(),
                  Confidence.INFERRED,
                  List.copyOf(entries),
                  held.start(),
                  held.matchId(),
                  held.roundNumber(),
                  List.of(),
                  held.serverSessionId()),
              resolution));
      lastRoundOpponent = held.matchName();
      lastRoundResolved = true;
      return;
    }
  }

  private void record(long now, Candidate c) {
    expirePending(Long.MAX_VALUE);
    stats.jumpCandidates =
        (int)
            JumpResets.analyze(events, policy.jumpWindowTicks(), opponent).stream()
                .filter(
                    j ->
                        j.grade() == JumpResets.Grade.IDEAL_CANDIDATE
                            || j.grade() == JumpResets.Grade.ATTEMPT_CANDIDATE)
                .count();
    var resolution =
        new Resolution(
            c.classification(),
            c.source(),
            c.confidence(),
            c.scope(),
            c.at(),
            c.evidenceIndex() == null || c.evidenceIndex() < 0 ? null : c.evidenceIndex(),
            c.eventSequence(),
            List.copyOf(notes),
            false);
    recorder.accept(
        new FightRecord(
            FightRecord.SCHEMA,
            UUID.randomUUID().toString(),
            startEpoch,
            System.currentTimeMillis(),
            Math.max(0, now - start),
            opponent,
            c.classification().outcome(),
            c.reason(),
            countedStats(),
            List.copyOf(events),
            policy,
            List.copyOf(evaluations),
            opponentLabel,
            new MatchEvidence(
                server,
                localPlayer,
                roundId,
                c.confidence(),
                List.copyOf(matchEntries),
                start,
                matchId,
                roundNumber,
                configuredMatch ? configuredRounds(now) : List.of(),
                serverSessionId),
            resolution));
    lastRoundOpponent = opponentLabel != null ? opponentLabel : announcedOpponent;
    lastRoundResolved = decisive(c.classification());
  }

  /** Configured environments own the match and its rounds; measurement exchanges end neither. */
  private void configuredAnnouncement(
      String host, String local, Announcements.Message m, long now) {
    host = Announcements.normalizeHost(host);
    decisionAt = now;
    decision = "Rejected: missing active match or trusted host/surface rule";
    if (engaged() && (!Objects.equals(server, host) || !Objects.equals(localPlayer, local))) {
      decision = "Rejected: different connection or local participant";
      return;
    }
    if (!m.trusted()) {
      if (engaged()) addEvidence(m, now, false);
      return;
    }
    var environment = Announcements.environment(host);
    if (environment == null || !m.rule().startsWith(environment.id() + "-")) {
      decision = "Rejected: rule belongs to another environment";
      return;
    }
    boolean starts = m.kind() == Announcements.Kind.START;
    boolean roundStarts = m.kind() == Announcements.Kind.ROUND_START;
    if (starts || roundStarts) {
      if (engaged()) {
        if (roundStarts) {
          int n = m.roundNumber() == null ? roundNumber : m.roundNumber();
          if (n > roundNumber) {
            String match = matchId;
            closeRound(now);
            if (!engaged() || !Objects.equals(match, matchId)) return;
            openConfiguredRound(n, now);
          } else if (n < roundNumber) {
            addEvidence(m, now, false);
            decision = "Rejected: stale round number";
            return;
          }
          addEvidence(m, now, true);
          decision = "Accepted round boundary within active match";
          return;
        }
        if (m.opponent() == null || Objects.equals(m.opponent(), announcedOpponent)) {
          decision = "Rejected: duplicate start while match remains active";
          return;
        }
        // An explicit new named match is evidence of abandonment, never a generic timeout.
        if (queuedStart == null || !Objects.equals(queuedStart.opponent(), m.opponent())) {
          queuedStart = m;
          queuedAt = now;
        }
        addEvidence(m, now, true);
        decision = "Accepted next named match; waiting briefly for previous result";
        return;
      } else if (roundStarts && !Integer.valueOf(1).equals(m.roundNumber())) return;
      clearMatchContext();
      if (serverSessionId == null
          || !Objects.equals(server, host)
          || !Objects.equals(localPlayer, local)) serverSessionId = UUID.randomUUID().toString();
      server = host;
      localPlayer = local;
      matchId = UUID.randomUUID().toString();
      roundId = UUID.randomUUID().toString();
      announcedOpponent = m.opponent();
      roundStart = now;
      begin("announced:" + Objects.toString(announcedOpponent, "?"), now);
      configuredMatch = true;
      missingEndNoted = false;
      roundNumber = m.roundNumber() == null ? 1 : m.roundNumber();
      openConfiguredRound(roundNumber, now);
      addEvidence(m, now, true);
      captureLimitation = "Awaiting server match result";
      decision = "Accepted configured match start";
      return;
    }
    if (!engaged() || !configuredMatch) return;
    if (m.kind() == Announcements.Kind.END) {
      if ((m.winner() != null || m.loser() != null) && !namesParticipant(m, local)) {
        addEvidence(m, now, false);
        decision = "Rejected: match end names a different participant";
        return;
      }
      matchEndMarker = now;
      addEvidence(m, now, true);
      decision = "Accepted explicit match end; awaiting result block";
      return;
    }
    if (m.kind() != Announcements.Kind.RESULT) {
      addEvidence(m, now, m.kind() == Announcements.Kind.BEGIN);
      decision = "Observed inside match; does not end configured capture";
      return;
    }
    String fingerprint = host + ":" + m.rule() + ":" + Announcements.normalize(m.original());
    Long previous = recentConfiguredResults.get(fingerprint);
    if (previous != null && now - previous < 2_000_000_000L) {
      decision = "Rejected: duplicate result in recent announcement block";
      return;
    }
    String winner = "local".equals(m.winner()) ? local : m.winner();
    String loser = "local".equals(m.loser()) ? local : m.loser();
    boolean pair = winner != null && loser != null;
    boolean participants =
        pair
            ? Objects.equals(winner, local) && Objects.equals(loser, other())
                || Objects.equals(loser, local) && Objects.equals(winner, other())
            : Objects.equals(winner, local)
                || Objects.equals(loser, local)
                || (other() != null
                    && (Objects.equals(winner, other()) || Objects.equals(loser, other())));
    if (!participants) {
      addEvidence(m, now, false);
      decision = "Rejected: result does not identify active participants";
      return;
    }
    boolean round = m.scope() == Scope.ROUND && matchEndMarker < 0;
    if (round && m.score() != null && m.score()[0] + m.score()[1] != roundNumber) {
      addEvidence(m, now, false);
      if (notes.size() < 128) notes.add("Round score does not match active round number");
      decision = "Rejected: round score does not match active round";
      return;
    }
    boolean win = Objects.equals(winner, local) || Objects.equals(loser, other());
    int index = addEvidence(m, now, true);
    recentConfiguredResults.put(fingerprint, now);
    if (recentConfiguredResults.size() > 128)
      recentConfiguredResults.remove(recentConfiguredResults.keySet().iterator().next());
    if (round) {
      if (!roundClosed && !rounds.isEmpty() && rounds.getLast().number() == roundNumber) {
        var r = rounds.getLast();
        rounds.set(
            rounds.size() - 1,
            new MatchEvidence.Round(
                r.number(),
                r.startNanos(),
                now,
                win ? Outcome.WIN : Outcome.LOSS,
                m.rule(),
                Confidence.CONFIRMED));
        roundClosed = true;
        // The round is its own fight. It waits briefly: the match result that often follows the
        // deciding round upgrades it; the next round's first exchange or start ends the wait.
        endpoint(
            now,
            new Candidate(
                win ? Classification.CONFIRMED_WIN : Classification.CONFIRMED_LOSS,
                Source.SERVER_ROUND_RESULT,
                Confidence.CONFIRMED,
                Scope.ROUND,
                now,
                index,
                null,
                RANK_ROUND,
                "Server round result / " + m.rule()),
            Math.max(graceNanos(), ROUND_RESULT_GRACE_NANOS));
      }
      decision = "Accepted round result; recorded as its own fight";
      return;
    }
    decision = "Accepted configured match result";
    finalizeWith(
        now,
        new Candidate(
            win ? Classification.CONFIRMED_WIN : Classification.CONFIRMED_LOSS,
            Source.SERVER_MATCH_RESULT,
            Confidence.CONFIRMED,
            Scope.MATCH,
            now,
            index,
            null,
            RANK_MATCH,
            "Server match result / " + m.rule()));
  }

  /**
   * A new round was announced: the previous one is recorded as its own fight, with its result if
   * one arrived, else without one when it saw combat. A countdown with no combat just continues.
   */
  private void closeRound(long now) {
    if (endDeadline >= 0) finalizeWith(now, candidate);
    else if (hasCombat())
      finalizeWith(
          now,
          new Candidate(
              Classification.UNKNOWN,
              Source.ROUND_BOUNDARY,
              Confidence.OBSERVED,
              Scope.ROUND,
              now,
              null,
              null,
              RANK_ENDPOINT,
              "New round announced; this round's result was not observed"));
  }

  private void openConfiguredRound(int number, long now) {
    if (!rounds.isEmpty() && !roundClosed) {
      var r = rounds.getLast();
      rounds.set(
          rounds.size() - 1,
          new MatchEvidence.Round(
              r.number(), r.startNanos(), now, null, null, Confidence.OBSERVED));
    }
    roundNumber = number;
    roundClosed = false;
    if (rounds.size() < 256)
      rounds.add(new MatchEvidence.Round(number, now, null, null, null, Confidence.OBSERVED));
    else captureLimitation = "Round metadata limit reached; later round outcomes omitted";
    pending.clear();
    lastIncomingTick = lastConfirmedTick = null;
  }

  private List<MatchEvidence.Round> configuredRounds(long now) {
    var copy = new ArrayList<>(rounds);
    if (!copy.isEmpty() && copy.getLast().endNanos() == null) {
      var r = copy.getLast();
      copy.set(
          copy.size() - 1,
          new MatchEvidence.Round(
              r.number(), r.startNanos(), now, r.outcome(), r.rule(), r.confidence()));
    }
    return List.copyOf(copy);
  }
}
