package com.aurora.client.hud;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HudAlignmentTest {
    private final HudAlignment axis = new HudAlignment();

    @Test void screenEdgesAndCenterWithNoHysteresis() {
        axis.reset(2, 20, 100);
        assertEquals(0, axis.snapped());
        axis.reset(39, 20, 100);
        assertEquals(40, axis.snapped());
        assertEquals(50, axis.line());
        axis.reset(78, 20, 100);
        assertEquals(80, axis.snapped());
        assertEquals(99, axis.line());
        axis.reset(44, 20, 100);
        assertEquals(44, axis.snapped());
        assertEquals(-1, axis.line());
    }

    @Test void nearestModuleWinsAndNeverPullsOutsideTheScreen() {
        axis.reset(21, 10, 100);
        axis.include(14, 10);
        axis.include(20, 25);
        assertEquals(20, axis.snapped());
        axis.reset(25, 10, 100);
        axis.include(19, 21);
        assertEquals(24, axis.snapped());
        assertEquals(29, axis.line());
        axis.reset(2, 10, 100);
        axis.include(-1, 10);
        assertEquals(0, axis.snapped());
    }
}
