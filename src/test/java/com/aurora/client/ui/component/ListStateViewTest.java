package com.aurora.client.ui.component;

import com.aurora.client.SourceTree;
import com.aurora.client.ui.util.ListStateText;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ListStateViewTest {

    @Test
    void noResultsUsesPresentTenseCurlyQuotesAndNoTrailingPeriod() {
        assertEquals("No packs match “faithful”", ListStateText.noResultsTitle("packs", "  faithful  "));
        assertEquals("No profiles match “PvP”", ListStateText.noResultsTitle("profiles", "PvP"));
        assertEquals("No sounds match “anvil”", ListStateText.noResultsTitle("sounds", "anvil"));
        assertEquals("No waypoints match", ListStateText.noResultsTitle("waypoints", "   "));
        assertEquals("No items match “x”", ListStateText.noResultsTitle("", "x"));
        assertFalse(ListStateText.noResultsTitle("packs", "x").endsWith("."));
        assertFalse(ListStateText.noResultsHint().endsWith("."));
    }

    @Test
    void loadingUsesUnicodeEllipsisAndCleanTitleDropsTrailingPeriods() {
        assertEquals("Loading…", ListStateText.loadingTitle(null));
        assertEquals("Loading…", ListStateText.loadingTitle("  "));
        assertEquals("Loading packs…", ListStateText.loadingTitle("packs"));
        assertEquals("Loading preview…", ListStateText.loadingTitle("preview"));

        assertEquals("No packs in this category", ListStateText.cleanTitle("No packs in this category."));
        assertEquals("Loading…", ListStateText.cleanTitle("Loading..."));
        assertEquals("Loading…", ListStateText.cleanTitle("Loading…"));
    }

    @Test
    void everyListScreenAndSearchableSettingUsesListStateView() {
        for (String path : List.of(
                "screen/ManagerListScreen.java",
                "screen/ProfileManagerScreen.java",
                "screen/WaypointManagerScreen.java",
                "screen/ResourcePackBrowserScreen.java",
                "screen/ResourcePackManagerScreen.java",
                "screen/ScreenshotManagerScreen.java",
                "screen/AuroraScreen.java",
                "screen/IconPickerScreen.java",
                "screen/setting/SoundVolumeSetting.java",
                "screen/setting/SearchListSetting.java")) {
            String src = SourceTree.read(path);
            assertTrue(src.contains("ListStateView"), path + " must render its empty/loading/error states via ListStateView");
        }
    }

    @Test
    void modrinthBrowserShowsInlineRetryAndNoLegacyInconsistentWordingRemains() {
        String browser = SourceTree.read("screen/ResourcePackBrowserScreen.java");
        assertTrue(browser.contains("ListStateView.error("), "Modrinth browser must use inline error variant");
        assertTrue(browser.contains("Component.literal(\"Retry\")"), "Modrinth browser must expose an inline Retry button");
        assertTrue(browser.contains("retryBtn.renderGlassPass(g)"), "Retry button must participate in the glass pass");
        assertFalse(browser.contains("No packs matched"), "Legacy past-tense straight-quote wording must not remain");

        String packs = SourceTree.read("screen/ResourcePackManagerScreen.java");
        assertFalse(packs.contains("No matching resource packs."));

        String profiles = SourceTree.read("screen/ProfileManagerScreen.java");
        assertFalse(profiles.contains("No profiles match \\\""));

        String screenshots = SourceTree.read("screen/ScreenshotManagerScreen.java");
        assertFalse(screenshots.contains("No screenshots match \\\""));
    }
}
