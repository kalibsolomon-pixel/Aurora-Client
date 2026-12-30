package com.aurora.client.hud.module;

import com.aurora.client.hud.HudAnchor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HudEditorFrameTest {
    private static final class LivePanel extends HudModule {
        int w = 100, h = 20;
        LivePanel() { super("live"); }
        public int getWidth() { return w; }
        public int getHeight() { return h; }
        protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {}
    }

    private final LivePanel panel = new LivePanel();
    private final HudEditorFrame frame = new HudEditorFrame(panel);

    @Test void changingTextCannotMoveTheTargetOnEntryHoverOrPress() {
        panel.anchor = HudAnchor.CENTER;
        frame.refresh(854, 480, 0, 0, false);
        int x = frame.badgeX(), y = frame.badgeY();
        panel.w = 45;
        panel.h = 10;
        frame.refresh(854, 480, x - 12, y, false);
        frame.setBadgeVisible(true);
        panel.w = 148;
        panel.h = 32;
        frame.refresh(854, 480, x + 4, y + 4, false);
        assertEquals(100, frame.width());
        assertEquals(20, frame.height());
        for (int i = 0; i < HudEditorFrame.BADGE; i++) {
            for (int j = 0; j < HudEditorFrame.BADGE; j++) assertTrue(frame.onBadge(x + i, y + j));
        }
        assertFalse(frame.onBadge(x + HudEditorFrame.BADGE, y));
        frame.refresh(854, 480, 0, 0, false);
        assertEquals(148, frame.width());
        assertEquals(32, frame.height());
        assertNotEquals(x, frame.badgeX());
    }

    @Test void badgeWinsOverAdjacentRowAndItsGripMarginOnlyWhileVisible() {
        panel.h = 9;
        frame.refresh(320, 240, 0, 0, false);
        LivePanel neighbour = new LivePanel();
        neighbour.offsetY = panel.offsetY + panel.h;
        HudEditorFrame below = new HudEditorFrame(neighbour);
        below.refresh(320, 240, 0, 0, false);
        int x = frame.badgeX() + 8, y = frame.badgeY() + 8;
        assertTrue(frame.onCorner(x, y));
        assertFalse(frame.onBadge(x, y));
        assertTrue(frame.hitPriority(x, y - 3, true) > below.hitPriority(x, y - 3, true));
        frame.setBadgeVisible(true);
        assertTrue(frame.hitPriority(x, y, true) > below.hitPriority(x, y, true));
        assertTrue(frame.hitPriority(x, y, false) < below.hitPriority(x, y, false));
        panel.enabled = false;
        assertFalse(frame.onBadge(x, y));
        assertFalse(frame.onCorner(x, y));
    }

    @Test void scaledDragUsesTheOriginalContentUntilReleaseOrLayoutChange() {
        panel.scale = 0.75f;
        frame.refresh(320, 240, 0, 0, false);
        panel.w = 180;
        panel.h = 55;
        panel.offsetX = 60;
        panel.scale = 1.25f;
        frame.place(320, 240);
        frame.refresh(320, 240, 319, 239, true);
        assertEquals(60, frame.x());
        assertEquals(125, frame.width());
        assertEquals(25, frame.height());
        frame.invalidate();
        assertEquals(0, frame.hitPriority(70, 10, true));
        frame.refresh(320, 240, 70, 10, false);
        assertEquals(225, frame.width());
        assertEquals(69, frame.height());
    }

    @Test void tinyDockedPanelKeepsTheEntireBadgeOnScreen() {
        panel.w = panel.h = 8;
        panel.scale = 0.5f;
        panel.offsetX = 0;
        panel.offsetY = 236;
        frame.refresh(320, 240, 0, 238, false);
        assertEquals(0, frame.badgeX());
        assertEquals(240 - HudEditorFrame.BADGE, frame.badgeY());
    }

    @Test void resizeIsContinuousAtEveryCornerAndDoesNotGrowAgainAcrossThePivot() {
        for (int dx : new int[]{-100, 100}) {
            for (int dy : new int[]{-20, 20}) {
                assertEquals(1f, HudEditorFrame.resizeScale(1, 0, 0, dx, dy));
                assertEquals(1f, HudEditorFrame.resizeScale(1, dy, -dx, dx, dy));
                assertEquals(1.5f, HudEditorFrame.resizeScale(1, dx / 2, dy / 2, dx, dy));
                assertEquals(HudModule.MIN_SCALE, HudEditorFrame.resizeScale(1, -3 * dx, -3 * dy, dx, dy));
                assertEquals(HudModule.MAX_SCALE, HudEditorFrame.resizeScale(1, 3 * dx, 3 * dy, dx, dy));
            }
        }
    }
}
