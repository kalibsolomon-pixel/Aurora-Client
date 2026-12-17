package com.aurora.client.ui;

import com.aurora.client.SourceTree;
import com.aurora.client.ui.util.GridNav;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Behavioral and source-contract tests for visual consistency on
 * {@code ResourcePackManagerScreen} and full keyboard navigation across
 * Aurora's screens (design language §8 / glass rule 9 / GridNav).
 */
class KeyboardNavAndConsistencyTest {

    private static String readShared(String rel) throws IOException {
        return Files.readString(SourceTree.resolve(
                "adapters/shared/src/client/java/com/aurora/client/" + rel));
    }

    // ------------------------------------------------------------------
    //  GridNav behavioral tests
    // ------------------------------------------------------------------

    @Test
    void gridHitTestRejectsGapsMarginsAndEmptyLastRowCells() {
        assertEquals(0, GridNav.itemAt(0, 0, 5, 3, 100, 80, 8));
        assertEquals(4, GridNav.itemAt(207.99, 167.99, 5, 3, 100, 80, 8));
        assertEquals(-1, GridNav.itemAt(100, 0, 5, 3, 100, 80, 8));
        assertEquals(-1, GridNav.itemAt(99, 80, 5, 3, 100, 80, 8));
        assertEquals(-1, GridNav.itemAt(324, 0, 5, 3, 100, 80, 8));
        assertEquals(-1, GridNav.itemAt(216, 88, 5, 3, 100, 80, 8));
        assertEquals(-1, GridNav.itemAt(-0.1, 0, 5, 3, 100, 80, 8));
    }

    @Test
    void gridNavSteps2DGridAndHandlesPartialLastRow() {
        // 10 items in 4 columns: rows [0,1,2,3], [4,5,6,7], [8,9]
        assertEquals(0, GridNav.step(-1, 10, 4, 0, 1));
        assertEquals(1, GridNav.step(0, 10, 4, 1, 0));
        assertEquals(0, GridNav.step(0, 10, 4, -1, 0), "Left clamps at start");
        assertEquals(9, GridNav.step(9, 10, 4, 1, 0), "Right clamps at end");

        assertEquals(4, GridNav.step(0, 10, 4, 0, 1));
        assertEquals(8, GridNav.step(4, 10, 4, 0, 1));
        assertEquals(4, GridNav.step(8, 10, 4, 0, -1));
        assertEquals(0, GridNav.step(0, 10, 4, 0, -1), "Up clamps on first row");

        // Down from col 3 of row 1 (index 7) into partial last row [8, 9] lands on 9, not stuck at 7.
        assertEquals(9, GridNav.step(7, 10, 4, 0, 1));
        // Down on last row stays on last row.
        assertEquals(8, GridNav.step(8, 10, 4, 0, 1));
        assertEquals(-1, GridNav.step(0, 0, 4, 0, 1));
    }

    @Test
    void gridNavSteps1DList() {
        assertEquals(1, GridNav.step(0, 5, 1, 0, 1));
        assertEquals(0, GridNav.step(1, 5, 1, 0, -1));
        assertEquals(4, GridNav.step(4, 5, 1, 0, 1));
    }

    @Test
    void gridNavRevealItemScrollsMinimumAmount() {
        // 10 rows of 30 px height + 4 px gap = 336 px total, viewport 100 px, maxScroll 236 px.
        assertEquals(0.0, GridNav.revealItem(0, 1, 30, 4, 0, 236, 100, 8), 1e-6);
        // Item 5 is at top = 5*34 = 170, bottom = 200 -> needs scroll >= 200 + 8 - 100 = 108.
        assertEquals(108.0, GridNav.revealItem(5, 1, 30, 4, 0, 236, 100, 8), 1e-6);
        // Already visible at scroll 108 -> unchanged.
        assertEquals(108.0, GridNav.revealItem(5, 1, 30, 4, 108, 236, 100, 8), 1e-6);
        // Item 1 is at top = 34 -> scrolling back up lands at 34 - 8 = 26.
        assertEquals(26.0, GridNav.revealItem(1, 1, 30, 4, 108, 236, 100, 8), 1e-6);
    }

    // ------------------------------------------------------------------
    //  ResourcePackManagerScreen visual consistency (Q13)
    // ------------------------------------------------------------------

