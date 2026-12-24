package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.InfoHud;
import com.aurora.client.screen.setting.BooleanSetting;
import com.aurora.client.screen.setting.KeybindSetting;
import com.aurora.client.screen.setting.SectionHeaderSetting;
import com.aurora.client.ui.layout.ScreenLayout;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HudControlLayoutTest {
    @Test void movementKeysRetainTheirOwnCaptureRowsAndStackBeforeTheReadout() {
        var sprint = new KeybindSetting("Toggle Sprint Key", () -> -1, v -> {});
        var sneak = new KeybindSetting("Toggle Sneak Key", () -> -1, v -> {});
        var status = new SectionHeaderSetting("Status HUD");
        var visibility = new BooleanSetting("Show Status HUD", () -> false, v -> {});
        var style = new SectionHeaderSetting("Appearance");
        var page = new InspectorPage(new FeatureMetadata("toggle_sprint_sneak", "Sprint", "",
                () -> true, v -> {}, List.of(new SectionHeaderSetting("Sprint & Sneak Keys"),
                sprint, sneak, status, visibility, style)));
        var rows = page.meta.settings;
        SectionHeaderSetting.bind(rows, page.meta.id);
        page.expandColumns();
        assertTrue(visibility.isVisible());
        assertSame(sprint, sprint.row());
        assertSame(sneak, sneak.row());
        assertTrue(rows.get(rows.indexOf(style) - 1) instanceof InspectorPreview);
        for (int width : new int[]{500, 290, 500}) {
            var layout = new ScreenLayout();
            layout.begin(null);
            page.resize(width, 120);
            page.begin(0, 10);
            int i = 0;
            for (var row : rows) page.place(layout, row, "row" + i++, 0, width, 28, 4);
            var left = layout.bounds(sprint);
            var right = layout.bounds(sneak);
            if (width == 500) {
                assertEquals(left.top(), right.top());
                assertTrue(right.x() > left.x() + left.width());
            } else {
                assertEquals(left.x(), right.x());
                assertTrue(right.top() > left.top() + left.height());
            }
            assertTrue(layout.bounds(status).top() > right.top() + right.height());
        }
    }

    @Test void stagingARecipeDoesNotChangeLiveReadings() {
        var cfg = new AuroraConfig();
        InfoHud.Preset.SURVIVAL.apply(cfg);
        var choice = new HudControls.PresetChoice();
        choice.choose(InfoHud.Preset.PVP);
        assertTrue(choice.pending());
        assertEquals(InfoHud.Preset.PVP, choice.shown(cfg));
        assertEquals("FPS, Frame time", choice.rows(cfg, InfoHud.Group.PERFORMANCE));
        assertEquals("None", choice.rows(cfg, InfoHud.Group.WORLD));
        assertEquals(InfoHud.Preset.SURVIVAL, InfoHud.Preset.current(cfg));
    }
}
