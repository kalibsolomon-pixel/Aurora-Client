package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.config.*;
import dev.phenomena.gui.ui.Layout;
import dev.phenomena.gui.ui.UiState;
import dev.phenomena.gui.ui.UiState.Tab;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Navigation state, responsive layout arithmetic and configuration compatibility. */
class InterfaceTest {
  @Test
  void restingCapturePageShowsOnlyCompleteStatusLines() {
    assertEquals(171, Layout.restBottom(178, 120, 138, 99, 11));
    assertEquals(164, Layout.restBottom(176, 120, 138, 117, 13));
    assertEquals(120, Layout.restBottom(147, 120, 138, 99, 11));
    assertEquals(138, Layout.restBottom(140, -1, 138, 20, 20));
    assertEquals(Integer.MAX_VALUE, Layout.restBottom(158, -1, 138, 20, 20));
  }

  @Test
  void metricLinksKeepScopeAndOpenTheRelevantSummary() {
    var s = new UiState();
    s.scope = UiState.Scope.LAST_10;
    s.weapon = "sword";
    for (var tab : List.of(Tab.AIM, Tab.JUMP, Tab.REACH)) {
      s.select(tab);
      s.setScroll(300);
      s.select(Tab.OVERVIEW);
      s.setScroll(15);
      s.openMetric(tab);
      assertEquals(tab, s.tab);
      assertEquals(0, s.scroll());
      assertEquals(UiState.Scope.LAST_10, s.scope);
      assertEquals(tab == Tab.REACH ? null : "sword", s.weapon);
      s.select(Tab.OVERVIEW);
      assertEquals(15, s.scroll());
    }
  }

  @Test
  void gridTargetsExcludeGuttersAndTrailingPixels() {
    for (int width : List.of(267, 421, 559, 727)) {
      for (int columns = 1; columns <= 3; columns++) {
        for (int i = 0; i < 6; i++) {
          var box = Layout.statCard(i, columns, width, 31, 4);
          assertTrue(box.contains(box.right() - .1, box.bottom() - .1));
          assertTrue(box.right() <= width);
          for (int j = 0; j < 6; j++) {
            var other = Layout.statCard(j, columns, width, 31, 4);
            assertEquals(i == j, other.contains(box.x(), box.y()));
            assertFalse(other.contains(box.right(), box.y()));
            assertFalse(other.contains(box.x(), box.bottom()));
          }
        }
      }
    }
  }

  @Test
  void tabSwitchingPreservesScrollAndFilters() {
    var s = new UiState();
    s.select(Tab.REACH);
    s.setScroll(120);
    s.select(Tab.HISTORY);
    s.outcome = dev.phenomena.analytics.HistoryQuery.OutcomeFilter.LOSS;
    s.setScroll(40);
    s.select(Tab.SETTINGS);
    assertEquals(0, s.scroll());
    s.settings = UiState.SettingsSection.DATA;
    s.setScroll(25);
    s.settings = UiState.SettingsSection.COMBAT;
    assertEquals(0, s.scroll(), "each settings section has its own position");
    s.select(Tab.AIM);
    assertEquals(0, s.scroll());
    s.setScroll(30);
    s.select(Tab.JUMP);
    assertEquals(0, s.scroll());
    s.select(Tab.REACH);
    assertEquals(120, s.scroll());
    s.select(Tab.AIM);
    assertEquals(30, s.scroll());
    s.select(Tab.HISTORY);
    assertEquals(40, s.scroll());
    assertEquals(dev.phenomena.analytics.HistoryQuery.OutcomeFilter.LOSS, s.outcome);
  }

  @Test
  void informationArchitectureHasSixShallowTabs() {
    assertEquals(
        List.of("Overview", "Reach", "Aim", "Jump Resets", "History", "Settings"),
        java.util.Arrays.stream(Tab.values()).map(t -> t.label).toList());
    assertEquals(
        List.of("Capture", "Combat & thresholds", "Appearance", "Data & exports", "Controls & reset"),
        java.util.Arrays.stream(UiState.SettingsSection.values()).map(v -> v.label).toList());
  }

  @Test
  void dashboardOpensOnOverview() {
    // Pulsar's feature card opens the dashboard directly; it lands on Overview.
    assertEquals(Tab.OVERVIEW, new UiState().tab);
  }

  @Test
  void detailNavigationAndDeletion() {
    var s = new UiState();
    s.openFight("a");
    assertEquals(Tab.HISTORY, s.tab);
    assertTrue(s.detail);
    s.setScroll(50);
    s.closeDetail();
    assertEquals(0, s.scroll(), "list keeps its own scroll");
    s.openFight("a");
    assertEquals(0, s.scroll(), "reopening a fight starts at the top");
    s.forget("a");
    assertNull(s.selectedFight);
    assertFalse(s.detail);
  }

  @Test
  void returningFromReplayKeepsTheChosenAttackUntilTheWholePageIsReady() {
    var s = new UiState();
    s.openFight("a");
    s.setScroll(120);
    s.showAttack(5);
    assertEquals(0, s.clampScroll(150, 200, true));
    assertEquals(120, s.clampScroll(450, 200, false));
    assertEquals(4, s.firstAttack(6, 4));
    assertEquals(3, s.firstAttack(6, 3));
    assertEquals(0, s.firstAttack(2, 3));
    s.openFight("b");
    assertEquals(0, s.firstAttack(6, 4));
    assertEquals(0, s.scroll());
  }

