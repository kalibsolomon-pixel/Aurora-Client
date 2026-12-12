package com.aurora.client.worldmap;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MinimapMarkersTest {
    private final MinimapMarkers pins = new MinimapMarkers();

    @Test void firstRimPinWinsAcrossCellBoundariesButLocalMarkersRemain() {
        pins.reset(128, false, true);
        pins.project(0, 400, -1, .5, true);
        pins.project(1, 200, 1, .5, false);
        pins.project(2, 15, 0, .5, false);
        assertEquals(200, pins.distance(0));
        assertTrue(pins.nearPin(118, 64));
        assertFalse(pins.shown(1));
        assertTrue(pins.shown(2));
        assertEquals(0, pins.distance(2));
        pins.reset(128, false, true);
        assertFalse(pins.nearPin(118, 64));
        pins.project(0, 200, 1, .5, false);
        assertEquals(100, pins.distance(0));
    }

    @Test void sideLabelsMoveInwardPastTheCompassAndAvoidThePlayer() {
        for (boolean circle : new boolean[]{false, true}) {
            pins.reset(128, circle, true);
            pins.project(0, 1000, 0, 1, true);
            pins.reserveCompass(106, 64, 6, 9);
            assertTrue(pins.placeDistance(0, 24, 9));
            assertTrue(Math.abs(pins.labelBottom() - 4.5 - 64) > 12);
            assertTrue(pins.labelX() - 12 > 70);
            assertTrue(pins.labelX() + 12 < 126);
        }
    }

    @Test void distanceLabelsStayInsideBothMasksAtEveryBearingAndSupportedSize() {
        for (boolean circle : new boolean[]{true, false}) {
            for (int size : new int[]{64, 128, 256}) {
                int placed = 0;
                for (int degrees = 0; degrees < 360; degrees++) {
                    double angle = Math.toRadians(degrees);
                    pins.reset(size, circle, true);
                    pins.project(0, 500 * Math.cos(angle), 500 * Math.sin(angle), 1, false);
                    if (!pins.placeDistance(0, 20, 9)) continue;
                    placed++;
                    double dx = Math.abs(pins.labelX() - size * .5) + 10;
                    double dy = Math.abs(pins.labelBottom() - 4.5 - size * .5) + 4.5;
                    assertTrue((circle ? Math.hypot(dx, dy) : Math.max(dx, dy)) <= size * .5 - 1);
                }
                if (size >= 128) assertEquals(360, placed);
            }
        }
    }
}
