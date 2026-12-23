package com.aurora.client.config;

import java.util.List;
import java.util.function.ObjIntConsumer;
import java.util.function.ToIntFunction;

/** Aurora's keyboard mappings in Controls order. The same field supplies live and factory values. */
public final class KeybindCatalog {
    private KeybindCatalog() {}

    public record Binding(String translationKey, String field, ToIntFunction<AuroraConfig> read,
                          ObjIntConsumer<AuroraConfig> write) {}

    public static final List<Binding> ALL = List.of(
            new Binding("key.aurora.pulsar", "pulsarKey", c -> c.pulsarKey, (c, v) -> c.pulsarKey = v),
            new Binding("key.aurora.zoom", "zoomKey", c -> c.zoomKey, (c, v) -> c.zoomKey = v),
            new Binding("key.aurora.free_look", "freeLookKey", c -> c.freeLookKey, (c, v) -> c.freeLookKey = v),
            new Binding("key.aurora.toggle_sprint", "toggleSprintKey", c -> c.toggleSprintKey, (c, v) -> c.toggleSprintKey = v),
            new Binding("key.aurora.toggle_sneak", "toggleSneakKey", c -> c.toggleSneakKey, (c, v) -> c.toggleSneakKey = v),
            new Binding("key.aurora.hud_editor", "hudEditorKey", c -> c.hudEditorKey, (c, v) -> c.hudEditorKey = v),
            new Binding("key.aurora.hitbox_toggle", "hitboxToggleKey", c -> c.hitboxToggleKey, (c, v) -> c.hitboxToggleKey = v),
            new Binding("key.aurora.totem_reset", "totemResetKey", c -> c.totemResetKey, (c, v) -> c.totemResetKey = v),
            new Binding("key.aurora.waypoint_drop", "waypointDropKey", c -> c.waypointDropKey, (c, v) -> c.waypointDropKey = v),
            new Binding("key.aurora.waypoint_manager", "waypointManagerKey", c -> c.waypointManagerKey, (c, v) -> c.waypointManagerKey = v),
            new Binding("key.aurora.world_map", "worldMapKey", c -> c.worldMapKey, (c, v) -> c.worldMapKey = v),
            new Binding("key.aurora.info", "infoKey", c -> c.infoKey, (c, v) -> c.infoKey = v),
            new Binding("key.aurora.minimap_toggle", "minimapToggleKey", c -> c.minimapToggleKey, (c, v) -> c.minimapToggleKey = v),
            new Binding("key.aurora.blur_test", "blurTestKey", c -> c.blurTestKey, (c, v) -> c.blurTestKey = v),
            new Binding("key.aurora.chat_peek", "chatPeekKey", c -> c.chatPeekKey, (c, v) -> c.chatPeekKey = v),
            new Binding("key.aurora.media_play_pause", "mediaPlayPauseKey", c -> c.mediaPlayPauseKey, (c, v) -> c.mediaPlayPauseKey = v),
            new Binding("key.aurora.media_next", "mediaNextKey", c -> c.mediaNextKey, (c, v) -> c.mediaNextKey = v),
            new Binding("key.aurora.media_prev", "mediaPrevKey", c -> c.mediaPrevKey, (c, v) -> c.mediaPrevKey = v),
            new Binding("key.aurora.media_vol_up", "mediaVolUpKey", c -> c.mediaVolUpKey, (c, v) -> c.mediaVolUpKey = v),
            new Binding("key.aurora.media_vol_down", "mediaVolDownKey", c -> c.mediaVolDownKey, (c, v) -> c.mediaVolDownKey = v),
            new Binding("key.aurora.memory_clip", "memoryClipKey", c -> c.memoryClipKey, (c, v) -> c.memoryClipKey = v),
            new Binding("key.aurora.memory_record", "memoryRecordKey", c -> c.memoryRecordKey, (c, v) -> c.memoryRecordKey = v),
            new Binding("key.aurora.memory_pause", "memoryPauseKey", c -> c.memoryPauseKey, (c, v) -> c.memoryPauseKey = v),
            new Binding("key.aurora.memory_marker", "memoryMarkerKey", c -> c.memoryMarkerKey, (c, v) -> c.memoryMarkerKey = v));

    /**
     * Whether the feature owning {@code translationKey} is currently enabled.
     * Disabled features' keybinds stay visible in Controls but are omitted from
     * live combo resolution so their modifiers (e.g. Media Controls' Ctrl combos)
     * do not defer Sprint or Sneak while the feature is off.
     */
    public static java.util.function.Predicate<AuroraConfig> activePredicate(String translationKey) {
        if (translationKey == null) return cfg -> true;
        return switch (translationKey) {
            case "key.aurora.pulsar" -> cfg -> cfg.pulsarEnabled;
            case "key.aurora.zoom" -> cfg -> cfg.zoomEnabled;
            case "key.aurora.free_look" -> cfg -> cfg.freeLookEnabled;
            case "key.aurora.toggle_sprint", "key.aurora.toggle_sneak" -> cfg -> cfg.toggleSprintSneakEnabled;
            case "key.aurora.hitbox_toggle" -> cfg -> true;
            case "key.aurora.totem_reset" -> cfg -> cfg.totemPopEnabled || cfg.nametagTotemPopsEnabled;
            case "key.aurora.waypoint_drop", "key.aurora.waypoint_manager" -> cfg -> cfg.waypointsEnabled;
            case "key.aurora.world_map" -> cfg -> cfg.worldMapEnabled;
            case "key.aurora.minimap_toggle" -> cfg -> true;
            case "key.aurora.chat_peek" -> cfg -> cfg.chatEnabled && cfg.chatPeekEnabled;
            case "key.aurora.media_play_pause", "key.aurora.media_next", "key.aurora.media_prev",
                 "key.aurora.media_vol_up", "key.aurora.media_vol_down" -> cfg -> cfg.mediaControlsEnabled;
            case "key.aurora.memory_clip", "key.aurora.memory_record",
                 "key.aurora.memory_pause", "key.aurora.memory_marker" -> cfg -> cfg.memoryEnabled;
            default -> cfg -> true;
        };
    }

    public static boolean isActive(String translationKey, AuroraConfig cfg) {
        if (translationKey == null || cfg == null) return true;
        return switch (translationKey) {
            case "key.aurora.pulsar" -> cfg.pulsarEnabled;
            case "key.aurora.zoom" -> cfg.zoomEnabled;
            case "key.aurora.free_look" -> cfg.freeLookEnabled;
            case "key.aurora.toggle_sprint", "key.aurora.toggle_sneak" -> cfg.toggleSprintSneakEnabled;
            case "key.aurora.hitbox_toggle" -> true; // toggles hitboxEnabled on/off
            case "key.aurora.totem_reset" -> cfg.totemPopEnabled || cfg.nametagTotemPopsEnabled;
            case "key.aurora.waypoint_drop", "key.aurora.waypoint_manager" -> cfg.waypointsEnabled;
            case "key.aurora.world_map" -> cfg.worldMapEnabled;
            case "key.aurora.minimap_toggle" -> true; // toggles minimapEnabled on/off
            case "key.aurora.chat_peek" -> cfg.chatEnabled && cfg.chatPeekEnabled;
            case "key.aurora.media_play_pause", "key.aurora.media_next", "key.aurora.media_prev",
                 "key.aurora.media_vol_up", "key.aurora.media_vol_down" -> cfg.mediaControlsEnabled;
            case "key.aurora.memory_clip", "key.aurora.memory_record",
                 "key.aurora.memory_pause", "key.aurora.memory_marker" -> cfg.memoryEnabled;
            default -> true;
        };
    }
}
