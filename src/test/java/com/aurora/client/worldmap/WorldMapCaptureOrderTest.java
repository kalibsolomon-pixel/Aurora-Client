package com.aurora.client.worldmap;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorldMapCaptureOrderTest {
    private record Offset(int x, int z) {}

    @Test void perimeterWalkMatchesFilteredSquareOrder() {
        for (int radius : new int[]{0, 1, 2, 8, 48}) {
            List<Offset> expected = new ArrayList<>();
            for (int ring = 0; ring <= radius; ring++) {
                for (int z = -ring; z <= ring; z++) {
                    for (int x = -ring; x <= ring; x++) {
                        if (Math.max(Math.abs(x), Math.abs(z)) == ring) expected.add(new Offset(x, z));
                    }
                }
            }
            List<Offset> actual = new ArrayList<>();
            WorldMapClient.forEachCaptureOffset(radius, (x, z) -> actual.add(new Offset(x, z)));
            assertEquals(expected, actual, "radius " + radius);
        }
    }
}
