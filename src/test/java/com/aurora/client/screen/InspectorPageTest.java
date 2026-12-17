package com.aurora.client.screen;

import com.aurora.client.screen.setting.BooleanSetting;
import com.aurora.client.screen.setting.SectionHeaderSetting;
import com.aurora.client.screen.setting.SliderSetting;
import com.aurora.client.ui.layout.ScreenLayout;
import com.aurora.client.ui.util.SettingRowLayout;
import com.aurora.client.ui.util.SplitLayout;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class InspectorPageTest {
    @Test void frameLeavesRoomForNavigationAndKeepsTheDetailInsideTheWindow() {
        assertFalse(SplitLayout.fits(499, 900));
        assertFalse(SplitLayout.fits(1500, 315));
        for (int width : new int[]{500, 617, 720, 1920}) {
            for (int height : new int[]{316, 431, 1080}) {
                assertTrue(SplitLayout.fits(width, height));
                var menu = SplitLayout.resolve(width, height);
                var frame = menu.frame();
                assertTrue(frame.x() >= 12 && frame.y() >= 12);
                assertEquals(width / 2, frame.x() + frame.width() / 2);
                assertEquals(height / 2, frame.y() + frame.height() / 2);
                assertEquals(frame.x() + menu.sidebar(), menu.detail().x());
                assertEquals(frame.width(), menu.sidebar() + menu.detail().width());
                assertTrue(menu.detail().width() >= 330);
                assertTrue(menu.previewHeight() <= frame.height() / 3);
            }
        }
    }

    @Test void readoutAndTrackKeepTheirOwnHitRegionsAtBothColumnWidths() {
        for (int width : new int[]{205, 236, 320, 460}) {
            var row = SettingRowLayout.measure(SettingRowLayout.Kind.SLIDER, "Background Opacity",
                    width, 11, s -> s.length() * 6);
            var result = row.trailingSliderValue();
            assertEquals(row.label(), result.label());
            assertEquals(row.control().width(), result.control().width());
            assertTrue(result.control().x() > result.label().x() + result.label().width());
            assertTrue(result.control().x() + result.control().width() + SettingRowLayout.KNOB_RESERVE < result.value().x());
            assertEquals(width - 8, result.value().x() + result.value().width());
        }
    }

    @Test void columnsReuseSettingsAndTheNextGroupClearsBothColumns() {
        var size = SliderSetting.ofInt("Size", () -> 2, value -> {}, 1, 20);
        var blend = new BooleanSetting("Vanilla Blending", () -> false, value -> {});
        var indicators = new SectionHeaderSetting("Indicators");
        var page = new InspectorPage(new FeatureMetadata("crosshair", "Crosshair", "",
                () -> true, value -> {}, List.of(size, blend, indicators)));
        SectionHeaderSetting.bind(page.meta.settings, "inspector-test");
        page.expandColumns();
        assertTrue(size.isVisible() && blend.isVisible());
        var layout = new ScreenLayout();
        for (int width : new int[]{460, 330, 461}) {
            layout.begin(null);
            page.resize(width, 72);
            page.begin(0);
            int i = 0;
            for (var row : page.meta.settings) {
                page.place(layout, row, "test/" + i++, 0, width, row == size ? 56 : 22, 4);
            }
            var left = layout.bounds(size);
            var right = layout.bounds(blend);
            if (width >= 410) {
                assertEquals(left.top(), right.top());
                assertTrue(left.x() + left.width() < right.x());
            } else {
                assertEquals(left.x(), right.x());
                assertTrue(right.top() > left.top() + left.height());
            }
            assertTrue(layout.bounds(indicators).top() > Math.max(left.top() + left.height(), right.top() + right.height()));
        }
    }
}
