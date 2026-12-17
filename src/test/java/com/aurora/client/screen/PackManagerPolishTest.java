package com.aurora.client.screen;

import com.aurora.client.SourceTree;
import com.aurora.client.feature.FeatureCatalog;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Owner, 2026-12-07: pack manager proportions and glaze, and the browser reached only from it. */
class PackManagerPolishTest {
    private static final String SCREEN = SourceTree.read("screen/ResourcePackManagerScreen.java");

    @Test void onlyAppliedPacksHaveSelectionFill() {
        String selected = SCREEN.substring(SCREEN.indexOf("private void drawSelectedPackRow("));
        selected = selected.substring(0, selected.indexOf("private void ", 10));
        assertTrue(selected.contains("MaterialSurface.selection(ctx, x, y, w, ROW_H, r, true, hover ? 0.8f : 0f);"));
        assertFalse(selected.contains("MaterialSurface.module("));
        String available = SCREEN.substring(SCREEN.indexOf("private void drawAvailablePackRow("));
        available = available.substring(0, available.indexOf("private void ", 10));
        assertTrue(available.contains("MaterialSurface.selection(ctx, x, y, w, ROW_H, r, false, hover ? 0.8f : 0f);"),
                "available packs are flat like an OFF feature card (owner, 2026-12-09)");
        assertFalse(available.contains("MaterialSurface.module("));
        String folder = SCREEN.substring(SCREEN.indexOf("private void drawFolderRow("));
        folder = folder.substring(0, folder.indexOf("private void ", 10));
        assertTrue(folder.contains("MaterialSurface.selection(ctx, x, y, w, FOLDER_ROW_H, r, false, hover ? 0.8f : 0f);"),
                "folders are never applied, so they stay flat too");
    }

    @Test void columnsSearchAndFooterShareOneSpan() {
        assertTrue(SCREEN.contains("private static final int ROW_H = 40;"));
        assertTrue(SCREEN.contains("private static final int ICON_SIZE = 32;"));
        assertTrue(SCREEN.contains("int listW = Math.max(Math.min(LIST_W, room), Math.min(Math.min(LIST_MAX_W, room), preferred));"));
        assertTrue(SCREEN.contains("searchW = Math.min(Math.max(SEARCH_W, 2 * listW + LIST_GAP), this.width - 16);"));
        assertTrue(SCREEN.contains("(Math.min(room, leftW + LIST_GAP + rightW) - gaps) / count);"));
        assertTrue(SCREEN.contains("            int w = each;"), "every footer button takes one width");
    }

    @Test void theBrowserHasNoCardAndOpensOnlyFromTheManager() {
        assertTrue(SCREEN.contains("buttons.add(new FooterButton(\"Modrinth\""));
        assertFalse(SCREEN.contains("resourcepackBrowserEnabled"));
        var feature = FeatureCatalog.features().stream()
                .filter(f -> f.id().equals("resourcepack_browser")).findFirst().orElseThrow();
        assertEquals(FeatureCatalog.Tab.SETTINGS, feature.tab(), "no Mods-tab card");
        for (var page : new String[]{SourceTree.read("screen/SettingsPages.java")})
            assertFalse(page.contains("entry(\"resourcepack_browser\")"), "no Settings-tab entry either");
        assertFalse(SourceTree.read("screen/FeatureDetailScreen.java").contains("new ResourcePackBrowserScreen("));
    }
}
