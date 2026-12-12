package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InfoModuleTest {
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
