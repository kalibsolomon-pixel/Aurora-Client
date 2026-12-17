package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig.Waypoint;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaypointFormTest {
    private static WaypointForm form(String xyz, String dimension, String color) {
        return new WaypointForm("  Lighthouse ", xyz, dimension, " Shore ", " East ", color);
    }

    @Test void validationReportsTheFirstRemainingProblemWithoutPartialEdits() {
        Waypoint draft = new Waypoint("Old", 1, 2, 3, "minecraft:overworld", 0xFFAABBCC);
        for (String coords : new String[]{"1 2", "1.1 2 3", "1 2 3 4", "1 -2049 3",
                "-2147483648 1 2", "0 0 30000001", "0 0 2147483648"}) {
            assertTrue(form(coords, "bad", "bad").applyTo(draft).startsWith("X / Y / Z"), coords);
        }
        assertTrue(form("4 5 6", "bad", "bad").applyTo(draft).startsWith("Dimension"));
        assertTrue(form("4 5 6", "mod:place", "bad").applyTo(draft).startsWith("Color"));
        assertEquals("Old", draft.name);
        assertEquals(1, draft.x);
        assertEquals("minecraft:overworld", draft.dimension);
        assertEquals(0xFFAABBCC, draft.color);
    }

    @Test void splitFieldsReportTheOffendingAxisAndAcceptPastedTriples() {
        assertArrayEquals(new String[]{"48", "71", "-24"}, WaypointForm.splitCoordinates(" 48, 71\t-24 "));
        assertNull(WaypointForm.axisError(0, " -30000000 "));
        assertNull(WaypointForm.axisError(1, "2048"));
        assertTrue(WaypointForm.axisError(0, "30 40").startsWith("X "));
        assertTrue(WaypointForm.axisError(1, "-2049").startsWith("Y "));
        assertTrue(WaypointForm.axisError(2, "").startsWith("Z "));
    }

    @Test void acceptsPastedCoordinatesAndKeepsWaypointIdentity() {
        var draft = new Waypoint();
        String id = draft.id;
        draft.visible = false;
        assertNull(form("-30000000, 2048,\t30000000", " mod:region/a ", "#FFAABBCC").applyTo(draft));
        assertEquals(id, draft.id);
        assertFalse(draft.visible);
        assertEquals("Lighthouse", draft.name);
        assertEquals(-30_000_000, draft.x);
        assertEquals(2048, draft.y);
        assertEquals(30_000_000, draft.z);
        assertEquals("mod:region/a", draft.dimension);
        assertEquals("Shore", draft.group);
        assertEquals("East", draft.description);
        assertEquals(0xFFAABBCC, draft.color);
    }
}
