package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Updates one world's markers and destination together. The caller saves once per change. */
public final class WaypointStore {
    private WaypointStore() {}

    public static List<Waypoint> list(AuroraConfig cfg, String scope, boolean create) {
        if (scope == null) return null;
        if (cfg.waypointsByWorld == null) {
            if (!create) return null;
            cfg.waypointsByWorld = new HashMap<>();
        }
        return create ? cfg.waypointsByWorld.computeIfAbsent(scope, key -> new ArrayList<>())
                : cfg.waypointsByWorld.get(scope);
    }

    /** Normalize a freshly loaded scope once. The first occurrence of a duplicate id keeps its target. */
    public static boolean repair(AuroraConfig cfg, String scope, List<Waypoint> list) {
        var ids = new HashSet<String>();
        boolean changed = list.removeIf(Objects::isNull);
        for (Waypoint w : list) {
            if (w.id == null || w.id.isBlank() || !ids.add(w.id)) {
                w.id = java.util.UUID.randomUUID().toString(); ids.add(w.id); changed = true;
            }
            if (w.dimension == null) { w.dimension = "minecraft:overworld"; changed = true; }
            if (w.name == null) { w.name = "Waypoint"; changed = true; }
            if (w.group == null) { w.group = ""; changed = true; }
            if (w.description == null) { w.description = ""; changed = true; }
            if (w.label == null) { w.label = WaypointLabel.DEFAULT; changed = true; }
            if (w.icon == null) { w.icon = ""; changed = true; }
            if (w.blocks != null && w.blocks.offsets().isEmpty()) { w.blocks = null; changed = true; }
            if (w.marker == null) { w.marker = AuroraConfig.WaypointMarker.DIAMOND; changed = true; }
        }
        if (cfg.waypointNavigationByWorld != null) {
            String destination = cfg.waypointNavigationByWorld.get(scope);
            if (destination != null && !ids.contains(destination)) changed |= navigate(cfg, scope, null);
        }
        return changed;
    }

    public static boolean navigate(AuroraConfig cfg, String scope, Waypoint target) {
        if (scope == null) return false;
        if (target == null) {
            return cfg.waypointNavigationByWorld != null && cfg.waypointNavigationByWorld.remove(scope) != null;
        }
        if (cfg.waypointNavigationByWorld == null) cfg.waypointNavigationByWorld = new HashMap<>();
        return !Objects.equals(target.id, cfg.waypointNavigationByWorld.put(scope, target.id));
    }

    /** Apply a validated draft to the same live row. A removed or replaced row cannot be revived. */
    public static boolean edit(AuroraConfig cfg, String scope, Waypoint original, Waypoint draft,
                               boolean toggleNavigation) {
        var points = list(cfg, scope, false);
        if (points == null || !points.contains(original)) return false;
        original.name = draft.name;
        original.x = draft.x;
        original.y = draft.y;
        original.z = draft.z;
        original.dimension = draft.dimension;
        original.group = draft.group;
        original.description = draft.description;
        original.color = draft.color;
        original.visible = draft.visible;
        original.marker = draft.marker;
        original.icon = draft.icon;
        original.label = draft.label;
        original.display = draft.display;
        original.blocks = draft.blocks;
        if (toggleNavigation) {
            boolean tracked = cfg.waypointNavigationByWorld != null
                    && original.id.equals(cfg.waypointNavigationByWorld.get(scope));
            navigate(cfg, scope, tracked ? null : original);
        }
        return true;
    }

    public static boolean remove(AuroraConfig cfg, String scope, Waypoint target) {
        var points = list(cfg, scope, false);
        if (points == null || target == null) return false;
        if (!points.removeIf(w -> w == target || (w != null && w.id != null && w.id.equals(target.id)))) return false;
        if (cfg.waypointNavigationByWorld != null) cfg.waypointNavigationByWorld.remove(scope, target.id);
        return true;
    }

    public static void recordDeath(AuroraConfig cfg, String scope, Waypoint latest) {
        var points = list(cfg, scope, true);
        if (points == null) return;
        int keep = cfg.deathWaypointReplacesPrevious ? 0 : Math.max(1, cfg.deathWaypointMaxCount) - 1;
        if (keep == 0) {
            points.removeIf(w -> w != null && w.death);
        } else {
            var deaths = new ArrayList<Waypoint>();
            for (var w : points) if (w != null && w.death) deaths.add(w);
            if (deaths.size() > keep) {
                // Stable sort only the death markers. At equal times, retire earlier entries first.
                deaths.sort(Comparator.comparingLong(w -> w.createdAtMs));
                var retired = new HashSet<>(deaths.subList(0, deaths.size() - keep));
                points.removeIf(retired::contains);
            }
        }
        latest.death = true;
        points.add(latest);
        if (cfg.waypointNavigationByWorld != null) {
            String target = cfg.waypointNavigationByWorld.get(scope);
            if (target != null && points.stream().noneMatch(w -> w != null && target.equals(w.id))) {
                cfg.waypointNavigationByWorld.remove(scope);
            }
        }
    }
}
