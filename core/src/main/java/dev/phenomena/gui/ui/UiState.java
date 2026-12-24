package dev.phenomena.gui.ui;

import com.aurora.client.pulsar.PulsarMemory;
import dev.phenomena.analytics.HistoryQuery;
import java.util.*;

/**
 * Navigation state that survives tab switches and closing/reopening the dashboard during a
 * session. Pure data, independent of Minecraft, so tab behaviour is unit tested.
 *
 * <p>Information architecture: Overview, Reach, Aim, Jump Resets, History, Settings. Overview
 * is the landing tab (Pulsar's feature card opens the dashboard directly). Only Settings has
 * sections; there is no deeper navigation.
 */
public final class UiState {
  public enum Tab {
    OVERVIEW("Overview"),
    REACH("Reach"),
    AIM("Aim"),
    JUMP("Jump Resets"),
    HISTORY("History"),
    SETTINGS("Settings");

    public final String label;

    Tab(String label) {
      this.label = label;
    }
  }

  /** Functional settings groups; every setting appears in exactly one group. */
  public enum SettingsSection {
    CAPTURE("Capture"),
    COMBAT("Combat & thresholds"),
    APPEARANCE("Appearance"),
    DATA("Data & exports"),
    CONTROLS("Controls & reset");

    public final String label;

    SettingsSection(String label) {
      this.label = label;
    }
  }

  /** Recordings (fights and manual sessions) included in the analysis tabs. */
  public enum Scope {
    LAST_10("Last 10 recordings", 10),
    LAST_25("Last 25 recordings", 25),
    ALL("All recordings", Integer.MAX_VALUE);

    public final String label;
    public final int limit;

    Scope(String label, int limit) {
      this.label = label;
      this.limit = limit;
    }
  }

  public static final UiState SESSION = new UiState();

  public Tab tab = Tab.OVERVIEW;
  public SettingsSection settings = SettingsSection.CAPTURE;
  public Scope scope = Scope.LAST_25;
  public HistoryQuery.OutcomeFilter outcome = HistoryQuery.OutcomeFilter.ALL;
  public PulsarMemory.ReplayFilter replayFilter = PulsarMemory.ReplayFilter.ALL;
  public HistoryQuery.Sort sort = HistoryQuery.Sort.NEWEST;

  /** History opponent filter (the name recordings are filed under); null shows everyone. */
  public String opponent;
  public boolean aimHeatmap;

  /** Weapon filter (registry id) for the reach and aim views; null shows every weapon. */
  public String weapon;

  /** Selected fight in History; detail view when {@link #detail} is true. */
  public String selectedFight;
  /** Pinned comparison survives a trip into Memory playback and back. */
  public String comparisonId;

  /** Keep the same History search across details and Memory playback. */
  public String historyQuery = "";
  private boolean maskedNames;

  /** A search or picker carried over from an unmasked dashboard can itself reveal a name. */
  public void maskHistory(boolean hide) {
    if (hide && !maskedNames) {
      historyQuery = "";
      opponent = null;
    }
    maskedNames = hide;
  }

  /** A changed search, sort or filter starts with the first result and its actions in view. */
  public void restartResults() {
    selectedFight = null;
    scroll.remove("history/list");
  }

  public void clearHistoryFilters() {
    historyQuery = "";
    opponent = null;
    outcome = HistoryQuery.OutcomeFilter.ALL;
    replayFilter = PulsarMemory.ReplayFilter.ALL;
    restartResults();
  }

  public boolean detail;
  private Tab trendSource;

  public void openTrend(String id) {
    var source = tab;
    openFight(id);
    trendSource = source;
  }

  public String detailBackLabel() {
    return trendSource == null ? "Back to list" : "Back to " + trendSource.label;
  }

  public void backFromDetail() {
    if (trendSource != null) tab = trendSource;
    closeDetail();
  }

  /** Attack to keep visible when returning from a replay or changing the menu scale. */
  private int attackIndex;
  private PulsarMemory.Outcome attackFilter;
  private int watchedAttack = -1;
  private long watchedSequence;

  /** A newly saved clip can replace a partial overlap, shifting the shortcut indices. */
  public void reconcileAttacks(PulsarMemory.AttackIndex attacks) {
    if (watchedAttack >= 0 && (watchedAttack >= attacks.size(null)
        || attacks.sequence(watchedAttack) != watchedSequence)) {
      watchedAttack = -1;
      attackIndex = 0;
    }
    if (attacks.size(attackFilter) == 0) filterAttacks(attacks, null);
  }

  public PulsarMemory.Outcome attackFilter() { return attackFilter; }
  public int watchedAttack() { return watchedAttack; }

