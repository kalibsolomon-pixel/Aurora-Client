package dev.phenomena.gui;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.gui.ui.UiState;
import org.junit.jupiter.api.Test;

class DashboardNavigationTest {
  @Test void directSettingsLinksDoNotLoseHistoryPosition() {
    var state = new UiState();
    state.destination("history");
    state.historyQuery = "practice";
    state.setScroll(80);
    state.comparisonId = "first";
    state.openFight("second");
    state.setScroll(32);
    state.destination("Automatic capture");
    assertEquals(UiState.Tab.SETTINGS, state.tab);
    assertEquals(UiState.SettingsSection.CAPTURE, state.settings);
    state.setScroll(50);
    state.destination("capture");
    assertEquals(0, state.scroll());
    state.destination("Measurement targets");
    assertEquals(UiState.SettingsSection.COMBAT, state.settings);
    state.select(UiState.Tab.HISTORY);
    assertEquals(32, state.scroll());
    state.backFromDetail();
    assertEquals(80, state.scroll());
    assertEquals("first", state.comparisonId);
    assertEquals("second", state.selectedFight);
    assertEquals("practice", state.historyQuery);
    state.forget("first");
    assertNull(state.comparisonId);
    assertEquals("second", state.selectedFight);
  }

  @Test void viewResetDoesNotChangeTheActiveSettingsDestination() {
    var state = new UiState();
    state.destination("jump");
    state.setScroll(90);
    state.weapon = "sword";
    state.destination("Dashboard key");
    state.resetWindow();
    assertNull(state.weapon);
    assertEquals(UiState.SettingsSection.CONTROLS, state.settings);
    assertEquals(UiState.Tab.SETTINGS, state.tab);
    state.select(UiState.Tab.JUMP);
    assertEquals(0, state.scroll());
    state.destination("Anonymize reports");
    assertEquals(UiState.SettingsSection.DATA, state.settings);
  }
}
