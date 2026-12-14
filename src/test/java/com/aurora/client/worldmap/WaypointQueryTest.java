package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig.Waypoint;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class WaypointQueryTest {
    @Test void distanceSortKeepsOtherDimensionsAfterReachableWaypoints() {
        var remote = waypoint(0, "other");
        var far = waypoint(200, "here");
        var near = waypoint(-10, "here");
        var points = new ArrayList<>(List.of(remote, far, near));
        points.sort(WaypointQuery.byDistance("here", 0, 0));
        assertEquals(List.of(near, far, remote), points);
    }
    private static Waypoint waypoint(int x, String dim) {
        return new Waypoint("same name", x, 64, 0, dim, 0xFF123456);
    }
    @Test void filtersAllVisibilityRulesAndKeepsSelectedTargetFirst() {
        Waypoint near = waypoint(1, "minecraft:overworld");
        Waypoint target = waypoint(99, "minecraft:overworld");
        Waypoint hidden = waypoint(0, "minecraft:overworld"); hidden.visible = false;
        Waypoint group = waypoint(0, "minecraft:overworld"); group.group = "mines";
        Waypoint other = waypoint(0, "minecraft:the_nether");
        List<Waypoint> result = WaypointQuery.select(List.of(near, target, hidden, group, other),
                "minecraft:overworld", Set.of("mines"), target.id, 0, 0, 1000, 2);
        assertEquals(List.of(target, near), result);
        assertTrue(WaypointQuery.select(List.of(target), "minecraft:overworld", Set.of(), target.id, 0, 0, 5, 2).isEmpty());
    }
    @Test void markerLimitAppliesAfterClippingToTheMapBetweenTheToolbars() {
        var view = new MapViewport();
        var behindToolbar = waypoint(0, "test");
        behindToolbar.z = 105;
        var visible = waypoint(140, "test");
        var west = waypoint(-165, "test");
        var all = List.of(behindToolbar, visible, west);
        assertEquals(List.of(visible, west), WaypointQuery.inView(all, "test", Set.of(),
                behindToolbar.id, view, 427, 240, 60, 216, 8, 2));
        assertEquals(List.of(behindToolbar, visible), WaypointQuery.inView(all, "test", Set.of(),
                behindToolbar.id, view, 427, 360, 60, 336, 8, 2));
        assertEquals(List.of(west), WaypointQuery.inView(all, "test", Set.of(),
                west.id, view, 427, 240, 60, 216, 8, 1));
    }

    @Test void mapIncludesPartlyVisibleMarkersAtNegativeCoordinatesAndFiltersHiddenGroups() {
        var view = new MapViewport();
        view.center(-200, -300);
        var edge = waypoint(-307, "test"); edge.z = -300;
        var outside = waypoint(-309, "test"); outside.z = -300;
        var hidden = waypoint(-200, "test"); hidden.z = -300; hidden.group = "hidden";
        assertEquals(List.of(edge), WaypointQuery.inView(List.of(hidden, edge, outside), "test", Set.of("hidden"),
                null, view, 200, 180, 30, 160, 8, 5));
    }

    @Test void directAndCappedSelectionAgreeOnTiesFilteringAndDestinationPriority() {
        Waypoint a = waypoint(1, "here"); a.id = "a";
        Waypoint b = waypoint(-2, "here"); b.id = "b";
        Waypoint legacy = waypoint(1, "here"); legacy.id = null;
        Waypoint target = waypoint(80, "here");
        Waypoint hidden = waypoint(0, "here"); hidden.group = "hidden";
        var points = new ArrayList<>(List.of(b, hidden, target, a, legacy, waypoint(0, "elsewhere")));
        points.add(null);
        var expected = List.of(target, legacy, a, b);
        for (int cap : new int[]{4, 7, 64}) {
            var selected = WaypointQuery.select(points, "here", Set.of("hidden"), target.id, 0, 0, 100, cap);
            assertEquals(expected, selected);
            assertThrows(UnsupportedOperationException.class, selected::clear);
            assertEquals(expected, WaypointQuery.inView(points, "here", Set.of("hidden"), target.id,
                    new MapViewport(), 300, 200, 20, 180, 8, cap));
        }
        assertSame(b, points.getFirst());
        assertEquals(List.of(legacy, a), WaypointQuery.select(points, "here", Set.of("hidden"), null, 0, 0, 100, 2));
    }

    @Test void directSelectionReturnsAnIndependentSnapshotForZeroOneAndSeveralMatches() {
        var near = waypoint(1, "here");
        var far = waypoint(50, "here");
        var points = new ArrayList<>(List.of(far, near));
        assertTrue(WaypointQuery.select(points, "here", null, null, 0, 0, 1, 64).isEmpty());
        var one = WaypointQuery.select(points, "here", null, null, 0, 0, 2, 64);
        var both = WaypointQuery.select(points, "here", null, null, 0, 0, 100, 64);
        points.clear();
        assertEquals(List.of(near), one);
        assertEquals(List.of(near, far), both);
    }

    @Test void largeCollectionsStayBoundedAndNamesAreNotIdentity() {
        List<Waypoint> waypoints = new ArrayList<>();
        for (int i = 9999; i >= 0; i--) waypoints.add(waypoint(i, "test:world"));
        List<Waypoint> selected = WaypointQuery.select(waypoints, "test:world", Set.of(), null, 0, 0, 20000, 64);
        assertEquals(64, selected.size());
        for (int i = 0; i < selected.size(); i++) assertEquals(i, selected.get(i).x);
        assertEquals(10000, waypoints.stream().map(w -> w.id).distinct().count());
        assertEquals(256, WaypointQuery.select(waypoints, "test:world", Set.of(), null, 0, 0, 20000, Integer.MAX_VALUE).size());
    }
    @Test void olderJsonGainsStableIdAndDefaultsWithoutLosingCoordinates() {
        com.google.gson.Gson gson = new com.google.gson.Gson();
        Waypoint waypoint = gson.fromJson("{\"name\":\"Old\",\"x\":-513,\"y\":70,\"z\":1025}", Waypoint.class);
        assertNotNull(waypoint.id); assertTrue(waypoint.visible);
        assertEquals(-513, waypoint.x);
        Waypoint reloaded = gson.fromJson(gson.toJson(waypoint), Waypoint.class);
        assertEquals(waypoint.id, reloaded.id);
    }
}
