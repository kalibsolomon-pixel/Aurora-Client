package dev.phenomena.combat.tracking;

import dev.phenomena.combat.fights.FightRecord.Outcome;
import dev.phenomena.combat.fights.Resolution.Scope;
import java.util.*;
import java.util.regex.*;

/**
 * Pure server adapters. Rules see the actual packet channel, never the rendered chat log. Each rule
 * is matched against the whole normalized message, so relayed player chat that merely contains a
 * phrase cannot match. Formats were taken from the owner's server logs (see MEASUREMENT_AUDIT.md).
 */
public final class Announcements {
  public enum Origin {
    SYSTEM,
    PLAYER_CHAT,
    DISGUISED_CHAT,
    OVERLAY,
    TITLE,
    SUBTITLE,
    UNCERTAIN
  }

  public enum Kind {
    /** A round or match start naming the opponent. */
    START,
    /** A new round inside the current match (best-of formats). */
    ROUND_START,
    /** Countdown finished / match banner. Informational; never splits a round. */
    BEGIN,
    RESULT,
    KILL,
    END,
    /** Non-authoritative text kept as local evidence only (titles). */
    NOTE
  }

  /**
   * One interpreted announcement. {@code winner}/{@code loser} may be "local" for second-person
   * forms. {@code scope} says whether a result describes a whole match or one round. {@code
   * trusted} is true only for exact host-scoped adapter rules on the system channel.
   */
  public record Message(
      Kind kind,
      String winner,
      String loser,
      String opponent,
      String rule,
      String original,
      Origin origin,
      boolean trusted,
      Scope scope,
      boolean draw,
      Integer roundNumber,
      int[] score) {
    public Message(
        Kind kind,
        String winner,
        String loser,
        String opponent,
        String rule,
        String original,
        Origin origin,
        boolean trusted) {
      this(kind, winner, loser, opponent, rule, original, origin, trusted, null, false, null, null);
    }

    public boolean paired() {
      return winner != null && loser != null;
    }
  }

  public interface Rules {
    default ServerCompatibility.Adapter metadata() {
      return ServerCompatibility.unknown();
    }

    boolean supports(String host);

    Optional<Message> parse(String original, String normalized, Origin origin);
  }

  private static final String NAME = "([A-Za-z0-9_]{1,16})";
  private static final String SYM = "[^A-Za-z0-9_]*";
  // ---- Minemen (minemen.net, minemen.club)
  private static final Pattern MM_PAIR =
      Pattern.compile(
          "^Match Results \\(Click to view\\) "
              + SYM
              + "Winner: "
              + NAME
              + "[^A-Za-z0-9]+Loser: "
              + NAME
              // Spectated matches append "Spectators (n): names".
              + "(?: Spectators \\(\\d+\\): [A-Za-z0-9_, ]{0,400})?$");

  /** {@code Casual Match}, {@code Sword Duel}, {@code Diamond Potion Duel}, ... blocks. */
  private static final Pattern MM_START =
      Pattern.compile(
          "^[A-Za-z][A-Za-z0-9 ]{0,40}? (?:Match|Duel) "
              + SYM
              + "Map: .+? "
              + SYM
              + "Opponent: "
              + NAME
              + " "
              + SYM
              + "Ping: \\d+ ms$");

  private static final Pattern MM_KILL =
      Pattern.compile("^" + NAME + " was killed by " + NAME + "!$");

  /** {@code PlayerA won! 1 - 0}, optionally with remaining health: {@code PlayerA (8.5❤) won!}. */
  private static final Pattern MM_ROUND_WON =
      Pattern.compile(
          "^" + NAME + "(?: \\(\\d+(?:\\.\\d+)?[^A-Za-z0-9()]*\\))? won! (\\d{1,2}) - (\\d{1,2})$");

