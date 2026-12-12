package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.util.HexText;

/** The text fields shared by the map and manager editor. */
public record WaypointForm(String name, String coordinates, String dimension,
                           String group, String description, String color) {
    public static final int NAME_LIMIT = 128;

    /** Return the first error in reading order. Apply all fields together only on success. */
    public String applyTo(Waypoint draft) {
        String[] parts = coordinates.trim().split("[,\\s]+");
        if (parts.length != 3) return "X / Y / Z: use three whole numbers";
        int x, y, z;
        try {
            x = Integer.parseInt(parts[0]);
            y = Integer.parseInt(parts[1]);
            z = Integer.parseInt(parts[2]);
        } catch (NumberFormatException invalid) {
            return "X / Y / Z: use three whole numbers";
        }
        if (Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || y < -2048 || y > 2048)
            return "X / Y / Z: out of range";
        String dim = dimension.trim();
        if (!dim.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
            return "Dimension: like minecraft:overworld";
        Integer argb = HexText.parseArgb(color);
        if (argb == null) return "Color: 8 hex digits, like 6633CCFF";

        draft.name = name.isBlank() ? "Waypoint" : name.trim();
        draft.x = x;
        draft.y = y;
        draft.z = z;
        draft.dimension = dim;
        draft.group = group.trim();
        draft.description = description.trim();
        draft.color = argb;
        return null;
    }
}