    @Test
    void packManagerAlignsTypeControlsAndFocusRingWhileKeepingVanillaLayout() throws IOException {
        String src = readShared("screen/ResourcePackManagerScreen.java");
        // Keeps vanilla full-screen pack layout (background texture + separators).
        assertTrue(src.contains("MENU_LIST_BACKGROUND"));
        assertTrue(src.contains("Screen.HEADER_SEPARATOR"));
        assertTrue(src.contains("Screen.FOOTER_SEPARATOR"));

        // Type hierarchy matches Settings window (TITLE / HEADING roles, non-shadowed).
        assertTrue(src.contains("AuroraFontRenderer.Role.TITLE"));
        assertTrue(src.contains("AuroraFontRenderer.Role.HEADING"));
        assertFalse(src.contains("ctx.text(this.font, headerTitle, (this.width - this.font.width(headerTitle)) / 2, titleY, 0xFFFFFFFF, true)"),
                "Pack manager title must use Aurora Role.TITLE non-shadowed instead of legacy shadowed white");

        // Search height & scrollbar tokens match Settings window.
        assertTrue(src.contains("SEARCH_H = UiDensity.TOOL"));
        assertTrue(src.contains("SCROLLBAR_W = UiDensity.SCROLLBAR_W"));
        assertTrue(src.contains("ThemeToken.ON_BACKGROUND"));

        // Action buttons use cached raised MaterialSurface.control templates.
        assertTrue(src.contains("MaterialSurface.control(ctx, addX, addY, ACTION_BTN, ACTION_BTN"));
        assertTrue(src.contains("MaterialSurface.control(ctx, x, y, ACTION_BTN, ACTION_BTN"));

        // Focus uses the canonical 1 px hairline (0x99 alpha), never tinting selection/surface.
        assertFalse(src.contains("MaterialSurface.selection(ctx, x, y, w, FOLDER_ROW_H, r, focused,"),
                "Folder row must not pass focused as selection tint");
        assertFalse(src.contains("MaterialSurface.selection(ctx, x, y, w, ROW_H, r, focused,"),
                "Available pack row must not pass focused as selection tint");
        assertFalse(src.contains("MaterialSurface.selection(ctx, x, y, w, ROW_H, r, rowFocused,"),
                "Selected pack row must not pass rowFocused as selection tint");
        assertTrue(src.contains("ThemeManager.withAlpha(accent, 0x99)"));
    }

    // ------------------------------------------------------------------
    //  Keyboard navigation contracts across screens (Q15)
    // ------------------------------------------------------------------

    @Test
    void screensSupportGridArrowNavigationCtrlFAndEscapeUnwinding() throws IOException {
        String aurora = readShared("screen/SplitMenu.java");
        assertTrue(aurora.contains("case InputConstants.KEY_DOWN -> 1"));
        assertTrue(aurora.contains("case InputConstants.KEY_UP -> -1"));
        assertTrue(aurora.contains("host.setFocused(toggle ? target.toggle : target.open)"));
        assertTrue(aurora.contains("event.hasControlDownWithQuirk()"));

        String iconPicker = readShared("screen/IconPickerScreen.java");
        assertTrue(iconPicker.contains("GridNav.step(currentIdx, icons.size(), cols, dx, dy)"));
        assertTrue(iconPicker.contains("GridNav.revealItem("));
        assertTrue(iconPicker.contains("KEY_F && event.hasControlDown()"));
        assertTrue(iconPicker.contains("KEY_ESCAPE && searchField != null && !searchField.getValue().isEmpty()"));

        String screenshots = readShared("screen/ScreenshotManagerScreen.java");
        assertTrue(screenshots.contains("GridNav.step(focusedGridIndex, filteredEntries.size(), cols, dx, dy)"));
        assertTrue(screenshots.contains("GridNav.revealItem("));
        assertTrue(screenshots.contains("KEY_F && event.hasControlDown()"));
        assertTrue(screenshots.contains("KEY_ESCAPE && searchField != null && !searchField.getValue().isEmpty()"));

        String packManager = readShared("screen/ResourcePackManagerScreen.java");
        assertTrue(packManager.contains("KEY_F && event.hasControlDown()"));
        assertTrue(packManager.contains("leftControlTop.containsKey(currentCtrl)"));
        assertTrue(packManager.contains("rightControlTop.containsKey(currentCtrl)"));

        String packBrowser = readShared("screen/ResourcePackBrowserScreen.java");
        assertTrue(packBrowser.contains("KEY_F"));
        assertTrue(packBrowser.contains("!searchField.getValue().isEmpty()"));

        String profiles = readShared("screen/ProfileManagerScreen.java");
        assertTrue(profiles.contains("KEY_F && _kev.hasControlDown()"));
        assertTrue(profiles.contains("KEY_ESCAPE && searchField != null && !searchField.getValue().isEmpty()"));
    }
}