  private static final Pattern MM_BEGIN = Pattern.compile("^Match started!$");
  // ---- PVPHQ
  private static final Pattern HQ_OPPONENT = Pattern.compile("^" + SYM + "Opponent: " + NAME + "$");
  private static final Pattern HQ_BANNER =
      Pattern.compile("^" + SYM + "(?:UNRANKED|RANKED) MATCH" + SYM + "$");
  private static final Pattern HQ_KILL =
      Pattern.compile("^" + SYM + NAME + " has been killed by " + NAME + "\\.$");
  private static final Pattern HQ_REPORT = Pattern.compile("^" + SYM + "MATCH REPORT" + SYM + "$");

  /** {@code ► Winner: PlayerA (7.9 ❤) [Click]}; best-of modes add {@code , 10/18 ⚗}. */
  private static final Pattern HQ_WINNER =
      Pattern.compile("^" + SYM + "Winner: " + NAME + " \\(\\d[^()]*\\) \\[Click\\]$");

  private static final Pattern HQ_LOSER =
      Pattern.compile("^" + SYM + "Loser: " + NAME + "(?: \\(\\d[^()]*\\))? \\[Click\\]$");
  // ---- Generic, untrusted fallbacks requested by the owner
  private static final Pattern ROUND = Pattern.compile("^Round (\\d{1,3}) started!$");
  private static final Pattern SIMPLE_WIN =
      Pattern.compile("^(?:Winner: " + NAME + "|" + NAME + " Won|You Won)[!.]?$");
  private static final Pattern SIMPLE_LOSS =
      Pattern.compile("^(?:Loser: " + NAME + "|" + NAME + " Lost|You Lost)[!.]?$");
  private static final Pattern SIMPLE_DRAW =
      Pattern.compile("^(?:Draw|Tie|It's a draw|The match ended in a draw)[!.]?$");
  private static final List<Rules> RULES = new ArrayList<>();
  private static final Map<String, ServerCompatibility.Adapter> ENVIRONMENTS = new HashMap<>();

  static {
    register(new Minemen());
    register(new Pvphq());
    register(new Observed(ServerCompatibility.MCPVP));
    register(new Observed(ServerCompatibility.CATPVP));
    register(new Observed(ServerCompatibility.FISHFFA));
    register(new Observed(ServerCompatibility.LEGACY));
  }

  private Announcements() {}

  /**
   * Extension point for server rules without modifying the combat tracker. Register during
   * initialization.
   */
  public static void register(Rules rules) {
    RULES.add(rules);
    for (String host : rules.metadata().hosts())
      ENVIRONMENTS.put(normalizeHost(host), rules.metadata());
  }

  public static ServerCompatibility.Adapter environment(String host) {
    return ENVIRONMENTS.get(normalizeHost(host));
  }

  public static List<ServerCompatibility.Adapter> adapters() {
    return RULES.stream().map(Rules::metadata).toList();
  }

  public static Optional<Message> interpret(String host, String original, Origin origin) {
    if (original == null || original.length() > 4096) return Optional.empty();
    String normalized = normalize(original);
    // Only explicitly observed host/surface pairs may promote a title to a lifecycle signal.
    if (origin == Origin.TITLE || origin == Origin.SUBTITLE)
      for (var rules : RULES)
        if (rules.supports(host) && rules instanceof Observed) {
          var found = rules.parse(original, normalized, origin);
          if (found.isPresent()) return found;
        }
    if (origin == Origin.TITLE || origin == Origin.SUBTITLE) {
      String text = normalized;
      return text.isEmpty() || text.length() > 160
          ? Optional.empty()
          : Optional.of(
              message(Kind.NOTE, null, null, null, "title-text", original, origin, false));
    }
    if (origin == Origin.PLAYER_CHAT || origin == Origin.DISGUISED_CHAT || origin == Origin.OVERLAY)
      return Optional.empty();
    String text = normalized;
    for (var rules : RULES)
      if (rules.supports(host)) {
        var found = rules.parse(original, text, origin);
        if (found.isPresent()) return found;
      }
    Matcher win = SIMPLE_WIN.matcher(text), loss = SIMPLE_LOSS.matcher(text);
    if (win.matches())
      return Optional.of(
          result(
              text.matches("You Won[!.]?") ? "local" : first(win),
              null,
              "generic-exact",
              original,
              origin,
              false,
              Scope.MATCH,
              null));
    if (loss.matches())
      return Optional.of(
          result(
              null,
              text.matches("You Lost[!.]?") ? "local" : first(loss),
              "generic-exact",
              original,
              origin,
              false,
              Scope.MATCH,
              null));
    if (SIMPLE_DRAW.matcher(text).matches())
      return Optional.of(
          new Message(
              Kind.RESULT,
              null,
              null,
              null,
              "generic-draw",
              original,
              origin,
              false,
              Scope.MATCH,
              true,
              null,
              null));
    Matcher round = ROUND.matcher(text);
    if (round.matches())
      return Optional.of(roundStart(round, "observed-round", original, origin, false));
    if (text.equals("Round ended!") || text.equals("Match ended!"))
      return Optional.of(
          message(Kind.END, null, null, null, "generic-end", original, origin, false));
    return Optional.empty();
  }

