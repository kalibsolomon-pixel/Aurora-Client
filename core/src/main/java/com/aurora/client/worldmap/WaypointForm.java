package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.util.HexText;

/** The text fields shared by the map and manager editor. */
public record WaypointForm(String name, String coordinates, String dimension,
                           String group, String description, String color) {
    public static final int NAME_LIMIT = 128;

    public static String[] splitCoordinates(String input) {
        return input.strip().split("[,\\s]+");
    }

    /** Validate the separate fields before joining them so a blank axis cannot borrow a neighbor's value. */
    public static String axisError(int index, String value) {
        char axis = "XYZ".charAt(index);
        int limit = axis == 'Y' ? 2048 : 30_000_000;
        try {
            if (Math.abs((long) Integer.parseInt(value.strip())) > limit)
                return axis + " must be between -" + limit + " and " + limit;
        } catch (NumberFormatException invalid) {
            return axis + " must be a whole number";
        }
        return null;
    }

    /** Return the first error in reading order. Apply all fields together only on success. */
    public String applyTo(Waypoint draft) {
        String[] parts = splitCoordinates(coordinates);
        if (parts.length != 3) return "X / Y / Z: use three whole numbers";
        for (int i = 0; i < parts.length; i++) {
            String error = axisError(i, parts[i]);
            if (error != null) return "X / Y / Z: " + error;
        }
        String dim = dimension.trim();
        if (!dim.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
            return "Dimension: like minecraft:overworld";
        Integer argb = HexText.parseArgb(color);
        if (argb == null) return "Color: 8 hex digits, like 6633CCFF";

        draft.name = name.isBlank() ? "Waypoint" : name.trim();
        draft.x = Integer.parseInt(parts[0]);
        draft.y = Integer.parseInt(parts[1]);
        draft.z = Integer.parseInt(parts[2]);
        draft.dimension = dim;
        draft.group = group.trim();
        draft.description = description.trim();
        draft.color = argb;
        return null;
    }
}
