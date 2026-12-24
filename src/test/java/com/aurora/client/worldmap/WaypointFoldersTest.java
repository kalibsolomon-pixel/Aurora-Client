package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaypointFoldersTest {
    private final AuroraConfig cfg = AuroraConfig.defaults();
    private final Waypoint here = add("world-one", "Mines");
    private final Waypoint there = add("world-two", "Mines");

    private Waypoint add(String scope, String folder) {
        var point = new Waypoint();
        point.group = folder;
        WaypointStore.list(cfg, scope, true).add(point);
        return point;
    }

    @Test void renameHereKeepsOtherWorldAndIndividualVisibilityAndNavigation() {
        cfg.waypointHiddenGroups.add("Mines");
        WaypointStore.navigate(cfg, "world-one", here);
        there.visible = false;
        var review = WaypointFolders.count(cfg, "world-one", "Mines");
        assertEquals(new WaypointFolders.Counts(1, 2), review);
        assertNull(WaypointFolders.rename(cfg, "world-one", "Mines", " Ore ", false, review));
        assertEquals("Ore", here.group);
        assertEquals("Mines", there.group);
        assertFalse(there.visible);
        assertEquals(here.id, cfg.waypointNavigationByWorld.get("world-one"));
        assertFalse(WaypointQuery.shown(here, cfg.waypointHiddenGroups));
        assertTrue(cfg.waypointHiddenGroups.contains("Mines"));
        cfg.waypointHiddenGroups.remove("Ore");
        assertTrue(WaypointQuery.shown(here, cfg.waypointHiddenGroups));
    }

    @Test void renameAcrossWorldsMovesHiddenSettingWithoutMerging() {
        cfg.waypointHiddenGroups.add("Mines");
        var review = WaypointFolders.count(cfg, "world-one", "Mines");
        add("world-two", "Used");
        assertNotNull(WaypointFolders.rename(cfg, "world-one", "Mines", "Used", true, review));
        assertEquals("Mines", here.group);
        assertEquals("Mines", there.group);
        assertNull(WaypointFolders.rename(cfg, "world-one", "Mines", "Ore", true, review));
        assertEquals("Ore", here.group);
        assertEquals("Ore", there.group);
        assertTrue(cfg.waypointHiddenGroups.contains("Ore"));
        assertFalse(cfg.waypointHiddenGroups.contains("Mines"));
    }

    @Test void staleConfirmationAndInvalidNamesDoNotWrite() {
        var review = WaypointFolders.count(cfg, "world-one", "Mines");
        assertNotNull(WaypointFolders.rename(cfg, "world-one", "Mines", "  ", false, review));
        cfg.waypointHiddenGroups.add("Hidden");
        assertNotNull(WaypointFolders.rename(cfg, "world-one", "Mines", "Hidden", false, review));
        add("world-three", "Mines");
        assertNotNull(WaypointFolders.rename(cfg, "world-one", "Mines", "Ore", true, review));
        assertEquals("Mines", here.group);
        assertEquals("Mines", there.group);
    }
}
