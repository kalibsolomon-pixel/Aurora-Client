package com.aurora.client.screen;

import java.util.HashMap;
import java.util.Map;

/**
 * Material Icons Rounded displayed under each feature tile's title text.
 *
 * <p>All icons are pulled from the Material Icons Rounded Font
 * registered under 'aurora:material_symbols'.
 */
public final class FeatureIcons {

    private static final Map<String, String> ICONS = new HashMap<>();

    static {
        // ============ MODULES TAB ============
        ICONS.put("theme",                 "\uE40A"); // palette
        ICONS.put("zoom",                  "\uE8FF"); // zoom_in
        ICONS.put("full_bright",           "\uE430"); // wb_sunny (brightness)
        ICONS.put("visual_effects",                "\uF15C"); // cloud
        ICONS.put("overlays",           "\uE87B"); // extension (puzzle)
        ICONS.put("player_health",         "\uE87D"); // favorite (heart)
        ICONS.put("free_look",             "\uE8F4"); // visibility (eye)
        ICONS.put("saturation_bar",        "\uEAAC"); // cookie
        ICONS.put("tab_ping",              "\uE3E7"); // flash_on
        ICONS.put("block_overlay",         "\uF720"); // deployed_code
        ICONS.put("toggle_sprint_sneak",   "\uE566"); // directions_run
        ICONS.put("alerts",                "\uE002"); // warning
        ICONS.put("crosshair",             "\uE55C"); // gps_fixed (target)
        ICONS.put("hitbox",                "\uE3C2"); // crop_free (box outline)
        ICONS.put("hit_color",             "\uE3B8"); // colorize (dropper)
        ICONS.put("glint_color",           "\uE65F"); // auto_awesome (sparkles — the enchant shimmer)
        ICONS.put("better_hitreg",         "\uF889"); // swords — crossed blades, melee PvP
        ICONS.put("info_module",           "\uE88E"); // info
        ICONS.put("cps",                   "\uE323"); // mouse
        ICONS.put("armor_hud",             "\uF014"); // gpp_maybe (shield / alert)
        ICONS.put("inventory_hud",         "\uF19C"); // backpack
        ICONS.put("scoreboard",            "\uEBD0"); // scoreboard (Material Symbols Rounded)
        ICONS.put("vanilla_hud",           "\uE66B"); // space_dashboard
        ICONS.put("reach_display",         "\uE41C"); // straighten (ruler)
        ICONS.put("potion_hud",            "\uE3F3"); // healing
        ICONS.put("ping",                  "\uEF06"); // android_cell_4_bar (signal)
        ICONS.put("totem_pop",             "\uE800"); // exposure_plus_1 (pop counter)
        ICONS.put("waypoints",             "\uE0C8"); // location_on (pin)
        ICONS.put("container_preview",     "\uE1A1"); // inventory_2 (shulker preview)
        ICONS.put("item_physics",          "\uE574"); // category (shapes physics)
        ICONS.put("particles",             "\uE819"); // sunny_snowing (particles)
        ICONS.put("item_scale",            "\uE85B"); // aspect_ratio
        ICONS.put("held_item_seams",       "\uE421"); // texture — the texture-bleed artifact this fixes
        ICONS.put("animations",            "\uE038"); // animation
        ICONS.put("keystrokes",            "\uE312"); // keyboard
        ICONS.put("minimap",               "\uE2C5"); // file_map
        ICONS.put("pulsar", "\uE26B"); // insights
        ICONS.put("world_map",             "\uF3CA"); // map_search
        ICONS.put("resourcepack_browser",  "\uE8B0"); // browse_gallery (grid of tiles)
        ICONS.put("chat",                  "\uE0C9"); // chat
        ICONS.put("media_controls",        "\uE405"); // music_note
        ICONS.put("memory",                "\uE042"); // replay

        // ============ SETTINGS TAB ============
        ICONS.put("custom_title",          "\uE264"); // title
        // Display Settings ("miscellaneous") split into these on 2026-11-23.
        ICONS.put("decoupled_input",       "\uE323"); // mouse
        ICONS.put("tab_list",              "\uE241"); // format_list_bulleted
        ICONS.put("nametags",              "\uE893"); // label
        ICONS.put("text_editing",          "\uE312"); // keyboard
        ICONS.put("sound_volumes",         "\uE050"); // volume_up
        ICONS.put("streamer_mode",         "\uE8F5"); // visibility_off
        ICONS.put("server_list",           "\uE8D5"); // swap_vert
        ICONS.put("gradient_dither",       "\uE3E9"); // gradient
        ICONS.put("smooth_fog",            "\uE818"); // foggy

        // Dropdown chevrons (EnumSetting). The bundled font carries every
        // Material Symbols Rounded icon (2026-11-12), so any codepoint works.
        ICONS.put("_dropdown_expand_more", "\uE5CF"); // expand_more (chevron down)
        ICONS.put("_dropdown_expand_less", "\uE5CE"); // expand_less (chevron up)

        // Compact icon actions (Phase C-4) — the IconAction primitive's
        // glyph vocabulary. The GLYPH IS PRESENTATION ONLY; accessible meaning
        // lives on each SemanticAction's textual label.
        ICONS.put("_action_add",   "\uE147"); // add (plus)
        ICONS.put("_action_close", "\uE5CD"); // close (x)
        // "Goes to another screen" — the navigation action's face (the
        // owner's "[->" symbol), replacing the old default "Preview" text.
        ICONS.put("_action_navigate", "\uE5C8"); // arrow_forward
    }

    private FeatureIcons() {}

    /** Returns the icon glyph for the given feature id, or "" if none. */
    public static String get(String id) {
        String v = ICONS.get(id);
        return v == null ? "" : v;
    }

    /** Returns all unique characters used as icons to pre-rasterize them in the atlas. */
    public static java.util.Set<Character> getIconCodepoints() {
        java.util.Set<Character> chars = new java.util.HashSet<>();
        for (String s : ICONS.values()) {
            if (s != null && !s.isEmpty()) {
                chars.add(s.charAt(0));
            }
        }
        return chars;
    }
}
