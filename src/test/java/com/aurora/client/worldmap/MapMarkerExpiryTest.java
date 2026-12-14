package com.aurora.client.worldmap;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MapMarkerExpiryTest {
    /** Seed real entries without a window or GPU. An empty layer can be disposed headlessly. */
    @Test @SuppressWarnings("unchecked")
    void unusedMarkersExpireInAccessOrderEvenWhenDrawingStops() throws Exception {
        var field = MapMarkers.class.getDeclaredField("templates");
        field.setAccessible(true);
        var templates = (Long2ObjectLinkedOpenHashMap<Object>) field.get(null);
        var pixels = MapMarkers.class.getDeclaredField("pixels");
        pixels.setAccessible(true);
        var type = Class.forName(MapMarkers.class.getName() + "$Template");
        var constructor = type.getDeclaredConstructor(int.class, int.class);
        constructor.setAccessible(true);
        var used = type.getDeclaredField("used");
        used.setAccessible(true);
        MapMarkers.dispose();
        try {
            for (long key = 1; key <= 3; key++) {
                Object entry = constructor.newInstance(8, 4);
                used.setLong(entry, key);
                templates.putAndMoveToLast(key, entry);
            }
            pixels.setInt(null, 96);
            used.setLong(templates.getAndMoveToLast(1L), 50);
            MapMarkers.beginFrame(122);
            assertEquals(3, templates.size());
            MapMarkers.beginFrame(123);
            assertFalse(templates.containsKey(2L));
            assertEquals(64, pixels.getInt(null));
            MapMarkers.beginFrame(170);
            assertEquals(1L, templates.firstLongKey());
            assertEquals(32, pixels.getInt(null));
            MapMarkers.beginFrame(171);
            assertTrue(templates.isEmpty());
            assertEquals(0, pixels.getInt(null));
        } finally {
            MapMarkers.dispose();
        }
    }
}
