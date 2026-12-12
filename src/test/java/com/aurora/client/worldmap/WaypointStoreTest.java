package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaypointStoreTest {
    private static final String SCOPE = "map-local";
    private final AuroraConfig cfg = AuroraConfig.defaults();
    private final List<Waypoint> points = cfg.waypointsByWorld.computeIfAbsent(SCOPE, key -> new ArrayList<>());

    @Test void editsAndNavigationAreAppliedTogetherOnlyToTheLiveRow() {
        var original = death(123);
        points.add(original);
        var draft = new Waypoint("Camp", 42, 70, -34, "test:valley", 0xFF11EE33);
        draft.group = "Travel";
        draft.marker = AuroraConfig.WaypointMarker.SQUARE;
        assertTrue(WaypointStore.edit(cfg, SCOPE, original, draft, true));
        assertEquals(original.id, cfg.waypointNavigationByWorld.get(SCOPE));
        assertEquals("Camp", original.name);
        assertEquals(-34, original.z);
        assertEquals(draft.marker, original.marker);
        assertEquals("Travel", original.group);
        assertTrue(original.death);
        assertEquals(123, original.createdAtMs);
        assertTrue(WaypointStore.edit(cfg, SCOPE, original, draft, false));
        assertEquals(original.id, cfg.waypointNavigationByWorld.get(SCOPE));
        draft.name = "Home";
        assertTrue(WaypointStore.edit(cfg, SCOPE, original, draft, true));
        assertNull(cfg.waypointNavigationByWorld.get(SCOPE));
        assertEquals("Home", original.name);
        points.clear();
        assertFalse(WaypointStore.edit(cfg, SCOPE, original, draft, true));
        assertNull(cfg.waypointNavigationByWorld.get(SCOPE));
    }

    private static Waypoint death(long time) {
        Waypoint point = new Waypoint();
        point.createdAtMs = time;
        point.death = true;
        return point;
    }

    @Test void replacingDeathMarkersClearsOnlyTheLostDestination() {
        var old = death(10);
        var home = new Waypoint();
        points.addAll(List.of(old, home));
        cfg.waypointNavigationByWorld.put(SCOPE, old.id);
        cfg.waypointNavigationByWorld.put("elsewhere", old.id);
        cfg.deathWaypointReplacesPrevious = true;
        var latest = death(20);
        WaypointStore.recordDeath(cfg, SCOPE, latest);
        assertEquals(List.of(home, latest), points);
        assertFalse(cfg.waypointNavigationByWorld.containsKey(SCOPE));
        assertEquals(old.id, cfg.waypointNavigationByWorld.get("elsewhere"));
        cfg.waypointNavigationByWorld.put(SCOPE, home.id);
        WaypointStore.recordDeath(cfg, SCOPE, death(30));
        assertEquals(home.id, cfg.waypointNavigationByWorld.get(SCOPE));
    }

    @Test void pruningKeepsNewestByTimeWithoutReorderingSurvivors() {
        cfg.deathWaypointReplacesPrevious = false;
        cfg.deathWaypointMaxCount = 3;
        var first = death(30);
        var tied = death(30);
        var newest = death(40);
        var home = new Waypoint();
        points.addAll(List.of(newest, first, home, death(10), tied));
        cfg.waypointNavigationByWorld.put(SCOPE, first.id);
        var fresh = death(50);
        WaypointStore.recordDeath(cfg, SCOPE, fresh);
        assertEquals(List.of(newest, home, tied, fresh), points);
        assertFalse(cfg.waypointNavigationByWorld.containsKey(SCOPE));
        cfg.deathWaypointMaxCount = Integer.MIN_VALUE;
        WaypointStore.recordDeath(cfg, SCOPE, first);
        assertEquals(List.of(home, first), points);
    }

    @Test void repairsOnlyBrokenRecordsAndPreservesTheFirstCopyOfATrackedId() {
        var first = new Waypoint();
        var copy = new Waypoint();
        copy.id = first.id;
        copy.dimension = copy.name = copy.group = copy.description = null;
        copy.marker = null;
        points.add(first);
        points.add(null);
        points.add(copy);
        assertTrue(WaypointStore.navigate(cfg, SCOPE, first));
        assertTrue(WaypointStore.repair(cfg, SCOPE, points));
        assertEquals(List.of(first, copy), points);
        assertNotEquals(first.id, copy.id);
        assertEquals("minecraft:overworld", copy.dimension);
        assertEquals("Waypoint", copy.name);
        assertEquals("", copy.group);
        assertEquals("", copy.description);
        assertEquals(AuroraConfig.WaypointMarker.DIAMOND, copy.marker);
        assertEquals(first.id, cfg.waypointNavigationByWorld.get(SCOPE));
        assertFalse(WaypointStore.repair(cfg, SCOPE, points));
        cfg.waypointNavigationByWorld.put(SCOPE, "deleted");
        assertTrue(WaypointStore.repair(cfg, SCOPE, points));
        assertFalse(cfg.waypointNavigationByWorld.containsKey(SCOPE));
    }

    @Test void deletingATrackedMarkerStopsNavigationAndRepeatedEditsAreNoOps() {
        var point = new Waypoint();
        points.add(point);
        assertFalse(WaypointStore.navigate(cfg, null, point));
        assertTrue(WaypointStore.navigate(cfg, SCOPE, point));
        assertFalse(WaypointStore.navigate(cfg, SCOPE, point));
        assertFalse(WaypointStore.remove(cfg, SCOPE, null));
        assertTrue(WaypointStore.remove(cfg, SCOPE, point));
        assertFalse(cfg.waypointNavigationByWorld.containsKey(SCOPE));
        assertFalse(WaypointStore.remove(cfg, SCOPE, point));
        assertFalse(WaypointStore.navigate(cfg, SCOPE, null));
    }

    @Test void longHistoriesCanShrinkWithoutDroppingTheRetainedDestination() {
        cfg.deathWaypointReplacesPrevious = false;
        cfg.deathWaypointMaxCount = 2;
        for (int i = 0; i < 5000; i++) points.add(death(i));
        var target = points.getLast();
        cfg.waypointNavigationByWorld.put(SCOPE, target.id);
        var fresh = death(5000);
        WaypointStore.recordDeath(cfg, SCOPE, fresh);
        assertEquals(List.of(target, fresh), points);
        assertEquals(target.id, cfg.waypointNavigationByWorld.get(SCOPE));
    }
}