  public void filterAttacks(PulsarMemory.AttackIndex attacks, PulsarMemory.Outcome filter) {
    attackFilter = attacks.size(filter) == 0 ? null : filter;
    showAttack(attacks.position(attackFilter, watchedAttack));
  }

  /** Chart points outside the current filter return to All with the point in view. */
  public void watchAttack(PulsarMemory.AttackIndex attacks, int source) {
    watchedAttack = source;
    watchedSequence = attacks.sequence(source);
    filterAttacks(attacks, attacks.position(attackFilter, source) < 0 ? null : attackFilter);
  }

  private void resetAttacks() {
    attackIndex = 0;
    attackFilter = null;
    watchedAttack = -1;
  }

  public void showAttack(int index) {
    attackIndex = Math.max(0, index);
  }

  public int firstAttack(int count, int pageSize) {
    int index = Math.min(attackIndex, Math.max(0, count - 1));
    return index - index % pageSize;
  }

  private final Map<String, Integer> scroll = new HashMap<>();

  /** Scroll key for the visible page: tab plus section or detail view. */
  public String pageKey() {
    return switch (tab) {
      case HISTORY -> detail ? "history/detail/" + selectedFight : "history/list";
      case SETTINGS -> "settings/" + settings.name();
      default -> tab.name().toLowerCase(Locale.ROOT);
    };
  }

  public int scroll() {
    return scroll.getOrDefault(pageKey(), 0);
  }

  public void setScroll(int value) {
    scroll.put(pageKey(), Math.max(0, value));
  }

  /** Clamp after content height is known; keeps the stored value valid after resizes. */
  public int clampScroll(int contentHeight, int viewportHeight) {
    return clampScroll(contentHeight, viewportHeight, false);
  }

  /** An incomplete page can be much shorter while its replay and timeline are loading. */
  public int clampScroll(int contentHeight, int viewportHeight, boolean loading) {
    int max = Math.max(0, contentHeight - viewportHeight);
    int v = Math.max(0, Math.min(max, scroll()));
    if (!loading) setScroll(v);
    return v;
  }

  public void select(Tab t) {
    tab = t;
  }

  /** Explicit dashboard links keep the user's History filters and list position. */
  public void destination(String target) {
    switch (target.toLowerCase(Locale.ROOT)) {
      case "overview" -> select(Tab.OVERVIEW);
      case "reach" -> select(Tab.REACH);
      case "aim" -> select(Tab.AIM);
      case "jump" -> select(Tab.JUMP);
      case "history" -> {
        closeDetail();
        select(Tab.HISTORY);
        return;
      }
      default -> {
        settings = switch (target.toLowerCase(Locale.ROOT)) {
          case "combat", "fight boundaries", "hit confirmation", "measurement targets", "target reach",
              "reach tolerance", "jump candidate window", "damage confirmation window", "result grace" -> SettingsSection.COMBAT;
          case "appearance", "point markers", "grid lines", "reduced motion" -> SettingsSection.APPEARANCE;
          case "data", "anonymize reports", "include motion traces", "open after export" -> SettingsSection.DATA;
          case "controls", "dashboard key", "reset window" -> SettingsSection.CONTROLS;
          default -> SettingsSection.CAPTURE;
        };
        select(Tab.SETTINGS);
      }
    }
    setScroll(0);
  }

  /** Keep saved fights and recordings while resetting the dashboard view. */
  public void resetWindow() {
    scroll.clear();
    selectedFight = comparisonId = null;
    closeDetail();
    resetAttacks();
    clearHistoryFilters();
    scope = Scope.LAST_25;
    sort = HistoryQuery.Sort.NEWEST;
    weapon = null;
    aimHeatmap = false;
  }

  /** Overview totals include all weapons. Open the corresponding measurements at the top. */
  public void openMetric(Tab destination) {
    select(destination);
    if (destination == Tab.REACH) weapon = null;
    setScroll(0);
  }

  public void openFight(String id) {
    trendSource = null;
    tab = Tab.HISTORY;
    selectedFight = id;
    detail = true;
    resetAttacks();
    scroll.remove("history/detail/" + id);
  }

  public void closeDetail() {
    trendSource = null;
    detail = false;
  }

  /** Forget a deleted fight everywhere it is referenced. */
  public void forget(String id) {
    if (Objects.equals(comparisonId, id)) comparisonId = null;
    if (Objects.equals(selectedFight, id)) {
      selectedFight = null;
      resetAttacks();
      closeDetail();
    }
    scroll.remove("history/detail/" + id);
  }
}
