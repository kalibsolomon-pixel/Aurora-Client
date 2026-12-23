package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.config.AuroraConfig.WaypointDisplay;
import com.aurora.client.worldmap.WaypointBlocks.Offset;
import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaypointBlocksTest {
    private final Gson gson = new Gson();

    @Test void tapsAndExistingFilesKeepTheirShapeAndGlobalDisplay() {
        var capture = new WaypointBlocks.Capture(1, 2, 3, "test:world");
        capture.visit(1, 2, 3);
        for (Waypoint w : List.of(capture.finish(WaypointDisplay.BEAM), gson.fromJson("{}", Waypoint.class))) {
            assertEquals(1, w.blockCount());
            assertNull(w.blocks);
            assertNull(w.display);
            assertEquals("", w.icon);
        }
    }

    @Test void samplesExactTilesOnceAndMovesTheWholeShapeWithItsAnchor() {
        var capture = new WaypointBlocks.Capture(-15, 80, 2, "test:world");
        capture.visit(-15, 79, 2);
        capture.visit(-12, 79, -5);
        capture.visit(-15, 80, 2);
        capture.visit(-15, 79, 2);
        var w = capture.finish(WaypointDisplay.BEAM);
        assertEquals(3, w.blockCount());
        assertEquals(WaypointDisplay.BOTH, w.display);
        w.icon = "home";
        var edited = gson.fromJson(gson.toJson(w), Waypoint.class);
        edited.x = 100;
        edited.display = WaypointDisplay.BLOCK;
        edited.icon = "star";
        var cfg = new AuroraConfig();
        WaypointStore.list(cfg, "a", true).add(w);
        assertTrue(WaypointStore.edit(cfg, "a", w, edited, true));
        assertEquals("star", w.icon);
        assertEquals(WaypointDisplay.BLOCK, w.display);
        assertEquals(List.of(new Offset(0, -1, 0), new Offset(3, -1, -7)), w.blocks.offsets());
        assertEquals(103, w.x + w.blocks.offsets().get(1).x());
        assertEquals(w.id, cfg.waypointNavigationByWorld.get("a"));
        edited.blocks = null;
        assertEquals(3, w.blockCount());
        assertTrue(WaypointStore.edit(cfg, "a", w, edited, false));
        assertEquals(1, w.blockCount());
    }

    @Test void persistedAndLiveShapesHaveTheSameBoundAndImmutableContents() {
        var capture = new WaypointBlocks.Capture(0, 0, 0, "test:world");
        var input = new ArrayList<Offset>();
        input.add(null);
        input.add(new Offset(Integer.MIN_VALUE, 0, 0));
        for (int x = 0; x < 500; x++) {
            capture.visit(x, 0, 0);
            input.add(new Offset(x, 0, 0));
            input.add(new Offset(x, 0, 0));
        }
        var blocks = new WaypointBlocks(input);
        input.clear();
        var w = capture.finish(WaypointDisplay.BLOCK);
        assertNull(w.display);
        assertEquals(WaypointBlocks.LIMIT, w.blockCount());
        assertEquals(w.blocks, blocks);
        assertThrows(UnsupportedOperationException.class, () -> blocks.offsets().clear());
    }
}
