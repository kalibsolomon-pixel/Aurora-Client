package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import java.util.ArrayList;
import java.util.List;

/** A folder name is shared by visibility settings, while membership belongs to each world. */
public final class WaypointFolders {
    private WaypointFolders() {}

    public record Counts(int here, int total) {}

    public static Counts count(AuroraConfig config, String scope, String name) {
        int here = 0, total = 0;
        if (config.waypointsByWorld != null) {
            for (var entry : config.waypointsByWorld.entrySet()) {
                if (entry.getValue() == null) continue;
                for (var point : entry.getValue()) {
                    if (point == null || !name.equals(point.group)) continue;
                    total++;
                    if (entry.getKey().equals(scope)) here++;
                }
            }
        }
        return new Counts(here, total);
    }

    /** No merges. Check the confirmed membership count and all visibility conflicts before writing. */
    public static String rename(AuroraConfig config, String scope, String from, String to,
                                boolean allWorlds, Counts expected) {
        if (scope == null || from == null || from.isBlank()) return "Select a folder in a world.";
        to = to.strip();
        if (to.isEmpty() || to.equals(from) || to.length() > WaypointForm.NAME_LIMIT)
            return "Choose a different, non-empty name.";
        var hidden = config.waypointHiddenGroups;
        if (hidden != null && hidden.contains(to)) return "That name belongs to a hidden folder.";
        if (!count(config, scope, from).equals(expected)) return "Folder changed. Reopen Rename.";
        List<Waypoint> affected = new ArrayList<>();
        if (config.waypointsByWorld != null) {
            for (var entry : config.waypointsByWorld.entrySet()) {
                if (entry.getValue() == null) continue;
                for (var point : entry.getValue()) {
                    if (point == null) continue;
                    if (to.equals(point.group)) return "That folder name is already in use.";
                    if (from.equals(point.group) && (allWorlds || scope.equals(entry.getKey()))) affected.add(point);
                }
            }
        }
        if (affected.isEmpty()) return "No waypoints in this scope.";
        for (Waypoint point : affected) point.group = to;
        if (hidden != null && hidden.contains(from)) {
            hidden.add(to);
            if (affected.size() == expected.total()) hidden.remove(from);
        }
        return null;
    }
}
