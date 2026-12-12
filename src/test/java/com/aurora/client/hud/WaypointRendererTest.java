package com.aurora.client.hud;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaypointRendererTest {
    @Test void beamHeightGrowsWithViewingDistanceButStaysBounded() {
        assertEquals(3, WaypointRenderer.beamHeight(0));
        assertEquals(15, WaypointRenderer.beamHeight(40));
        assertEquals(96, WaypointRenderer.beamHeight(30000));
    }

    @Test void elevationIsRelativeToStandingOnTheMarkerAndIgnoresSmallSteps() {
        assertEquals("15m", WaypointRenderer.destinationDistance(15, 2));
        assertEquals("15m", WaypointRenderer.destinationDistance(15, -3));
        assertEquals("15m  ·  4m up", WaypointRenderer.destinationDistance(15, 4));
        assertEquals("15m  ·  6m down", WaypointRenderer.destinationDistance(15, -6));
    }
    @Test void clampedLabelsPointTowardTheCorrectEdgeEvenAtCorners() {
        assertNull(WaypointRenderer.edgeChevron(120, 80, 320, 180));
        assertEquals("\uE5CB", WaypointRenderer.edgeChevron(-30, 90, 320, 180));
        assertEquals("\uE5CC", WaypointRenderer.edgeChevron(500, 200, 320, 180));
        assertEquals("\uE5CE", WaypointRenderer.edgeChevron(160, 0, 320, 180));
        assertEquals("\uE5CF", WaypointRenderer.edgeChevron(350, 300, 320, 180));
    }
}
