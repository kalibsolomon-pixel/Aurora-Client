package com.aurora.client.config;

import com.aurora.client.memory.MemoryPreset;
import com.aurora.client.theme.ThemeDefinition;
import com.aurora.client.worldmap.WaypointBlocks;
import com.aurora.client.worldmap.WaypointLabel;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConfigSnapshotTest {
    @Test void deferredEncodingOwnsAllMutableData() throws Exception {
        var live = new AuroraConfig();
        live.moduleLayouts.put("clock", new AuroraConfig.ModuleLayout());
        live.itemScales.put("bow", new AuroraConfig.ItemScaleData());
        var point = new AuroraConfig.Waypoint();
        point.blocks = new WaypointBlocks(List.of(new WaypointBlocks.Offset(0, 1, 0)));
        live.waypointsByWorld.put("server", new ArrayList<>(List.of(point)));
        live.waypointsByWorld.put("absent", null);
        live.theme.backgroundOpacity = .123;
        live.soundVolumes.put("rain", .5f);
        String expected = AuroraConfig.GSON.toJson(live);
        var snapshot = new ConfigSnapshot(live);

        var field = ConfigSnapshot.class.getDeclaredField("values");
        field.setAccessible(true);
        Object detached = field.get(snapshot);
        for (var f : AuroraConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || immutable(f.getType())) continue;
            f.setAccessible(true);
            assertNotNull(f.get(live), "Seed a sample for " + f.getName());
            assertNotSame(f.get(live), f.get(detached), "Detach " + f.getName());
        }
        var mutable = List.of("moduleLayouts", "itemScales", "crosshairCustomPixels", "pulsarSettings",
                "hitboxGroups", "theme", "soundVolumes", "waypointsByWorld");
        for (String key : mutable) assertTrue(snapshot.matches(live, AuroraConfig.class.getField(key)), key);
        live.moduleLayouts.get("clock").offsetY++;
        live.itemScales.get("bow").yaw++;
        live.crosshairCustomPixels[0] ^= true;
        live.pulsarSettings.tracking ^= true;
        live.hitboxGroups.passive.targeted.width++;
        live.theme.accent++;
        live.soundVolumes.clear();
        point.blocks = null;
        assertFalse(snapshot.matches(live, AuroraConfig.class.getField("waypointsByWorld")));
        point.x++;
        live.waypointsByWorld.get("server").clear();
        for (String key : mutable) assertFalse(snapshot.matches(live, AuroraConfig.class.getField(key)), key);
        assertEquals(expected, snapshot.json());
    }

    @Test void scalarCopiesHaveNoNestedMutableReferences() {
        for (var type : List.of(AuroraConfig.ModuleLayout.class, AuroraConfig.ItemScaleData.class,
                AuroraConfig.Waypoint.class, dev.phenomena.config.Config.class, ThemeDefinition.class, MemoryPreset.class, WaypointLabel.class,
                com.aurora.client.memory.MemoryExportSettings.class))
            for (var field : type.getDeclaredFields())
                if (!Modifier.isStatic(field.getModifiers())) assertTrue(immutable(field.getType()), field.toString());
    }

    private static boolean immutable(Class<?> type) {
        // MemoryExportSettings is a record of immutable values.
        return type == WaypointBlocks.class || type == WaypointLabel.class || type == com.aurora.client.memory.MemoryExportSettings.class
                || type.isEnum() || type.isPrimitive() || type == String.class || type == Integer.class;
    }
}
