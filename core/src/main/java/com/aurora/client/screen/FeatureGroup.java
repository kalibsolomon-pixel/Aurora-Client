package com.aurora.client.screen;

/** Sidebar order and search vocabulary. Flat lists always follow the player's saved order. */
public enum FeatureGroup {
    VIEW("View"),
    COMBAT("Combat"),
    HUD("HUD"),
    MAPS("Maps"),
    ITEMS("Items"),
    TOOLS("Tools");

    public final String label;

    FeatureGroup(String label) { this.label = label; }

    public static FeatureGroup of(String id) {
        return switch (id) {
            case "zoom", "crosshair", "full_bright", "free_look", "block_overlay", "no_fog",
                    "pack_tweaks", "particles", "animations" -> VIEW;
            case "player_health", "hitbox", "better_hitreg", "hit_color", "reach_display", "totem_pop", "pulsar" -> COMBAT;
            case "keystrokes", "armor_hud", "cps", "inventory_hud", "scoreboard", "vanilla_hud",
                    "ping", "info_module", "saturation_bar", "potion_hud", "alerts" -> HUD;
            case "minimap", "world_map", "waypoints" -> MAPS;
            case "glint_color", "container_preview", "item_physics", "item_scale", "held_item_seams" -> ITEMS;
            default -> TOOLS;
        };
    }
}
