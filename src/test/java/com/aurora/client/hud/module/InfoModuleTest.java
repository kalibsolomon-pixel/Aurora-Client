package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InfoModuleTest {
    @Test void holdRequiresAKeyAndNeverOverridesTheMaster() {
        var cfg = new AuroraConfig();
        cfg.infoEnabled = cfg.infoHold = true;
        assertEquals(true, InfoModule.active(cfg, false));
        cfg.infoKey = 10;
        assertEquals(false, InfoModule.active(cfg, false));
        assertEquals(true, InfoModule.active(cfg, true));
        cfg.infoEnabled = false;
        assertEquals(false, InfoModule.active(cfg, true));
        cfg.infoHold = false;
        cfg.infoEnabled = true;
        assertEquals(true, InfoModule.active(cfg, false));
    }

    @Test void hidingPerformanceNeverHidesTheCombinedLayout() {
        var main = new InfoModule();
        var perf = new InfoModule(InfoModule.Panel.PERFORMANCE);
        perf.enabled = false;
        assertEquals(true, main.enabled);
        assertEquals("info", main.id());
        assertEquals("info_performance", perf.id());
    }

    @Test void splitPanelsFollowTheMasterAndKeepSelections() {
        var cfg = AuroraConfig.get();
        boolean enabled = cfg.infoEnabled, split = cfg.infoSplit, position = cfg.infoPosition, coords = cfg.showCoords;
        try {
            var panel = new InfoModule(InfoModule.Panel.POSITION);
            cfg.infoEnabled = cfg.infoPosition = cfg.showCoords = true;
            cfg.infoSplit = false;
            assertEquals(false, panel.isConfigEnabled());
            cfg.infoSplit = true;
            assertEquals(true, panel.isConfigEnabled());
            cfg.infoEnabled = false;
            assertEquals(false, panel.isConfigEnabled());
            cfg.infoEnabled = true;
            cfg.infoPosition = false;
            assertEquals(false, panel.isConfigEnabled());
            assertEquals(true, cfg.showCoords);
        } finally {
            cfg.infoEnabled = enabled;
            cfg.infoSplit = split;
            cfg.infoPosition = position;
            cfg.showCoords = coords;
        }
    }

    @Test void hidingCoordinatesMasksEveryCombinationWithoutChangingPreferences() {
        var cfg = new AuroraConfig();
        for (int mask = 0; mask < 16; mask++) {
            cfg.showCoords = (mask & 1) != 0;
            cfg.infoShowChunkLocal = (mask & 2) != 0;
            cfg.infoShowChunkCoords = (mask & 4) != 0;
            cfg.infoShowYRelSea = (mask & 8) != 0;
            assertEquals(mask, InfoModule.visibleCoordinates(cfg, false));
            assertEquals(0, InfoModule.visibleCoordinates(cfg, true));
            assertEquals(mask, InfoModule.visibleCoordinates(cfg, false));
        }
    }
}
