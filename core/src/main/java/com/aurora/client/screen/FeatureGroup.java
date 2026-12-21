package com.aurora.client.screen;

/** Sidebar order and search vocabulary. Flat lists always follow the player's saved order. */
public enum FeatureGroup {
    VIEW("View & Motion"),
    WORLD("World"),
    COMBAT("Combat"),
    HUD("HUD"),
    TRACKERS("Trackers"),
    MAPS("Maps"),
    ITEMS("Items"),
    MEDIA("Chat & Media");

    public final String label;

    FeatureGroup(String label) { this.label = label; }

    public static FeatureGroup of(String id) {
        return switch (id) {
            case "zoom", "free_look", "toggle_sprint_sneak", "animations" -> VIEW;
            case "full_bright", "visual_effects", "overlays", "block_overlay", "particles", "nametags" -> WORLD;
            case "crosshair", "player_health", "hitbox", "better_hitreg", "hit_color", "pulsar" -> COMBAT;
            case "armor_hud", "inventory_hud", "scoreboard", "vanilla_hud", "saturation_bar",
                    "potion_hud", "alerts" -> HUD;
            case "keystrokes", "cps", "ping", "info_module", "reach_display", "totem_pop" -> TRACKERS;
            case "minimap", "world_map", "waypoints" -> MAPS;
            case "glint_color", "container_preview", "item_physics", "item_scale", "held_item_seams" -> ITEMS;
            default -> MEDIA;
        };
    }
}
