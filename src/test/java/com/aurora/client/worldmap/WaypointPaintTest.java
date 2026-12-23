package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.worldmap.WaypointBlocks.Offset;
import com.aurora.client.worldmap.WaypointPaint.Plane;
import com.google.gson.Gson;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaypointPaintTest {
    @Test void strokeInterpolatesAcrossMissedEventsAndUndoKeepsTheAnchor() {
        var draft = new WaypointPaint(null);
        draft.begin(0, 0);
        draft.stroke(Plane.FLOOR, 0, 4, 0, false);
        draft.stroke(Plane.FLOOR, 0, 4, 2, false);
        assertEquals(7, draft.count());
        draft.begin(4, 0);
        draft.stroke(Plane.FLOOR, 0, 0, 0, true);
        assertEquals(4, draft.count());
        draft.undo();
        assertEquals(7, draft.count());
        draft.undo();
        assertNull(draft.result());
        assertFalse(draft.canUndo());
    }

    @Test void aimingAtAirDoesNotInventAnAnchorAndTheFirstHitMayBeAtZero() {
        var capture = new WaypointBlocks.Capture("test:world");
        assertNull(capture.preview());
        assertNull(capture.finish(AuroraConfig.WaypointDisplay.BLOCK));
        capture.visit(0, 0, 0);
        capture.visit(0, 1, 0);
        assertEquals(2, capture.preview().blockCount());
        assertEquals(0, capture.preview().y);
    }

    @Test void allPlanesRoundTripAndPreserveTilesOutsideTheVisibleGrid() {
        var distant = new Offset(-40, 12, 8);
        for (var plane : Plane.values()) {
            assertEquals(distant, plane.offset(plane.u(distant), plane.v(distant), plane.layer(distant)));
        }
        var draft = new WaypointPaint(new WaypointBlocks(List.of(distant)));
        draft.begin(1, -2);
        draft.stroke(Plane.FRONT, 0, 1, -2, false);
        draft.begin(0, -2);
        draft.stroke(Plane.SIDE, 1, 0, -2, false);
        assertEquals(List.of(distant, new Offset(1, 2, 0)), draft.result().offsets());
        draft.clear();
        assertEquals(1, draft.count());
        draft.undo();
        assertEquals(3, draft.count());
    }

    @Test void joinedBlocksHaveNoInternalFacesOrLinesAcrossTheSurface() {
        var wall = new WaypointMesh(new WaypointBlocks(List.of(new Offset(0, 1, 0))));
        assertEquals(10, wall.faces().size());
        int lines = 0;
        for (var face : wall.faces()) {
            if (face.firstEdge()) lines++;
            if (face.lastEdge()) lines++;
        }
        // Four long edges are each made of two segments, plus both end squares.
        assertEquals(16, lines);
        assertEquals(2, wall.top());
        assertEquals(.5, wall.centerX());
        var corner = new WaypointMesh(new WaypointBlocks(List.of(new Offset(0, 1, 0), new Offset(1, 1, 0))));
        assertEquals(14, corner.faces().size());
        assertEquals(.5 + 1d / 3, corner.centerX());
    }

    @Test void labelIsIndependentOfMapNameAndSurvivesSaveReloadAndReset() {
        var gson = new Gson();
        var original = gson.fromJson("{\"name\":\"Home\"}", Waypoint.class);
        assertEquals(WaypointLabel.DEFAULT, original.label);
        var cfg = new AuroraConfig();
        WaypointStore.list(cfg, "world", true).add(original);
        var draft = gson.fromJson(gson.toJson(original), Waypoint.class);
        draft.label = new WaypointLabel("  Bed ", "minecraft:red_bed", WaypointLabel.Layout.INLINE,
                WaypointLabel.Background.DARK, false, false, 150);
        assertEquals("Home", original.label.caption(original.name));
        assertTrue(WaypointStore.edit(cfg, "world", original, draft, false));
        var loaded = gson.fromJson(gson.toJson(original), Waypoint.class);
        assertEquals(draft.label, loaded.label);
        assertEquals("Bed", loaded.label.caption(loaded.name));
        assertEquals("Home", loaded.name);
        assertEquals(3, loaded.label.scale(3));
        loaded.label = null;
        assertTrue(WaypointStore.repair(cfg, "world", new java.util.ArrayList<>(List.of(loaded))));
        assertEquals(WaypointLabel.DEFAULT, loaded.label);
        assertFalse(new WaypointLabel("", "", WaypointLabel.Layout.ICON, null, true, true, 100).hasName());
    }
}