  @Test
  void trendDetailsReturnToTheirSourceWithoutChangingHistoryNavigation() {
    var s = new UiState();
    for (var tab : java.util.List.of(UiState.Tab.AIM, UiState.Tab.OVERVIEW)) {
      s.select(tab);
      s.setScroll(124);
      s.openTrend("sample");
      assertEquals("Back to " + tab.label, s.detailBackLabel());
      assertEquals(UiState.Tab.HISTORY, s.tab);
      s.backFromDetail();
      assertFalse(s.detail);
      assertEquals(tab, s.tab);
      assertEquals(124, s.scroll());
    }
    s.openFight("direct");
    assertEquals("Back to list", s.detailBackLabel());
    s.backFromDetail();
    assertEquals(UiState.Tab.HISTORY, s.tab);
  }

  @Test
  void scrollClampsAfterResize() {
    var s = new UiState();
    s.setScroll(900);
    assertEquals(300, s.clampScroll(500, 200));
    assertEquals(0, s.clampScroll(100, 200));
    s.setScroll(-5);
    assertEquals(0, s.scroll());
  }

  @Test
  void frameAndTabsFitEveryGuiScale() {
    // Scaled GUI widths for 854x480 up to 3840x2160 at GUI scales 1-4.
    for (int w : new int[] {Layout.MIN_WIDTH, 427, 480, 640, 854, 960, 1280, 1920, 3840}) {
      for (boolean compact : new boolean[] {false, true}) {
        var frame = Layout.frame(w, 240, compact);
        assertTrue(frame.x() >= 0 && frame.right() <= w, "frame inside window at " + w);
        assertTrue(frame.w() <= Layout.MAX_FRAME);
        // About 6 px per character in the Minecraft font, plus the tab's padding.
        int[] labels = java.util.Arrays.stream(Tab.values()).mapToInt(t -> t.label.length() * 6 + 12).toArray();
        var tabs = Layout.fitted(frame.x(), 0, frame.w(), 18, labels, 2);
        assertEquals(frame.right(), tabs.getLast().right(), "tabs span exactly the frame");
        for (int i = 1; i < tabs.size(); i++) assertTrue(tabs.get(i).x() >= tabs.get(i - 1).right());
        int need = java.util.Arrays.stream(labels).sum() + 2 * (labels.length - 1);
        if (frame.w() >= need)
          for (int i = 0; i < labels.length; i++)
            assertTrue(tabs.get(i).w() >= labels[i], Tab.values()[i].label + " fits at " + w);
        if (w >= 427) assertTrue(frame.w() >= need, "every tab label fits at " + w);
      }
    }
  }

  @Test
  void chipsWrapInsteadOfOverflowing() {
    var labels = List.of("Capture", "Combat & thresholds", "Appearance", "Data & exports", "Controls & reset", "All weapons", "Diamond sword");
    var rects = Layout.wrap(labels, s -> s.length() * 6, 10, 50, 280, 14, 6, 3);
    for (var r : rects) assertTrue(r.x() >= 10 && r.right() <= 290, "chip inside width");
    assertTrue(Layout.rowsHeight(rects, 50) > 14, "wrapped onto more than one row");
    var wide = Layout.wrap(labels, s -> s.length() * 6, 10, 50, 1000, 14, 6, 3);
    assertEquals(14, Layout.rowsHeight(wide, 50));
  }

  @Test
  void fixedTableNeedsRoomForThreeRowsAndMoreRowsThanFit() {
    assertFalse(Layout.pinTable(169, 80, 30, 252));
    assertTrue(Layout.pinTable(170, 80, 30, 252));
    assertFalse(Layout.pinTable(170, 80, 30, 3));
    assertFalse(Layout.pinTable(170, 80, 30, 0));
    var rows = new Layout.Rect(0, 80, 3, 90);
    assertEquals(249 * 30, Layout.scrollForThumb(rows, 252 * 30, rows.bottom()));
    assertEquals(80, Layout.thumb(rows, 252 * 30, 0).y());
  }

  @Test
  void columnsScrollbarAndReveal() {
    assertEquals(1, Layout.columns(80, 104, 4, 5));
    assertEquals(5, Layout.columns(2000, 104, 4, 5));
    assertEquals(3, Layout.columns(330, 104, 4, 5));
    var track = new Layout.Rect(0, 100, 3, 200);
    assertNull(Layout.thumb(track, 150, 0));
    var top = Layout.thumb(track, 800, 0);
    var bottom = Layout.thumb(track, 800, 600);
    assertEquals(100, top.y());
    assertEquals(300, bottom.bottom());
    assertEquals(500, Layout.reveal(0, 200, 600, 700));
    assertEquals(50, Layout.reveal(300, 200, 50, 70));
    assertEquals(300, Layout.reveal(300, 200, 350, 400));
    // Dragging the thumb inverts its own travel, so grabbing it never jumps the content.
    for (int scroll : new int[] {0, 150, 300, 600}) {
      var thumb = Layout.thumb(track, 800, scroll);
      assertEquals(scroll, Layout.scrollForThumb(track, 800, thumb.y()), 2);
    }
    assertEquals(0, Layout.scrollForThumb(track, 800, 0));
    assertEquals(600, Layout.scrollForThumb(track, 800, 900));
  }

  @Test
  void schemaOneConfigMigrates() {
    var c = new Config();
    c.schemaVersion = 1;
    c.validate();
    assertEquals(Config.SCHEMA, c.schemaVersion);
  }

  @Test
  void defaultsAreDashboardFirst() {
    var c = new Config();
    assertTrue(c.anonymizeExports);
    assertEquals(3.0, c.perfectReachTarget);
    assertEquals(4, c.jumpWindowTicks);
  }
}