  private static String first(Matcher m) {
    for (int i = 1; i <= m.groupCount(); i++) if (m.group(i) != null) return m.group(i);
    return "local";
  }

  public static String normalize(String text) {
    return text.replaceAll("§.", "").replace("\\n", "\n").strip().replaceAll("\\s+", " ");
  }

  /** Generic kill/result chat verdict, adapted from Vantage's FightTracker.readChat (MIT). */
  public record ChatResult(Outcome outcome, boolean killMessage) {}

  private static final String[] DEATH_WORDS = {
    " was ",
    " died",
    " slain",
    " killed",
    " eliminated",
    " fell",
    " drowned",
    " burned",
    " blew up",
    " shot",
    " finished",
    " defeated",
    " knocked",
    " perished",
    " withered",
    " froze",
    " void"
  };

  private static final String[] ACTIVE_KILL_VERBS = {
    " killed ", " defeated ", " eliminated ", " finished "
  };

  /**
   * Reads a system chat, title or subtitle line for a kill or duel result involving {@code you}
   * and {@code opp}. Returns empty when the line is not about this fight or names a third-party
   * killer of the opponent.
   */
  public static Optional<ChatResult> readChat(
      String raw, String you, String opp, Origin origin) {
    if (raw == null || raw.isBlank() || raw.length() > 4096 || you == null || you.isBlank())
      return Optional.empty();
    if (origin != Origin.SYSTEM && origin != Origin.TITLE && origin != Origin.SUBTITLE)
      return Optional.empty();
    String clean =
        raw.replaceAll("§.", "")
            .replace("\\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .strip()
            .replaceAll("\\s+", " ");
    if (clean.isEmpty() || clean.startsWith("<")) return Optional.empty();
    String t = " " + clean.toLowerCase(Locale.ROOT) + " ";
    String y = you.toLowerCase(Locale.ROOT);
    String o = opp == null || opp.isBlank() || "?".equals(opp) ? "" : opp.toLowerCase(Locale.ROOT);
    int yi = indexOfWord(t, y);
    int oi = o.isEmpty() ? -1 : indexOfWord(t, o);
    boolean hasO = oi >= 0;
    // Ignore player chat relayed over the system channel ("PlayerB: you died").
    if (yi >= 0 && t.startsWith(": ", yi + y.length())) return Optional.empty();
    if (hasO && t.startsWith(": ", oi + o.length())) return Optional.empty();

    if (origin == Origin.TITLE || origin == Origin.SUBTITLE) {
      if (t.contains("winner") || t.contains(" won") || t.contains("victory")) {
        if (yi >= 0 && (oi < 0 || yi < oi)) return Optional.of(new ChatResult(Outcome.WIN, false));
        if (hasO && (yi < 0 || oi < yi)) return Optional.of(new ChatResult(Outcome.LOSS, false));
        if (t.contains("you won") || t.contains("victory"))
          return Optional.of(new ChatResult(Outcome.WIN, false));
      }
      if (t.contains("you died")
          || t.contains("you were killed")
          || t.contains("you lost")
          || t.contains("defeat")) return Optional.of(new ChatResult(Outcome.LOSS, false));
      return Optional.empty();
    }

    // Duel / minigame winner lines
    if (t.contains("winner") || t.contains(" won") || t.contains("victory")) {
      int wi = t.indexOf("winner");
      if (wi >= 0) {
        if (yi > wi && (oi <= wi || yi < oi))
          return Optional.of(new ChatResult(Outcome.WIN, false));
        if (oi > wi && (yi <= wi || oi < yi))
          return Optional.of(new ChatResult(Outcome.LOSS, false));
      }
      if (yi >= 0 && (oi < 0 || yi < oi)) return Optional.of(new ChatResult(Outcome.WIN, false));
      if (hasO && (yi < 0 || oi < yi)) return Optional.of(new ChatResult(Outcome.LOSS, false));
      if (t.contains("you won") || t.contains("victory!"))
        return Optional.of(new ChatResult(Outcome.WIN, false));
    }
    // Duel / minigame loser lines (e.g. "► Loser: PlayerB [Click]")
    if (t.contains("loser")) {
      if (hasO && (yi < 0 || oi < yi)) return Optional.of(new ChatResult(Outcome.WIN, false));
      if (yi >= 0 && (oi < 0 || yi < oi)) return Optional.of(new ChatResult(Outcome.LOSS, false));
    }
    // Second-person result and kill lines
    if (t.contains("you died")
        || t.contains("you were killed")
        || t.contains("you lost")
        || t.contains("defeat!")) return Optional.of(new ChatResult(Outcome.LOSS, false));
    if (hasO && (t.contains("you killed " + o) || t.contains("you eliminated " + o)))
      return Optional.of(new ChatResult(Outcome.WIN, true));

    boolean death = false;
    for (String w : DEATH_WORDS) {
      if (t.contains(w)) {
        death = true;
        break;
      }
    }
    if (!death || (!hasO && yi < 0)) return Optional.empty();

    // Active form: "A killed B", "A defeated B" — whoever follows the verb died.
    for (String verb : ACTIVE_KILL_VERBS) {
      int k = t.indexOf(verb);
      if (k >= 0 && !t.startsWith("by ", k + verb.length()) && !isPassivePrefix(t, k)) {
        int after = k + verb.length();
        if (oi >= after && yi >= 0 && yi < k)
          return Optional.of(new ChatResult(Outcome.WIN, true));
        if (yi >= after && (oi < 0 || oi < k))
          return Optional.of(new ChatResult(Outcome.LOSS, true));
        return Optional.empty();
      }
    }
    // Passive / intransitive form: "B was slain by A", "B died" — first name died.
    if (hasO && yi >= 0)
      return Optional.of(new ChatResult(oi < yi ? Outcome.WIN : Outcome.LOSS, true));
    if (hasO && oi <= 40) {
      // "SomeGuy was killed by Opp" names Opp as killer, not victim; "Opp was killed by Third"
      // names a third-party killer. Neither is your win against Opp.
      if (t.lastIndexOf(" by ", oi) >= 0 || t.indexOf(" by ", oi + o.length()) >= 0)
        return Optional.empty();
      return Optional.of(new ChatResult(Outcome.WIN, true));
    }
    if (yi >= 0 && yi <= 40) {
      // "SomeGuy was killed by You" names You as killer, not victim.
      if (t.lastIndexOf(" by ", yi) >= 0) return Optional.empty();
      return Optional.of(new ChatResult(Outcome.LOSS, true));
    }
    return Optional.empty();
  }

  private static boolean isPassivePrefix(String t, int verbIndex) {
    return endsAt(t, verbIndex, " was")
        || endsAt(t, verbIndex, " were")
        || endsAt(t, verbIndex, " been")
        || endsAt(t, verbIndex, " got");
  }

  private static boolean endsAt(String s, int end, String suffix) {
    return end >= suffix.length() && s.regionMatches(end - suffix.length(), suffix, 0, suffix.length());
  }

  /** Whether {@code raw} mentions {@code name} as a whole username word (case-insensitive). */
  public static boolean mentions(String raw, String name) {
    if (raw == null || name == null || name.isBlank() || "?".equals(name)) return false;
    String t = " " + normalize(raw).toLowerCase(Locale.ROOT) + " ";
    return indexOfWord(t, name.toLowerCase(Locale.ROOT)) >= 0;
  }

  private static int indexOfWord(String t, String word) {
    if (word.isEmpty()) return -1;
    int from = 1;
    while (from < t.length()) {
      int i = t.indexOf(word, from);
      if (i < 0) return -1;
      int end = i + word.length();
      if (!isWordChar(t.charAt(i - 1)) && (end >= t.length() || !isWordChar(t.charAt(end))))
        return i;
      from = i + 1;
    }
    return -1;
  }

  private static boolean isWordChar(char c) {
    return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_';
  }

  static boolean hostIs(String host, String... domains) {
    String h = normalizeHost(host);
    for (String d : domains) if (h.equals(d)) return true;
    return false;
  }

  public static String normalizeHost(String host) {
    if (host == null) return "";
    String h = host.strip().toLowerCase(Locale.ROOT);
    int colon = h.lastIndexOf(':');
    if (colon >= 0 && colon < h.length() - 1) {
      boolean port = true;
      for (int i = colon + 1; i < h.length(); i++) port &= h.charAt(i) >= '0' && h.charAt(i) <= '9';
      if (port) h = h.substring(0, colon);
    }
    return h.endsWith(".") ? h.substring(0, h.length() - 1) : h;
  }

  private static Message message(
      Kind k,
      String w,
      String l,
      String o,
      String rule,
      String original,
      Origin origin,
      boolean trusted) {
    return new Message(k, w, l, o, rule, original, origin, trusted && origin == Origin.SYSTEM);
  }

  private static Message result(
      String w,
      String l,
      String rule,
      String original,
      Origin origin,
      boolean trusted,
      Scope scope,
      int[] score) {
    return new Message(
        Kind.RESULT,
        w,
        l,
        null,
        rule,
        original,
        origin,
        trusted && origin == Origin.SYSTEM,
        scope,
        false,
        null,
        score);
  }

  private static Message roundStart(
      Matcher m, String rule, String original, Origin origin, boolean trusted) {
    Integer n;
    try {
      n = Integer.parseInt(m.group(1));
    } catch (RuntimeException ex) {
      n = null;
    }
    return new Message(
        Kind.ROUND_START,
        null,
        null,
        null,
        rule,
        original,
        origin,
        trusted && origin == Origin.SYSTEM,
        Scope.ROUND,
        false,
        n,
        null);
  }

  private record Minemen() implements Rules {
    public ServerCompatibility.Adapter metadata() {
      return ServerCompatibility.MINEMEN;
    }

    public boolean supports(String host) {
      return metadata().hosts().contains(normalizeHost(host));
    }

    public Optional<Message> parse(String original, String text, Origin origin) {
      Matcher m = MM_PAIR.matcher(text);
      if (m.matches())
        return Optional.of(
            result(
                m.group(1),
                m.group(2),
                "minemen-result",
                original,
                origin,
                true,
                Scope.MATCH,
                null));
      m = MM_START.matcher(text);
      if (m.matches())
        return Optional.of(
            message(Kind.START, null, null, m.group(1), "minemen-start", original, origin, true));
      m = MM_KILL.matcher(text);
      if (m.matches())
        return Optional.of(
            message(
                Kind.KILL, m.group(2), m.group(1), null, "minemen-kill", original, origin, true));
      m = MM_ROUND_WON.matcher(text);
      if (m.matches())
        return Optional.of(
            result(
                m.group(1),
                null,
                "minemen-round-result",
                original,
                origin,
                true,
                Scope.ROUND,
                new int[] {Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))}));
      if (MM_BEGIN.matcher(text).matches())
        return Optional.of(
            message(Kind.BEGIN, null, null, null, "minemen-begin", original, origin, true));
      m = ROUND.matcher(text);
      if (m.matches()) return Optional.of(roundStart(m, "minemen-round", original, origin, true));
      return Optional.empty();
    }
  }

  private record Pvphq() implements Rules {
    public ServerCompatibility.Adapter metadata() {
      return ServerCompatibility.PVPHQ;
    }

    public boolean supports(String host) {
      return metadata().hosts().contains(normalizeHost(host));
    }

    public Optional<Message> parse(String original, String text, Origin origin) {
      Matcher m = HQ_WINNER.matcher(text);
      if (m.matches())
        return Optional.of(
            result(m.group(1), null, "pvphq-result", original, origin, true, Scope.ROUND, null));
      m = HQ_LOSER.matcher(text);
      if (m.matches())
        return Optional.of(
            result(null, m.group(1), "pvphq-loser", original, origin, true, Scope.ROUND, null));
      m = HQ_OPPONENT.matcher(text);
      if (m.matches())
        return Optional.of(
            message(Kind.START, null, null, m.group(1), "pvphq-start", original, origin, true));
      m = HQ_KILL.matcher(text);
      if (m.matches())
        return Optional.of(
            message(Kind.KILL, m.group(2), m.group(1), null, "pvphq-kill", original, origin, true));
      if (HQ_REPORT.matcher(text).matches())
        return Optional.of(
            message(Kind.END, null, null, null, "pvphq-report", original, origin, true));
      if (HQ_BANNER.matcher(text).matches())
        return Optional.of(
            message(Kind.BEGIN, null, null, null, "pvphq-banner", original, origin, true));
      return Optional.empty();
    }
  }

  /** Grammars from the six-session corpus; no guessed countdown or chat-substring rules. */
  private record Observed(ServerCompatibility.Adapter metadata) implements Rules {
    private static final Pattern CAT_START = Pattern.compile("^Opponent: " + NAME + " ℹ$");
    private static final Pattern CAT_RESULT =
        Pattern.compile("^" + NAME + " won the (round|game)\\.$");
    private static final Pattern FISH_START = Pattern.compile("^☠ Opponent: " + NAME + "$");
    private static final Pattern FISH_WIN =
        Pattern.compile("^⭐ Winner: " + NAME + "(?: \\(\\d+(?:\\.\\d+)?❤\\))?$");
    private static final Pattern FISH_LOSE = Pattern.compile("^☠ Loser: " + NAME + "$");
    private static final Pattern LEGACY_ROUND =
        Pattern.compile("^Round (\\d{1,3}) has started\\.$");
    private static final Pattern LEGACY_WIN = Pattern.compile("^" + NAME + " has won the game!$");
    private static final Pattern LEGACY_ROUND_WIN =
        Pattern.compile(
            "^" + NAME + " has won the round\\. They need to win \\d+ more rounds? to win\\.$");
    private static final Pattern MCP_RESULT =
        Pattern.compile(
            "^—+ ⚔ Match Complete ⚔ 🗡 "
                + NAME
                + " won the round! \\(\\d+ - \\d+\\) (?:(?:🛡 \\d+ ᴀʀᴍᴏʀ ᴀᴠɢ\\. \\| )?❤"
                + " \\d+(?:\\.\\d+)?/20 ʜᴘ|⚗ \\d+ xᴘ \\| 🛡 \\d+ ᴀʀᴍᴏʀ ᴀᴠɢ\\.) —+$");
    private static final Pattern MCP_ROUND =
        Pattern.compile(
            "^—+ 🗡 " + NAME + " won the round! \\(\\d+ - \\d+\\) ❤ \\d+(?:\\.\\d+)?/20 ʜᴘ —+$");
    private static final Pattern MCP_RESIGNED = Pattern.compile("^" + NAME + " resigned$");

    public boolean supports(String host) {
      return metadata.hosts().contains(normalizeHost(host));
    }

    private Message signal(
        Kind kind,
        String winner,
        String loser,
        String opponent,
        String rule,
        String original,
        Origin origin,
        Scope scope,
        Integer round) {
      return new Message(
          kind,
          winner,
          loser,
          opponent,
          metadata.id() + "-" + rule,
          original,
          origin,
          true,
          scope,
          false,
          round,
          null);
    }

    public Optional<Message> parse(String original, String text, Origin origin) {
      Matcher m;
      String id = metadata.id();
      if (id.equals("mcpvp")) {
        if (origin == Origin.TITLE && text.equals("⚔ FIGHT! ⚔"))
          return Optional.of(
              signal(
                  Kind.START, null, null, null, "fight-title", original, origin, Scope.MATCH, 1));
        if (origin == Origin.SYSTEM && (m = MCP_RESULT.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.RESULT,
                  m.group(1),
                  null,
                  null,
                  "complete",
                  original,
                  origin,
                  Scope.MATCH,
                  null));
        if (origin == Origin.SYSTEM && (m = MCP_ROUND.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.RESULT,
                  m.group(1),
                  null,
                  null,
                  "round-winner",
                  original,
                  origin,
                  Scope.ROUND,
                  null));
        if (origin == Origin.SYSTEM && (m = MCP_RESIGNED.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.END,
                  null,
                  m.group(1),
                  null,
                  "resigned",
                  original,
                  origin,
                  Scope.MATCH,
                  null));
      }
      if (id.equals("fishffa")
          && origin == Origin.SUBTITLE
          && (text.equals("You lost the duel!") || text.equals("You have lost the duel!")))
        return Optional.of(
            signal(
                Kind.RESULT,
                null,
                "local",
                null,
                "defeat-subtitle",
                original,
                origin,
                Scope.MATCH,
                null));
      if (origin != Origin.SYSTEM) return Optional.empty();
      if (id.equals("catpvp")) {
        if ((m = CAT_START.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.START,
                  null,
                  null,
                  m.group(1),
                  "opponent",
                  original,
                  origin,
                  Scope.MATCH,
                  1));
        if ((m = CAT_RESULT.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.RESULT,
                  m.group(1),
                  null,
                  null,
                  "winner-" + m.group(2),
                  original,
                  origin,
                  m.group(2).equals("game") ? Scope.MATCH : Scope.ROUND,
                  null));
      }
      if (id.equals("fishffa")) {
        if ((m = FISH_START.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.START,
                  null,
                  null,
                  m.group(1),
                  "opponent",
                  original,
                  origin,
                  Scope.MATCH,
                  1));
        if ((m = FISH_WIN.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.RESULT,
                  m.group(1),
                  null,
                  null,
                  "winner",
                  original,
                  origin,
                  text.endsWith("❤)") ? Scope.ROUND : Scope.MATCH,
                  null));
        if ((m = FISH_LOSE.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.RESULT,
                  null,
                  m.group(1),
                  null,
                  "loser",
                  original,
                  origin,
                  Scope.MATCH,
                  null));
      }
      if (id.equals("pvplegacy")) {
        if ((m = LEGACY_ROUND.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.ROUND_START,
                  null,
                  null,
                  null,
                  "round-start",
                  original,
                  origin,
                  Scope.ROUND,
                  Integer.parseInt(m.group(1))));
        if ((m = LEGACY_WIN.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.RESULT,
                  m.group(1),
                  null,
                  null,
                  "game-winner",
                  original,
                  origin,
                  Scope.MATCH,
                  null));
        if ((m = LEGACY_ROUND_WIN.matcher(text)).matches())
          return Optional.of(
              signal(
                  Kind.RESULT,
                  m.group(1),
                  null,
                  null,
                  "round-winner",
                  original,
                  origin,
                  Scope.ROUND,
                  null));
        if (text.equals("[GameManager] Game has ended."))
          return Optional.of(
              signal(Kind.END, null, null, null, "game-end", original, origin, Scope.MATCH, null));
      }
      return Optional.empty();
    }
  }
}
