package com.aurora.client.screen.setting;

import com.aurora.client.ui.util.CanvasTexture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Geometry and compactness checks for the custom crosshair and indicator
 * pixel-canvas editor rows ({@link PixelCanvasSetting} + {@link CanvasTexture}).
 */
class PixelCanvasLayoutTest {
    @Test void drawAndEraseReachEveryEndpointInAllDirections() {
        int width = 15, height = 9;
        boolean[] pixels = new boolean[width * height];
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                assertTrue(PixelCanvasSetting.stroke(pixels, width, 7, 4, x, y, true));
                assertTrue(pixels[4 * width + 7]);
                assertTrue(pixels[y * width + x]);
                int count = 0;
                for (boolean pixel : pixels) if (pixel) count++;
                assertEquals(Math.max(Math.abs(x - 7), Math.abs(y - 4)) + 1, count);
                assertFalse(PixelCanvasSetting.stroke(pixels, width, 7, 4, x, y, true));
                assertTrue(PixelCanvasSetting.stroke(pixels, width, 7, 4, x, y, false));
                for (boolean pixel : pixels) assertFalse(pixel);
            }
        }
    }

    @Test void inspectorEnlargesTheGridWithoutPushingActionsOutOfThePane() {
        assertEquals(8, PixelCanvasSetting.inspectorCellSize(488, 15, 15));
        for (int width = 300; width <= 490; width++) {
            for (int n = 1; n <= 128; n++) {
                int cell = PixelCanvasSetting.inspectorCellSize(width, n, n);
                assertTrue(cell >= 1 && cell <= CanvasTexture.MAX_CELL_PX);
                int grid = cell * n + 8;
                var row = PixelCanvasSetting.Layout.compute(0, 0, width, grid, grid, 0, 14, false, true);
                assertTrue(row.sideBySide());
                assertTrue(row.defaultBtnX() + 58 + 12 <= row.canvasX());
            }
        }
    }

    @Test void inlineActionsAndInstructionsSpanTheGrid() {
        for (int h = 9; h <= 136; h++) {
            var row = PixelCanvasSetting.Layout.compute(20, 40, 488, 128, h, 0, 14, false, true);
            assertTrue(row.inlineActions());
            assertTrue(row.sizeRowY() - row.headingY() >= 28);
            assertTrue(row.instructionRuleY() > row.sizeRowY() + 18);
            assertTrue(row.instructionRuleY() < row.instructionY());
            assertTrue(row.instructionY() + 18 <= 40 + row.totalH() - 6);
            if (h >= 102) {
                assertEquals(row.canvasY(), row.headingY());
                assertEquals(row.canvasY() + h, row.instructionY() + 18);
            }
        }
    }

    @Test void inspectorCentersTheControlsAndMakesRoomForDrawingInstructions() {
        var wide = PixelCanvasSetting.Layout.compute(20, 40, 484, 98, 98, 0, 14, false, true);
        assertTrue(wide.hasHintColumn());
        assertEquals(wide.sizeRowY() - wide.canvasY(), wide.canvasY() + 98 - wide.clearBtnY() - 18);
        assertEquals(30, wide.hintX() - (wide.defaultBtnX() + 58));
        assertTrue(wide.canvasX() - wide.hintX() >= 116);
        assertFalse(PixelCanvasSetting.Layout.compute(20, 40, 358, 98, 98, 0, 14, false, true).hasHintColumn());
    }

    @Test void inspectorKeepsLabelsOnTheCardInsetAndTheGridClearOfTheActions() {
        for (int width : new int[]{280, 358, 484}) {
            for (int grid : new int[]{20, 98, 136}) {
                var layout = PixelCanvasSetting.Layout.compute(20, 40, width, grid, grid, 2, 14, false, true);
                assertEquals(32, layout.contentLeft());
                if (layout.inlineActions()) {
                    assertEquals(layout.sizeRowY(), layout.clearBtnY());
                    assertTrue(layout.applyBtnX() + 46 + 8 <= layout.clearBtnX());
                } else {
                    assertEquals(layout.wx(), layout.clearBtnX());
                    assertEquals(layout.defaultBtnX() + 58, layout.applyBtnX() + 46);
                }
                assertTrue(layout.canvasX() + grid <= 20 + width - 8);
                if (layout.sideBySide()) {
                    assertEquals(20 + width - 8, layout.canvasX() + grid);
                    assertTrue(layout.applyBtnX() + 46 + 12 <= layout.canvasX());
                    assertTrue(layout.statusX() + layout.statusMaxW() + 12 <= layout.canvasX());
                } else assertTrue(layout.canvasY() > layout.clearBtnY() + 18);
            }
        }
    }

    @Test
    void canvasScaleStaysCompactAcrossCommonGridSizes() {
        for (int side : new int[]{5, 7, 9, 11, 15, 16, 25, 33}) {
            int cell = CanvasTexture.cellPxFor(side, side);
            assertTrue(cell >= 1 && cell <= CanvasTexture.MAX_CELL_PX,
                    side + "x" + side + " cell scale out of bounds: " + cell);
            int inner = side * cell;
            assertTrue(inner <= CanvasTexture.MAX_GRID_PX,
                    side + "x" + side + " inner extent too large: " + inner);
        }
        assertTrue(CanvasTexture.bordersVisible(CanvasTexture.cellPxFor(15, 15)),
                "vanilla 15x15 grid should keep visible cell borders");
        assertTrue(CanvasTexture.bordersVisible(CanvasTexture.cellPxFor(25, 25)),
                "25x25 grid should keep visible cell borders");
    }

    @Test
    void sideBySideLayoutAlignsControlsAndCanvasWithoutOverlap() {
        int cw = 9 * CanvasTexture.cellPxFor(9, 9) + 8;
        int ch = 9 * CanvasTexture.cellPxFor(9, 9) + 8;
        for (int width : new int[]{300, 360, 440}) {
            var lo = PixelCanvasSetting.Layout.compute(20, 40, width, cw, ch, 0, 11, false);
            assertTrue(lo.sideBySide(), "width " + width + " should lay out side-by-side");
            assertEquals(20 + 12, lo.contentLeft(), "left edge matches SettingRowLayout (+12)");
            assertEquals(lo.contentLeft(), lo.wx());
            assertEquals(lo.contentLeft(), lo.clearBtnX());
            assertEquals(lo.applyBtnX() + 46, lo.defaultBtnX() + 58,
                    "size row and action row share the same right edge");
            assertEquals(20 + width - 8, lo.canvasX() + lo.canvasW(),
                    "canvas sits flush with the shared right control edge (-8)");
            assertTrue(lo.applyBtnX() + 46 + 12 <= lo.canvasX(), "size row clears canvas");
            assertTrue(lo.defaultBtnX() + 58 + 12 <= lo.canvasX(), "action row clears canvas");
            assertTrue(lo.contentLeft() + lo.labelMaxW() + 12 <= lo.canvasX(), "label column clears canvas");
            assertTrue(lo.totalH() <= 130, "compact height for 9x9 canvas, got " + lo.totalH());
        }
    }

    @Test
    void narrowWidthStacksCleanlyWithoutOverlap() {
        int cw = 15 * CanvasTexture.cellPxFor(15, 15) + 8;
        int ch = 15 * CanvasTexture.cellPxFor(15, 15) + 8;
        var lo = PixelCanvasSetting.Layout.compute(10, 20, 220, cw, ch, 1, 11, true);
        assertFalse(lo.sideBySide(), "narrow width stacks cleanly");
        assertTrue(lo.canvasY() >= lo.clearBtnY() + 16 + 8, "canvas sits below action buttons");
        assertTrue(lo.statusY() >= lo.canvasY() + lo.canvasH(), "status sits below canvas");
        assertTrue(lo.warnPanelY() > lo.statusY(), "warning panel sits below status");
        assertTrue(lo.canvasX() >= lo.contentLeft() && lo.canvasX() + lo.canvasW() <= 10 + 220 - 8,
                "stacked canvas stays within content bounds");
    }
}
