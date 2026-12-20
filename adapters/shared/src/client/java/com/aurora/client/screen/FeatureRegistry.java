package com.aurora.client.screen;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AnimationPreset;
import com.aurora.client.config.PackTweaksSettings;
import com.aurora.client.feature.FeatureCatalog;
import com.aurora.client.media.MediaPlayback;
import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.screen.setting.*;
import com.aurora.client.theme.ThemeMode;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Registry of feature metadata. Features are split into two tabs:
 * <ul>
 *   <li><b>Modules</b> - Aurora's gameplay/visual features (the grid)</li>
 *   <li><b>Settings</b> - global client settings: title screen, fonts,
 *       theme, input, tab list, nametags, sound, Streamer Mode and the
 *       server list. The tab draws them as {@link #settingsPages() pages}
 *       behind sub-tabs ({@link SettingsPages}) rather than one entry per
 *       feature.</li>
 * </ul>
 */
public final class FeatureRegistry {

    private static final List<FeatureMetadata> MODULES = new ArrayList<>();
    private static final List<FeatureMetadata> SETTINGS = new ArrayList<>();
    private static boolean initialized = false;

    /**
     * Background options for modules with no vanilla texture behind them.
     * VANILLA is offered only where a vanilla resource actually backs the
     * module (Armor HUD's hotbar strip, Potion HUD's status-effect slots);
     * the config loader folds a persisted VANILLA elsewhere onto SOLID
     * ({@code HudBackgroundPolicy}).
     */
    private static final AuroraConfig.HudBackground[] FLAT_BACKGROUNDS = {
            AuroraConfig.HudBackground.NONE, AuroraConfig.HudBackground.SOLID };

    private FeatureRegistry() {}

    /** Prepare the shared rows during resource loading, while the client is still on its loading screen. */
    public static void prepareMenus() {
        if (initialized) return;
        try {
            init();
        } catch (RuntimeException | LinkageError failure) {
            // An optional integration may not be ready yet. Retry normally on first use.
            MODULES.clear();
            SETTINGS.clear();
            SettingsPages.clear();
            initialized = false;
            com.aurora.client.AuroraClient.LOGGER.warn("Deferring Aurora menu setup until first use", failure);
        }
    }

    public static List<FeatureMetadata> modules() {
        if (!initialized) init();
        return MODULES;
    }

    /** The Settings-tab catalog features, in catalog order. The tab itself draws {@link #settingsPages()}. */
    public static List<FeatureMetadata> settings() {
        if (!initialized) init();
        return SETTINGS;
    }

    /** The Settings tab's pages, in sub-tab order ({@link SettingsPages}). */
    public static List<SettingsPages.Page> settingsPages() {
        if (!initialized) init();
        return SettingsPages.pages();
    }

    static ButtonSetting mappingAction(String label, String description,
            java.util.function.Consumer<net.minecraft.client.gui.screens.Screen> action) {
        // Navigation actions wear the arrow glyph (owner ruling 2026-10-30).
        return ButtonSetting.semantic(label, () ->
                action.accept(com.aurora.client.adapter.NativeUi.screen(net.minecraft.client.Minecraft.getInstance()))).description(description);
    }

    private static FeatureMetadata find(String id) {
        return modules().stream().filter(meta -> meta.id.equals(id)).findFirst().orElseThrow();
    }

    private static void init() {
        initialized = true;
        AuroraConfig cfg = AuroraConfig.get();
        AuroraConfig defaults = AuroraConfig.defaults();
        var defaultTheme = com.aurora.client.theme.ThemeResolver.resolve(defaults.themeOrDefault(), defaults.themeEnabled);

        // ============ MODULES TAB ============
        addWithSettings("pulsar",
                "Local combat analytics, recoverable recordings and offline reports. Capture observes vanilla play without changing attacks or network traffic.",
                () -> cfg.pulsarEnabled, v -> cfg.pulsarEnabled = v,
                // The card opens the dashboard itself (FeatureDetailScreen.destination); these rows
                // stay for search, profiles and reset, and a search hit opens their Settings section.
                List.of(new KeybindSetting("Dashboard key", () -> cfg.pulsarKey, v -> cfg.pulsarKey = v).resetDefault(() -> defaults.pulsarKey).keyId("key.aurora.pulsar")
                                .description("Opens the Pulsar combat analytics dashboard. Press ESC or Backspace while rebinding to clear it."),
                        new BooleanSetting("Automatic capture", () -> cfg.pulsarSettings.tracking, v -> cfg.pulsarSettings.tracking = v).resetDefault(() -> defaults.pulsarSettings.tracking)
                                .description("Automatically tracks PvP fights while Pulsar is enabled without needing manual start/stop."),
                        new BooleanSetting("Record finished fights", () -> cfg.pulsarSettings.recording, v -> cfg.pulsarSettings.recording = v).resetDefault(() -> defaults.pulsarSettings.recording)
                                .description("Saves completed combat sessions to local Pulsar history so you can review and export reports later."),
                        new BooleanSetting("Offer to save fights in Memory", () -> cfg.pulsarSettings.memoryPrompt, v -> cfg.pulsarSettings.memoryPrompt = v).resetDefault(() -> defaults.pulsarSettings.memoryPrompt)
                                .description("After a fight against a player or a manual session, asks in chat whether to save it as a Memory clip. Needs Memory to be on."),
                        new BooleanSetting("Anonymize reports", () -> cfg.pulsarSettings.anonymizeExports, v -> cfg.pulsarSettings.anonymizeExports = v).resetDefault(() -> defaults.pulsarSettings.anonymizeExports)
                                .description("Replaces player names with generic labels when exporting offline HTML reports.")));


        addWithSettings("world_map",
                "A full-screen, pannable world map of your explored terrain. Chunks you visit are captured in the background and stitched into persistent region tiles on disk, so the map survives restarts and grows as you explore.",
                () -> cfg.worldMapEnabled, v -> cfg.worldMapEnabled = v,
                List.of(
                        new SectionHeaderSetting("Navigation & Appearance"),
                        mappingAction("Open World Map", "Shift-click a waypoint to navigate. Press D to center it or P to follow yourself.", screen ->
                                com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), new com.aurora.client.worldmap.screen.WorldMapScreen()))
                                .disabled(() -> net.minecraft.client.Minecraft.getInstance().level == null || !cfg.worldMapEnabled),
                        new BooleanSetting("Waypoint Names", () -> cfg.worldMapShowWaypointNames,
                                v -> cfg.worldMapShowWaypointNames = v).resetDefault("worldMapShowWaypointNames", () -> defaults.worldMapShowWaypointNames)
                                .description("Displays waypoint name labels next to markers on the fullscreen world map."),
                        new SectionHeaderSetting("Capture & Caching"),
                        new KeybindSetting("Open Key",
                                () -> cfg.worldMapKey, v -> cfg.worldMapKey = v).resetDefault(() -> defaults.worldMapKey).keyId("key.aurora.world_map")
                                .description("The key that opens the fullscreen world map. Drag to pan, scroll to zoom, and use the dimension button to browse other dimensions' saved terrain. Press ESC or Backspace while rebinding to clear it."),
                        SliderSetting.ofInt("Capture Budget",
                                () -> cfg.worldMapCaptureBudget, v -> cfg.worldMapCaptureBudget = v, 1, 8).resetDefault(() -> defaults.worldMapCaptureBudget)
                                .description("Maximum changed or newly observed chunks captured per tick. Both maps share this work; default 2. World access stays on the client thread."),
                        SliderSetting.ofInt("Region Cache",
                                () -> cfg.worldMapCacheRegions, v -> cfg.worldMapCacheRegions = v, 8, 192, 8).resetDefault(() -> defaults.worldMapCacheRegions)
                                .description("Full-detail tiles per active dimension, approximately 1 MiB CPU plus up to 1 MiB GPU each. Applied when a context opens. Far zoom uses bounded 64x64 overview tiles."),
                        new SectionHeaderSetting("Related Settings & Data"),
                        mappingAction("Minimap Settings", "Shape, zoom, position and overlays.", screen ->
                                com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), new FeatureDetailScreen(screen, find("minimap")))),
                        mappingAction("Waypoint Settings", "Visibility, in-world markers and automatic death locations.", screen ->
                                com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), new FeatureDetailScreen(screen, find("waypoints")))),
                        mappingAction("Legacy Data Import", "Explicit copy from legacy display-name storage; originals are preserved.", screen ->
                                com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), new MappingDataScreen(screen)))
                ));

        addWithSettings("zoom",
                "Optical-style zoom bound to a key. Hold it to narrow your field of view and magnify whatever you're looking at — useful for spotting distant players, reading far-off signs, or lining up ranged shots without a spyglass.",
                () -> cfg.zoomEnabled, v -> cfg.zoomEnabled = v,
                List.of(
                        new KeybindSetting("Hold Key",
                                () -> cfg.zoomKey, v -> cfg.zoomKey = v).resetDefault(() -> defaults.zoomKey).keyId("key.aurora.zoom")
                                .description("Hold to zoom in. Release to return to your normal view. Press Esc or Backspace while rebinding to clear the key."),
                        SliderSetting.of("Zoom Level",
                                () -> cfg.zoomLevel, v -> cfg.zoomLevel = v, 1.5, 25.0, 0.5).resetDefault(() -> defaults.zoomLevel)
                                .inspectorHint("Starting magnification", "Initial zoom")
                                .description("Sets the starting magnification. Scroll while holding Zoom to adjust it until you release the key. Mouse movement slows as you zoom in. Your saved sensitivity stays the same."),
                        SliderSetting.of("Smoothness",
                                () -> cfg.zoomSmoothness, v -> cfg.zoomSmoothness = v, 0.0, 2.0, 0.1).resetDefault(() -> defaults.zoomSmoothness)
                                .inspectorHint("Higher values slow the transition", "Easing time")
                                .description("Controls how long it takes to zoom in and out. Lower values switch views faster. Higher values ease into the new view more gradually.")
                ));

        addWithSettings("full_bright",
                "Overrides Minecraft's gamma so dark areas become fully visible. Caves, the underwater, and night-time terrain light up as if you had permanent Night Vision — without the screen-edge pulsing of the real potion effect.",
                () -> cfg.fullBright, v -> cfg.fullBright = v,
                List.of(
                        SliderSetting.ofInt("Brightness %",
                                () -> cfg.fullBrightGamma,
                                v -> cfg.fullBrightGamma = v, 100, 1500, 50).resetDefault(() -> defaults.fullBrightGamma)
                                .description("How aggressively darkness is lifted. 100% is vanilla 'Bright'; higher values flatten shadows further until even unlit caves are clearly readable. Very high values wash out the world's contrast — most players prefer 500-1000%.")
                ));

        addWithSettings("no_fog",
                "Pushes back the distance fog that normally hides far terrain. You see further across oceans and open landscapes, but the game has to render more of the world each frame — so higher settings cost FPS.",
                () -> cfg.noFogEnabled, v -> cfg.noFogEnabled = v,
                List.of(
                        SliderSetting.of("Distance Multiplier",
                                () -> cfg.fogDistanceMultiplier,
                                v -> cfg.fogDistanceMultiplier = v, 1.0, 20.0, 1.0).resetDefault(() -> defaults.fogDistanceMultiplier)
                                .description("Multiplies how far the fog starts. 1x is vanilla; higher values progressively clear the haze for a longer view distance. The visible range is still capped by your Render Distance, so increases beyond that point only reduce fog density, not draw distance.")
                ),
                List.of("noFog", "fogDistanceMultiplier"));

        // ---- Pack Tweaks ----
        addWithSettings("pack_tweaks",
                "Quality-of-life visual tweaks — totem particle size, shield rendering, fluid clarity, motion blur, colour saturation, local time and weather, custom skies, fire overlay, and hurt camera.",
                () -> PackTweaksSettings.isEnabled(cfg),
                v -> PackTweaksSettings.setEnabled(cfg, v),
                java.util.Arrays.asList(
                        new SectionHeaderSetting("Post-Processing"),
                        SliderSetting.of("Motion Blur",
                                () -> cfg.motionBlurStrength,
                                v -> cfg.motionBlurStrength = v, 0.0, 0.85, 0.05).resetDefault(() -> defaults.motionBlurStrength)
                                .valueFormatter(v -> v <= 0.001 ? "Off" : Math.round(v * 100.0) + "%")
                                .description("Frame-rate-independent motion blur applied to the world only — HUD and menus stay sharp. 0% turns it off with zero shader cost."),
                        new BooleanSetting("Directional Blur", () -> cfg.motionBlurDirectional, v -> cfg.motionBlurDirectional = v)
                                .resetDefault(() -> defaults.motionBlurDirectional)
                                .visibleWhen(() -> cfg.motionBlurStrength > .001)
                                .description("Blur along camera turns using the current frame. Stops immediately when you stop turning, without trails from previous frames."),
                        SliderSetting.of("Colour Saturation",
                                () -> cfg.colorSaturation,
                                v -> cfg.colorSaturation = v, 0.0, 2.0, 0.1).resetDefault(() -> defaults.colorSaturation).percent()
                                .description("Adjusts world colour vibrance from 0% (grayscale) through 100% (vanilla) up to 200% (vivid). Leaves HUD and menus untouched."),

                        new SectionHeaderSetting("Local Time & Weather"),
                        new BooleanSetting("Override Local Time",
                                () -> cfg.localTimeEnabled,
                                v -> cfg.localTimeEnabled = v).resetDefault("localTimeEnabled", () -> defaults.localTimeEnabled)
                                .description("Locks your client-side sky and lighting to a fixed time of day without affecting servers. Off in a fresh install."),
                        SliderSetting.ofInt("Time of Day (ticks)",
                                () -> cfg.localTimeTicks,
                                v -> cfg.localTimeTicks = v, 0, 23500, 500).resetDefault(() -> defaults.localTimeTicks)
                                .valueFormatter(v -> {
                                    int t = v.intValue();
                                    if (t == 0) return "0 (Sunrise)";
                                    if (t == 6000) return "6000 (Noon)";
                                    if (t == 12000) return "12000 (Sunset)";
                                    if (t == 18000) return "18000 (Midnight)";
                                    return t + " ticks";
                                })
                                .disabled(() -> !cfg.localTimeEnabled)
                                .description("0 = Sunrise, 6000 = Noon, 12000 = Sunset, 18000 = Midnight."),
                        new BooleanSetting("Override Local Weather",
                                () -> cfg.localWeatherEnabled,
                                v -> cfg.localWeatherEnabled = v).resetDefault("localWeatherEnabled", () -> defaults.localWeatherEnabled)
                                .description("Overrides rendered rain and thunder locally on your client. Off in a fresh install."),
                        new EnumSetting<>("Local Weather",
                                AuroraConfig.LocalWeather.class,
                                () -> cfg.localWeatherMode,
                                v -> cfg.localWeatherMode = v).resetDefault(() -> defaults.localWeatherMode)
                                .valueDescriptions(w -> switch (w) {
                                    case CLEAR -> "Clear skies with no rain or thunder.";
                                    case RAIN -> "Steady rainfall locally on your screen.";
                                    case THUNDER -> "Storm clouds and thunder locally on your screen.";
                                })
                                .disabled(() -> !cfg.localWeatherEnabled),

                        new SectionHeaderSetting("Custom Skies"),
                        new EnumSetting<>("Sky Style",
                                AuroraConfig.CustomSkyMode.class,
                                () -> cfg.customSkyMode,
                                v -> cfg.customSkyMode = v).resetDefault(() -> defaults.customSkyMode)
                                .valueDescriptions(m -> switch (m) {
                                    case VANILLA -> "Vanilla sky dome and horizon colors.";
                                    case CLEAR_DAY -> "Clean azure daytime sky dome.";
                                    case SUNSET -> "Warm amber-coral sunset sky with horizon glow.";
                                    case AURORA_NIGHT -> "Deep indigo night sky with subtle cyan horizon glow and boosted stars.";
                                    case CUSTOM_COLOR -> "Uses the Custom Sky Color selected below.";
                                }),
                        new ColorSetting("Custom Sky Color",
                                () -> cfg.customSkyColor,
                                v -> cfg.customSkyColor = v).resetDefault(() -> defaults.customSkyColor)
                                .disabled(() -> cfg.customSkyMode != AuroraConfig.CustomSkyMode.CUSTOM_COLOR)
                                .description("The solid sky dome color used when Sky Style is set to Custom Color."),
                        new BooleanSetting("Show Sun",
                                () -> cfg.customSkyShowSun,
                                v -> cfg.customSkyShowSun = v).resetDefault("customSkyShowSun", () -> defaults.customSkyShowSun)
                                .description("Shows or hides the sun in the sky."),
                        new BooleanSetting("Show Moon",
                                () -> cfg.customSkyShowMoon,
                                v -> cfg.customSkyShowMoon = v).resetDefault("customSkyShowMoon", () -> defaults.customSkyShowMoon)
                                .description("Shows or hides the moon in the sky."),
                        new BooleanSetting("Show Stars",
                                () -> cfg.customSkyShowStars,
                                v -> cfg.customSkyShowStars = v).resetDefault("customSkyShowStars", () -> defaults.customSkyShowStars)
                                .description("Shows or hides the starfield at night."),
                        SliderSetting.of("Star Brightness",
                                () -> cfg.customSkyStarBrightness,
                                v -> cfg.customSkyStarBrightness = v, 0.0, 3.0, 0.25).resetDefault(() -> defaults.customSkyStarBrightness)
                                .valueFormatter(v -> String.format(java.util.Locale.ROOT, "%.2fx", v))
                                .disabled(() -> !cfg.customSkyShowStars)
                                .description("Boosts or dims star visibility in the night sky."),
                        new BooleanSetting("Hide Void Dark Sky",
                                () -> cfg.customSkyHideVoid,
                                v -> cfg.customSkyHideVoid = v).resetDefault("customSkyHideVoid", () -> defaults.customSkyHideVoid)
                                .description("Hides the pitch-black lower sky disc that appears below sea level."),

                        new SectionHeaderSetting("Fire Overlay & Hurt Camera"),
                        new BooleanSetting("Hide Fire Overlay",
                                () -> cfg.fireOverlayHide,
                                v -> cfg.fireOverlayHide = v).resetDefault("fireOverlayHide", () -> defaults.fireOverlayHide)
                                .description("Hides the first-person on-fire overlay without enabling Lava Clarity."),
                        SliderSetting.of("Fire Height Offset",
                                () -> cfg.fireOverlayHeight,
                                v -> cfg.fireOverlayHeight = v, -0.50, 0.20, 0.05).resetDefault(() -> defaults.fireOverlayHeight)
                                .valueFormatter(v -> String.format(java.util.Locale.ROOT, "%+.2f", v))
                                .disabled(() -> cfg.fireOverlayHide)
                                .description("Lowers (negative) or raises (positive) the first-person fire flames. Try -0.30 for classic PvP low fire."),
                        SliderSetting.of("Fire Opacity",
                                () -> cfg.fireOverlayOpacity,
                                v -> cfg.fireOverlayOpacity = v, 0.0, 1.0, 0.05).resetDefault(() -> defaults.fireOverlayOpacity).percent()
                                .disabled(() -> cfg.fireOverlayHide)
                                .description("Opacity of the first-person fire overlay (90% is vanilla)."),
                        new BooleanSetting("Hurt Camera",
                                () -> cfg.hurtCamEnabled,
                                v -> cfg.hurtCamEnabled = v).resetDefault("hurtCamEnabled", () -> defaults.hurtCamEnabled)
                                .description("Turn off to remove camera tilt/shake completely whenever you take damage."),
                        SliderSetting.of("Hurt Camera Strength",
                                () -> cfg.hurtCamStrength,
                                v -> cfg.hurtCamStrength = v, 0.0, 2.0, 0.1).resetDefault(() -> defaults.hurtCamStrength).percent()
                                .disabled(() -> !cfg.hurtCamEnabled)
                                .description("Scales the intensity of the damage camera shake (100% is vanilla)."),

                        new SectionHeaderSetting("Totem Particles"),
                        new BooleanSetting("Resize Totem Particles",
                                () -> cfg.totemTweaksEnabled,
                                v -> cfg.totemTweaksEnabled = v).resetDefault("totemTweaksEnabled", () -> defaults.totemTweaksEnabled)
                                .description("Use a custom particle size when a totem activates."),
                        SliderSetting.ofInt("Totem Particle Size %",
                                () -> cfg.totemParticleScale,
                                v -> cfg.totemParticleScale = v, 25, 100, 5).resetDefault(() -> defaults.totemParticleScale)
                                .disabled(() -> !cfg.totemTweaksEnabled)
                                .description("Shrinks the burst of totem particles that erupts when you pop a Totem of Undying. Lower values clear the screen faster so you can see the fight again sooner after a pop — a common competitive preference. 100% is vanilla size."),

                        new SectionHeaderSetting("Shield"),
                        new BooleanSetting("Custom Model",
                                () -> cfg.shieldTweaksEnabled,
                                v -> cfg.shieldTweaksEnabled = v).resetDefault("shieldTweaksEnabled", () -> defaults.shieldTweaksEnabled)
                                .description("Repositions your held shield in first person so it blocks less of your view while still protecting you — making it easier to track an opponent while blocking. Turn off to keep the vanilla shield position."),
                        new EnumSetting<>("Style",
                                AuroraConfig.ShieldStyle.class,
                                () -> cfg.shieldStyle,
                                v -> cfg.shieldStyle = v).resetDefault(() -> defaults.shieldStyle)
                                .glassButton(true) // glass pilot: pack_tweaks detail screen
                                .valueDescriptions(style -> switch (style) {
                                    case VANILLA -> "Default first-person position — no transform applied.";
                                    case LOWERED -> "Pulls the shield downward to clear your field of view while still protecting you.";
                                    case SIDE -> "Rotates the shield edge-on and shifts it toward the outer edge of your screen. Automatically switches to a compact front-facing render while you are actively blocking.";
                                    case COMPACT -> "Uniformly shrinks the shield while keeping its default position.";
                                }),

                        new BooleanSetting("Shield Status",
                                () -> cfg.shieldStatusEnabled,
                                v -> cfg.shieldStatusEnabled = v).resetDefault("shieldStatusEnabled", () -> defaults.shieldStatusEnabled)
                                .description("Tints rendered shields by status. Your shield shows the Available color at all times, except during the brief cooldown after an axe disables it — then it turns Disabled. Other players' and mobs' cooldowns aren't synced, so theirs always show Available."),
                        new ColorSetting("Available Color",
                                () -> cfg.shieldStatusAvailableColor,
                                v -> cfg.shieldStatusAvailableColor = v).resetDefault(() -> defaults.shieldStatusAvailableColor)
                                .description("A solid color overlay applied to your shield whenever it is usable — including while actively blocking — and to all other entities' shields. The picker's alpha is the overlay's opacity: maximum covers the shield entirely, minimum turns the overlay off."),
                        new ColorSetting("Disabled Color",
                                () -> cfg.shieldStatusDisabledColor,
                                v -> cfg.shieldStatusDisabledColor = v).resetDefault(() -> defaults.shieldStatusDisabledColor)
                                .description("A solid color overlay applied to your shield only during the cooldown that follows an axe disabling it (the 'rendered unusable' window). The picker's alpha is the overlay's opacity: maximum covers the shield entirely, minimum turns the overlay off."),

                        new SectionHeaderSetting("Environment / Clarity"),
                        new BooleanSetting("Underwater Clarity",
                                () -> cfg.underwaterClarityEnabled,
                                v -> cfg.underwaterClarityEnabled = v).resetDefault("underwaterClarityEnabled", () -> defaults.underwaterClarityEnabled)
                                .description("See farther underwater. Check your server's rules before using this."),
                        SliderSetting.of("Underwater Fog Multiplier",
                                () -> cfg.underwaterFogMultiplier,
                                v -> cfg.underwaterFogMultiplier = v, 1.0, 20.0, 1.0).resetDefault(() -> defaults.underwaterFogMultiplier)
                                .disabled(() -> !cfg.underwaterClarityEnabled)
                                .description("Set how far you can see underwater. Higher values can reduce frame rate in deep oceans."),
                        new BooleanSetting("Lava Clarity",
                                () -> cfg.lavaClarityEnabled,
                                v -> cfg.lavaClarityEnabled = v).resetDefault("lavaClarityEnabled", () -> defaults.lavaClarityEnabled)
                                .description("See farther while submerged in lava. Check your server's rules before using this."),
                        SliderSetting.of("Lava Fog Multiplier",
                                () -> cfg.lavaFogMultiplier,
                                v -> cfg.lavaFogMultiplier = v, 1.0, 50.0, 1.0).resetDefault(() -> defaults.lavaFogMultiplier)
                                .disabled(() -> !cfg.lavaClarityEnabled)
                                .description("Set how far you can see through lava. 1× keeps the normal fog distance.")
                ),
                // Prefixes match camelCase config field names via
                // AuroraConfig.resetByPrefix (String.startsWith). The broad
                // "shield" prefix is safe — every shield* field belongs to
                // Pack Tweaks. For totem we must be specific ("totemTweaks"
                // and "totemParticle") because the Totem Pop Counter module
                // also has totem* fields that must NOT be reset here.
                java.util.Arrays.asList(
                        "totemTweaks", "totemParticle", "shield",
                        "underwaterClarity", "underwaterFog",
                        "lavaClarity", "lavaFog",
                        "motionBlur", "colorSaturation", "localTime", "localWeather",
                        "customSky", "fireOverlay", "hurtCam"));

        addWithSettings("player_health",
                "Shows how much health nearby mobs and players have left, either as a precise number or as vanilla's own heart bar, and your own health to two decimals on the HUD. Each has its own switch. Great for judging whether one more hit will finish a target — in PvP and against tanky mobs alike.",
                // Combined card: on while either part is on; the labels and the HUD readout
                // switch independently below (owner request 2026-11-18).
                () -> cfg.playerHealthIndicators || cfg.playerHealthHudEnabled,
                v -> { cfg.playerHealthIndicators = v; cfg.playerHealthHudEnabled = v; },
                List.of(
                        new SectionHeaderSetting("Above Entities"),
                        new BooleanSetting("Show Above Entities",
                                () -> cfg.playerHealthIndicators,
                                v -> cfg.playerHealthIndicators = v).resetDefault("playerHealthIndicators", () -> defaults.playerHealthIndicators)
                                .description("Draws health above mobs (and players, if Show Players is on)."),
                        new EnumSetting<>("Display Mode",
                                AuroraConfig.HealthDisplayMode.class,
                                () -> cfg.playerHealthDisplayMode,
                                v -> cfg.playerHealthDisplayMode = v).resetDefault(() -> defaults.playerHealthDisplayMode)
                                .valueDescriptions(m -> switch (m) {
                                    case NUMBER -> "A single heart symbol followed by the exact HP value (e.g. \"❤ 16\"). Best for precise math.";
                                    case HEARTS -> "The entity's health bar as you see your own: vanilla's heart sprites and containers, gold absorption hearts, blinking when it takes damage and shaking when it is nearly dead. Each heart is 2 HP; a boss's bar is scaled to fit one row.";
                                })
                                .description("Choose how health is drawn above each entity. Number is precise; Hearts is a quick visual read like your own health bar.")
                                .disabled(() -> !cfg.playerHealthIndicators),
                        new BooleanSetting("Only Attacked",
                                () -> cfg.playerHealthOnlyAttacked,
                                v -> cfg.playerHealthOnlyAttacked = v).resetDefault("playerHealthOnlyAttacked", () -> defaults.playerHealthOnlyAttacked)
                                .description("Only show the health number above entities you've actually hit this session, instead of every entity in view. Keeps the screen uncluttered in crowded areas while still tracking your current targets.")
                                .disabled(() -> !cfg.playerHealthIndicators),
                        new BooleanSetting("Show Players",
                                () -> cfg.playerHealthShowPlayers,
                                v -> cfg.playerHealthShowPlayers = v).resetDefault("playerHealthShowPlayers", () -> defaults.playerHealthShowPlayers)
                                .description("Also show other players' health, not only mobs'. Off by default: vanilla does not show other players' health, and some servers do not allow it.")
                                .disabled(() -> !cfg.playerHealthIndicators),
                        new SectionHeaderSetting("Your Health"),
                        new BooleanSetting("Show on HUD",
                                () -> cfg.playerHealthHudEnabled,
                                v -> cfg.playerHealthHudEnabled = v).resetDefault("playerHealthHudEnabled", () -> defaults.playerHealthHudEnabled)
                                .description("Shows your own health as an exact number with two decimals (20.00 at full health). Absorption hearts add to the same number, so a golden apple shows 28.00. Works with or without the health above entities. Move it in the HUD editor."),
                        new ColorSetting("Text Color", () -> cfg.playerHealthHudTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.playerHealthHudTextColor, v -> cfg.playerHealthHudTextColor = v).resetDefault(() -> cfg.playerHealthHudTextColor, () -> defaults.playerHealthHudTextColor, () -> defaults.playerHealthHudTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.playerHealthHudTextColor)
                                .description("Text color for the health number. Reset restores its default color.")
                                .disabled(() -> !cfg.playerHealthHudEnabled),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.playerHealthHudBgMode, v -> cfg.playerHealthHudBgMode = v).resetDefault(() -> defaults.playerHealthHudBgMode)
                                .disabled(() -> !cfg.playerHealthHudEnabled)
                                .description("Backdrop style behind the Health HUD readout (None or Solid color)."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.playerHealthHudBgColor, v -> cfg.playerHealthHudBgColor = v).resetDefault(() -> defaults.playerHealthHudBgColor)
                                .disabled(() -> !cfg.playerHealthHudEnabled || cfg.playerHealthHudBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Health HUD panel when Background is set to Solid.")
                ));

        addWithSettings("free_look",
                "Hold a key to swivel the camera around your character without changing the direction you're actually moving or facing. Great for watching your back while running, lining up a scenic screenshot, or keeping an enemy in view while retreating. Releasing the key snaps your view back to where it was.",
                () -> cfg.freeLookEnabled, v -> cfg.freeLookEnabled = v,
                List.of(
                        new KeybindSetting("Hold Key",
                                () -> cfg.freeLookKey, v -> cfg.freeLookKey = v).resetDefault(() -> defaults.freeLookKey).keyId("key.aurora.free_look")
                                .description("Hold this key to detach the camera so you can look around freely; release to restore your original view. Press ESC or Backspace while rebinding to clear it."),
                        SliderSetting.of("Camera Sensitivity",
                                () -> cfg.freeLookSensitivity,
                                v -> cfg.freeLookSensitivity = v,
                                0.1, 3.0, 0.1).resetDefault(() -> defaults.freeLookSensitivity)
                                .description("Multiplier on top of vanilla MouseHandler sensitivity. 1.0 = native feel.")
                ));

        add("saturation_bar",
                "Overlays your hidden saturation level on top of the food bar. Saturation is the buffer that must drain before your hunger shanks start dropping — seeing it tells you exactly when you'll next need to eat, so you can manage food efficiently and avoid wasting it.",
                () -> cfg.saturationBarEnabled, v -> cfg.saturationBarEnabled = v);

        addWithSettings("block_overlay",
                "Replaces the thin vanilla block-selection box with a customizable outline and/or colored fill on whatever block you're aiming at. Makes your target far easier to see, which helps with precise building, mining the right block, and lining up clutch placements.",
                () -> cfg.blockOverlayEnabled, v -> cfg.blockOverlayEnabled = v,
                List.of(
                        new BooleanSetting("Show Outline",
                                () -> cfg.blockOverlayOutlineEnabled,
                                v -> cfg.blockOverlayOutlineEnabled = v).resetDefault("blockOverlayOutlineEnabled", () -> defaults.blockOverlayOutlineEnabled)
                                .description("Draws a colored wireframe around the targeted block's edges. This is the clearest, lowest-clutter way to highlight your target without obscuring its texture."),
                        new ColorSetting("Outline Color",
                                () -> cfg.blockOverlayOutlineColor,
                                v -> cfg.blockOverlayOutlineColor = v).resetDefault(() -> defaults.blockOverlayOutlineColor)
                                .disabled(() -> !cfg.blockOverlayOutlineEnabled)
                                .description("Color and opacity of the block selection outline."),
                        SliderSetting.of("Outline Width",
                                () -> cfg.blockOverlayLineWidth,
                                v -> cfg.blockOverlayLineWidth = v, 1.0, 6.0, 0.5).resetDefault(() -> defaults.blockOverlayLineWidth)
                                .disabled(() -> !cfg.blockOverlayOutlineEnabled)
                                .description("Thickness of the outline in screen pixels. Uses a GPU-side line expansion shader, so lines render cleanly at any width on all GPUs."),
                        new BooleanSetting("Show Fill",
                                () -> cfg.blockOverlayFillEnabled,
                                v -> cfg.blockOverlayFillEnabled = v).resetDefault("blockOverlayFillEnabled", () -> defaults.blockOverlayFillEnabled)
                                .description("Tints the whole targeted block with a translucent color. More eye-catching than the outline alone, but it partially hides the block's texture. Combine with the outline or use on its own."),
                        new ColorSetting("Fill Color",
                                () -> cfg.blockOverlayFillColor,
                                v -> cfg.blockOverlayFillColor = v).resetDefault(() -> defaults.blockOverlayFillColor)
                                .disabled(() -> !cfg.blockOverlayFillEnabled)
                                .description("Color and opacity used to fill the targeted block's exterior faces."),
                        new EnumSetting<>("Color Mode", AuroraConfig.BlockOverlayMode.class,
                                () -> cfg.blockOverlayMode, v -> cfg.blockOverlayMode = v).resetDefault(() -> defaults.blockOverlayMode)
                                .glassButton(true) // glass pilot: block_overlay detail screen
                                .description("Solid uses the fixed colors you picked above; Rainbow cycles the hue automatically over time for a lively animated highlight. Rainbow ignores the manual color pickers."),
                        SliderSetting.of("Rainbow Speed",
                                () -> (double) cfg.blockOverlayRainbowSpeed,
                                v -> cfg.blockOverlayRainbowSpeed = (float) v, 0.25, 10.0, 0.25).resetDefault(() -> (double) defaults.blockOverlayRainbowSpeed)
                                .disabled(() -> cfg.blockOverlayMode != AuroraConfig.BlockOverlayMode.RAINBOW)
                                .description("How fast the hue cycles when Color Mode is Rainbow. Low values drift slowly through the spectrum; high values strobe quickly. Has no effect in Solid mode.")
                ));

        addWithSettings("toggle_sprint_sneak",
                "Turns sprint and sneak into press-once toggles instead of hold-to-keep keys. Tap to start sprinting or sneaking and it stays active until you tap again — saving your fingers on long journeys and letting you hold a sneak edge without keeping a key pressed. An optional HUD shows which toggles are active.",
                () -> cfg.toggleSprintSneakEnabled, v -> cfg.toggleSprintSneakEnabled = v,
                List.of(
                        new ColorSetting("Text Color", () -> cfg.toggleSprintSneakTextColor == null ? 0xFFFFFFFF : cfg.toggleSprintSneakTextColor, v -> cfg.toggleSprintSneakTextColor = v).resetDefault(() -> cfg.toggleSprintSneakTextColor, () -> defaults.toggleSprintSneakTextColor, () -> defaults.toggleSprintSneakTextColor == null ? 0xFFFFFFFF : defaults.toggleSprintSneakTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new KeybindSetting("Toggle Sprint Key",
                                () -> cfg.toggleSprintKey, v -> cfg.toggleSprintKey = v).resetDefault(() -> defaults.toggleSprintKey).keyId("key.aurora.toggle_sprint")
                                .description("Press once to start sprinting, again to stop."),
                        new KeybindSetting("Toggle Sneak Key",
                                () -> cfg.toggleSneakKey, v -> cfg.toggleSneakKey = v).resetDefault(() -> defaults.toggleSneakKey).keyId("key.aurora.toggle_sneak")
                                .description("Press once to start sneaking, again to stop."),
                        new BooleanSetting("Show Status HUD",
                                () -> cfg.toggleSprintSneakHudEnabled,
                                v -> cfg.toggleSprintSneakHudEnabled = v).resetDefault("toggleSprintSneakHudEnabled", () -> defaults.toggleSprintSneakHudEnabled)
                                .description("Shows an on-screen HUD readout of your active sprint and sneak toggle states."),
                        new EnumSetting<>("HUD Display Mode",
                                AuroraConfig.ToggleSprintDisplayMode.class,
                                () -> cfg.toggleSprintSneakDisplayMode,
                                v -> cfg.toggleSprintSneakDisplayMode = v).resetDefault(() -> defaults.toggleSprintSneakDisplayMode)
                                .valueDescriptions(m -> switch (m) {
                                    case BOTH -> "Classic two-row layout showing both \"Sprint: ON/OFF\" and \"Sneak: ON/OFF\" together in one module.";
                                    case INDIVIDUAL -> "Splits into two independent HUD modules (one for sprint, one for sneak) that you can drag, resize and show/hide separately in the HUD editor.";
                                    case BRACKETED_TEXT -> "Compact single line that only lists currently active toggles inside brackets, e.g. [Sprint] / [Sneak] / [Sprint] [Sneak]. Renders nothing while neither is active.";
                                })
                                .description("Controls how the toggle status appears on the HUD."),
                        new EnumSetting<>("HUD Background", FLAT_BACKGROUNDS,
                                () -> cfg.sprintHudBgMode, v -> cfg.sprintHudBgMode = v).resetDefault(() -> defaults.sprintHudBgMode)
                                .description("Backdrop style behind the Sprint & Sneak HUD readout."),
                        new ColorSetting("HUD Background Color (when Solid)",
                                () -> cfg.sprintHudBgColor, v -> cfg.sprintHudBgColor = v).resetDefault(() -> defaults.sprintHudBgColor)
                                .disabled(() -> cfg.sprintHudBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Sprint & Sneak HUD panel when Background is Solid.")
                ),
                List.of("toggleSprintSneak", "toggleSprintKey", "toggleSneakKey", "sprintHud"));

        // ---- Alerts (combined: armor durability + effect expiry) ----
        // Single feature consolidating the two alert sources. Each renders
        // as its own movable, resizable HUD module (armor_alert /
        // potion_alert in the HUD editor); the shared popup card no longer
        // carries them. Master toggle is ON if ANY sub-alert is on; the
        // setter flips all together.
        addWithSettings("alerts",
                "Icon and text warnings for low armor durability and potion effects about to expire, as two draggable HUD modules. Get warned before gear breaks or a buff runs out mid-fight. All alerts share the same sound system.",
                () -> cfg.armorAlertEnabled || cfg.toolDurabilityAlertEnabled
                        || cfg.effectExpiryAlertEnabled,
                v -> {
                    cfg.armorAlertEnabled = v;
                    cfg.toolDurabilityAlertEnabled = v;
                    cfg.effectExpiryAlertEnabled = v;
                },
                List.of(
                        new SectionHeaderSetting("Effect Expiry"),
                        new BooleanSetting("Effect Expiry Alert",
                                () -> cfg.effectExpiryAlertEnabled,
                                v -> cfg.effectExpiryAlertEnabled = v).resetDefault("effectExpiryAlertEnabled", () -> defaults.effectExpiryAlertEnabled)
                                .description("Warns when an active potion effect is about to run out, so you can re-apply it before it's gone. Master switch for everything in this section: with it off, no effect ever alerts, regardless of the per-effect list below."),
                        SliderSetting.ofInt("Expiry Threshold",
                                () -> cfg.effectExpiryThresholdSeconds,
                                v -> cfg.effectExpiryThresholdSeconds = v, 1, 60, 5).resetDefault(() -> defaults.effectExpiryThresholdSeconds)
                                .valueFormatter(v -> Math.round(v) + " s")
                                .description("How many seconds before an effect expires the alert should fire. 10 seconds gives you time to re-buff; lower values alert closer to the wire."),

                        new SectionHeaderSetting("Per-Effect Alerts"),
                        new EffectExpiryListSetting(),

                        new SectionHeaderSetting("Armor & Tools"),
                        new BooleanSetting("Armor Durability Alert",
                                () -> cfg.armorAlertEnabled,
                                v -> cfg.armorAlertEnabled = v).resetDefault("armorAlertEnabled", () -> defaults.armorAlertEnabled)
                                .description("Warns when a piece of equipped armor is about to break, so you can swap or repair it before it's destroyed. The warning stays on screen (in the alert module below) while the item is in your possession; repairing or replacing it re-arms the alert."),
                        new BooleanSetting("Also Alert Held Tools",
                                () -> cfg.toolDurabilityAlertEnabled,
                                v -> cfg.toolDurabilityAlertEnabled = v).resetDefault("toolDurabilityAlertEnabled", () -> defaults.toolDurabilityAlertEnabled)
                                .description("When on, low-durability warnings also fire for the item in your main and off hands (sword, pickaxe, etc.), not just armor."),
                        SliderSetting.ofInt("Threshold (%)",
                                () -> cfg.armorAlertThresholdPct,
                                v -> cfg.armorAlertThresholdPct = v, 1, 100, 5).resetDefault(() -> defaults.armorAlertThresholdPct)
                                .description("Durability percentage at which the warning fires. Higher values warn you earlier (more lead time to react); lower values only alert at the last moment. Around 10-15% gives a good balance."),

                        new SectionHeaderSetting("Alert HUD Modules"),
                        new BooleanSetting("Armor Alert Module",
                                () -> cfg.armorAlertHudEnabled,
                                v -> cfg.armorAlertHudEnabled = v).resetDefault("armorAlertHudEnabled", () -> defaults.armorAlertHudEnabled)
                                .description("Shows the low-durability warnings as a HUD module (\"Armor Alert\" in the HUD editor): one row per latched item with its icon, slot and remaining percent. Drag, resize and hide it there; this toggle plus Armor Durability Alert gate it."),
                        new EnumSetting<>("Armor Module Background", FLAT_BACKGROUNDS,
                                () -> cfg.armorAlertBgMode, v -> cfg.armorAlertBgMode = v).resetDefault(() -> defaults.armorAlertBgMode)
                                .description("Backdrop style behind the Armor Alert HUD module."),
                        new ColorSetting("Armor Module Background Color (when Solid)",
                                () -> cfg.armorAlertBgColor, v -> cfg.armorAlertBgColor = v).resetDefault(() -> defaults.armorAlertBgColor)
                                .disabled(() -> cfg.armorAlertBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Armor Alert HUD panel when Background is Solid."),
                        new ColorSetting("Armor Module Text Color", () -> cfg.armorAlertTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.armorAlertTextColor, v -> cfg.armorAlertTextColor = v).resetDefault(() -> cfg.armorAlertTextColor, () -> defaults.armorAlertTextColor, () -> defaults.armorAlertTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.armorAlertTextColor)
                                .description("Text color for the armor alert module only. Reset restores its default color."),
                        new BooleanSetting("Effect Alert Module",
                                () -> cfg.effectExpiryHudEnabled,
                                v -> cfg.effectExpiryHudEnabled = v).resetDefault("effectExpiryHudEnabled", () -> defaults.effectExpiryHudEnabled)
                                .description("Shows the effect-expiry warnings as a HUD module (\"Potion Alert\" in the HUD editor): one row per latched effect with its sprite, name and live seconds left. Drag, resize and hide it there; this toggle plus Effect Expiry Alert gate it."),
                        new EnumSetting<>("Effect Module Background", FLAT_BACKGROUNDS,
                                () -> cfg.effectExpiryBgMode, v -> cfg.effectExpiryBgMode = v).resetDefault(() -> defaults.effectExpiryBgMode)
                                .description("Backdrop style behind the Potion Alert HUD module."),
                        new ColorSetting("Effect Module Background Color (when Solid)",
                                () -> cfg.effectExpiryBgColor, v -> cfg.effectExpiryBgColor = v).resetDefault(() -> defaults.effectExpiryBgColor)
                                .disabled(() -> cfg.effectExpiryBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Potion Alert HUD panel when Background is Solid."),
                        new ColorSetting("Effect Module Text Color", () -> cfg.effectExpiryTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.effectExpiryTextColor, v -> cfg.effectExpiryTextColor = v).resetDefault(() -> cfg.effectExpiryTextColor, () -> defaults.effectExpiryTextColor, () -> defaults.effectExpiryTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.effectExpiryTextColor)
                                .description("Text color for the effect alert module only. Reset restores its default color."),

                        new SectionHeaderSetting("Sound"),
                        new BooleanSetting("Play Sound",
                                () -> cfg.armorAlertSound, v -> cfg.armorAlertSound = v).resetDefault("armorAlertSound", () -> defaults.armorAlertSound)
                                .description("Also play an audio cue when a warning fires, so you notice it even when your eyes are elsewhere."),
                        new EnumSetting<>("Sound Choice",
                                AuroraConfig.ArmorAlertSoundChoice.class,
                                () -> cfg.armorAlertSoundChoice,
                                v -> cfg.armorAlertSoundChoice = v).resetDefault(() -> defaults.armorAlertSoundChoice)
                                .description("Which sound effect plays for the alert. Pick one distinct enough to recognize instantly mid-game. Use Test Sound below to preview."),
                        ButtonSetting.semantic("Test Sound", "Preview",
                                () -> "Current sound: " + cfg.armorAlertSoundChoice,
                                com.aurora.client.feature.impl.ArmorAlertFeature::playPreview)
                                .description("Plays the currently selected alert sound once so you can preview it.")
                ),
                List.of("armorAlert", "toolDurability", "effectExpiry"));

        addWithSettings("crosshair",
                "Choose a preset or draw your own crosshair. Turn on Reach Indicator to show a second shape when a target is in reach.",
                () -> cfg.crosshairEnabled, v -> cfg.crosshairEnabled = v,
                List.of(
                        // Two groups (compact pass 2026-12-06): the crosshair itself, then both
                        // indicators. Two captions open expanded, so the indicators are never
                        // hidden behind a collapsed heading; each indicator's rows appear only
                        // while its switch is on. Short related controls share a row (PairSetting),
                        // so the page holds the same settings in fewer rows.
                        new SectionHeaderSetting("Crosshair"),
                        new CrosshairPreviewSetting(),
                        new SegmentedSetting<>("Style", AuroraConfig.CrosshairStyle.class,
                                () -> cfg.crosshairStyle, v -> { cfg.crosshairStyle = v; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.crosshairStyle).shapeIcons()
                                .description("Choose Cross, Dot, Circle or Square. Custom opens a pixel canvas below."),
                        SliderSetting.ofInt("Size", () -> cfg.crosshairSize, v -> cfg.crosshairSize = v, 1, 20).resetDefault(() -> defaults.crosshairSize).editableValue()
                                .description("Adjust the arm length of a cross, the size of a dot or outline, or the scale of your custom canvas."),
                        new PairSetting(
                                SliderSetting.ofInt("Thickness", () -> cfg.crosshairThickness, v -> cfg.crosshairThickness = v, 1, 6).resetDefault(() -> defaults.crosshairThickness).editableValue()
                                        .description("Stroke width of preset shapes. Custom canvases use their painted pixels.")
                                        .visibleWhen(() -> cfg.crosshairStyle != AuroraConfig.CrosshairStyle.CUSTOM),
                                SliderSetting.ofInt("Gap", () -> cfg.crosshairGap, v -> cfg.crosshairGap = v, 0, 10).resetDefault(() -> defaults.crosshairGap).editableValue()
                                        .description("Center opening for dots and crosses; breaks the sides of circles and squares.")
                                        .visibleWhen(() -> cfg.crosshairStyle != AuroraConfig.CrosshairStyle.CUSTOM)),
                        new PairSetting(
                                new ColorSetting("Color", () -> cfg.crosshairColor, v -> cfg.crosshairColor = v).resetDefault(() -> defaults.crosshairColor)
                                        .description("Tint and opacity of the custom crosshair."),
                                new BooleanSetting("Vanilla Blending",
                                        () -> cfg.crosshairVanillaBlend, v -> cfg.crosshairVanillaBlend = v).resetDefault("crosshairVanillaBlend", () -> defaults.crosshairVanillaBlend)
                                        .description("Invert the colors behind both crosshairs. White gives the strongest effect. Black has no effect.")),
                        new PixelCanvasSetting("Custom Canvas",
                                () -> cfg.crosshairCustomPixels, v -> cfg.crosshairCustomPixels = v,
                                () -> cfg.crosshairCustomWidth, v -> cfg.crosshairCustomWidth = v,
                                () -> cfg.crosshairCustomHeight, v -> cfg.crosshairCustomHeight = v)
                                .description("Left-click to paint, right-click to erase, drag to stroke. Enter any width × height up to "
                                        + PixelCanvasSetting.MAX_DIM + " and press Apply — growing the grid first measures the real render cost on your machine. Default restores the vanilla 15×15 crosshair shape.")
                                .visibleWhen(() -> cfg.crosshairStyle == AuroraConfig.CrosshairStyle.CUSTOM),
                        new SectionHeaderSetting("Indicators"),
                        new PairSetting(
                                new BooleanSetting("Attack Indicator",
                                        () -> cfg.crosshairAttackIndicatorEnabled, v -> cfg.crosshairAttackIndicatorEnabled = v).resetDefault("crosshairAttackIndicatorEnabled", () -> defaults.crosshairAttackIndicatorEnabled)
                                        .description("Vanilla's attack cooldown beneath the crosshair, plus a ready marker when aiming at a living target."),
                                SliderSetting.ofInt("Attack Indicator Size", () -> cfg.crosshairAttackIndicatorSize,
                                        v -> cfg.crosshairAttackIndicatorSize = v, 25, 300, 25).resetDefault(() -> defaults.crosshairAttackIndicatorSize)
                                        .valueFormatter(v -> v.intValue() + "%")
                                        .description("Scales the attack indicator independently. 100% is vanilla size. It stays in its vanilla position unless the crosshair overlaps it, then moves below the crosshair with vanilla spacing.")
                                        .visibleWhen(() -> cfg.crosshairAttackIndicatorEnabled)),
                        new PairSetting(
                                new BooleanSetting("Reach Indicator",
                                        () -> cfg.crosshairIndicatorEnabled, v -> cfg.crosshairIndicatorEnabled = v).resetDefault("crosshairIndicatorEnabled", () -> defaults.crosshairIndicatorEnabled)
                                        .description("Swaps the crosshair for a second shape while an attackable entity is within reach. Its color, style and size appear while it is on."),
                                new ColorSetting("Indicator Color",
                                        () -> cfg.crosshairIndicatorColor, v -> cfg.crosshairIndicatorColor = v).resetDefault(() -> defaults.crosshairIndicatorColor)
                                        .visibleWhen(() -> cfg.crosshairIndicatorEnabled)
                                        .description("Crosshair tint used when a target is within melee reach.")),
                        new SegmentedSetting<>("Indicator Style", AuroraConfig.CrosshairStyle.class,
                                () -> cfg.crosshairIndicatorStyle, v -> { cfg.crosshairIndicatorStyle = v; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.crosshairIndicatorStyle).shapeIcons()
                                .visibleWhen(() -> cfg.crosshairIndicatorEnabled)
                                .description("Crosshair shape used while a target is within melee reach."),
                        SliderSetting.ofInt("Indicator Size",
                                () -> cfg.crosshairIndicatorSize, v -> cfg.crosshairIndicatorSize = v, 1, 20).resetDefault(() -> defaults.crosshairIndicatorSize)
                                .visibleWhen(() -> cfg.crosshairIndicatorEnabled)
                                .description("Size of the reach-indicator crosshair."),
                        new PairSetting(
                                SliderSetting.ofInt("Indicator Thickness",
                                        () -> cfg.crosshairIndicatorThickness, v -> cfg.crosshairIndicatorThickness = v, 1, 6).resetDefault(() -> defaults.crosshairIndicatorThickness)
                                        .visibleWhen(() -> cfg.crosshairIndicatorEnabled && cfg.crosshairIndicatorStyle != AuroraConfig.CrosshairStyle.CUSTOM)
                                        .description("Line thickness of the reach-indicator crosshair."),
                                SliderSetting.ofInt("Indicator Gap",
                                        () -> cfg.crosshairIndicatorGap, v -> cfg.crosshairIndicatorGap = v, 0, 10).resetDefault(() -> defaults.crosshairIndicatorGap)
                                        .visibleWhen(() -> cfg.crosshairIndicatorEnabled && cfg.crosshairIndicatorStyle != AuroraConfig.CrosshairStyle.CUSTOM)
                                        .description("Opens the center of dots and crosses or breaks the sides of circles and squares.")),
                        new PixelCanvasSetting("Indicator Custom Canvas",
                                () -> cfg.crosshairIndicatorCustomPixels, v -> cfg.crosshairIndicatorCustomPixels = v,
                                () -> cfg.crosshairIndicatorCustomWidth, v -> cfg.crosshairIndicatorCustomWidth = v,
                                () -> cfg.crosshairIndicatorCustomHeight, v -> cfg.crosshairIndicatorCustomHeight = v)
                                .description("Drawn when aiming at a targetable entity. Left-click paints, right-click erases.")
                                .visibleWhen(() -> cfg.crosshairIndicatorEnabled && cfg.crosshairIndicatorStyle == AuroraConfig.CrosshairStyle.CUSTOM)
                ));
        addWithSettings("hitbox",
                "Draws entity hitboxes with your own color, line width, and optional eye-level and look-direction lines — a cleaner, always-on replacement for vanilla's F3+B boxes. Seeing exact hitboxes helps you understand reach and where an entity can actually be hit. Movement smoothing is automatic: Aurora detects servers that bundle or throttle movement packets (like minemen.club's anticheat) and smooths the hitbox in real time, so it never stutters or jumps.",
                () -> cfg.hitboxEnabled || cfg.hitboxTargetEnabled,
                v -> { cfg.hitboxEnabled = v; cfg.hitboxTargetEnabled = v; },
                List.of(
                        new SectionHeaderSetting("General"),
                        new KeybindSetting("Toggle Key",
                                () -> cfg.hitboxToggleKey, v -> cfg.hitboxToggleKey = v).resetDefault(() -> defaults.hitboxToggleKey).keyId("key.aurora.hitbox_toggle")
                                .description("Toggle your own hitbox and target hitboxes together."),
                        new BooleanSetting("Show Eye-Level Line",
                                () -> cfg.hitboxEyeLine, v -> cfg.hitboxEyeLine = v).resetDefault("hitboxEyeLine", () -> defaults.hitboxEyeLine)
                                .description("Draws a box at eye height inside the hitbox, matching vanilla F3+B."),
                        new BooleanSetting("Show Look Direction",
                                () -> cfg.hitboxLookDirection, v -> cfg.hitboxLookDirection = v).resetDefault("hitboxLookDirection", () -> defaults.hitboxLookDirection)
                                .description("Draws a line from the entity's eye showing which way it's facing."),
                        SliderSetting.of("Look Length",
                                () -> cfg.hitboxLookLength, v -> cfg.hitboxLookLength = v, 0.1, 20.0, 0.5).resetDefault(() -> defaults.hitboxLookLength)
                                .description("Length of the look-direction line, in blocks.")
                                .disabled(() -> !cfg.hitboxLookDirection && !cfg.hitboxTargetLookDirection),

                        new SectionHeaderSetting("Appearance"),
                        SliderSetting.of("Line Width",
                                () -> cfg.hitboxLineWidth,
                                v -> cfg.hitboxLineWidth = v, 0.5, 6.0, 0.5).resetDefault(() -> defaults.hitboxLineWidth)
                                .description("Thickness of the hitbox outline in screen pixels. Uses a GPU-side line expansion shader, so lines render cleanly at any width on all GPUs."),
                        new ColorSetting("Hitbox Color",
                                () -> cfg.hitboxColor, v -> cfg.hitboxColor = v).resetDefault(() -> defaults.hitboxColor)
                                .description("Color and opacity of entity bounding boxes."),

                        new SectionHeaderSetting("Projectiles"),
                        new BooleanSetting("Separate Projectile Color",
                                () -> cfg.hitboxProjectileColorEnabled, v -> cfg.hitboxProjectileColorEnabled = v).resetDefault("hitboxProjectileColorEnabled", () -> defaults.hitboxProjectileColorEnabled)
                                .description("Toggle a separate color specifically for projectile hitboxes (arrows, fireballs, etc.)."),
                        new ColorSetting("Projectile Color",
                                () -> cfg.hitboxProjectileColor, v -> cfg.hitboxProjectileColor = v).resetDefault(() -> defaults.hitboxProjectileColor)
                                .description("Color used for projectile hitboxes when separate projectile coloring is enabled."),
                        SliderSetting.of("Projectile Line Width",
                                () -> cfg.hitboxProjectileLineWidth,
                                v -> cfg.hitboxProjectileLineWidth = v, 0.5, 6.0, 0.5).resetDefault(() -> defaults.hitboxProjectileLineWidth)
                                .description("Line thickness of projectile hitboxes."),

                        new SectionHeaderSetting("Targeted Entity"),
                        new BooleanSetting("Targeted Eye-Level Line",
                                () -> cfg.hitboxTargetEyeLine, v -> cfg.hitboxTargetEyeLine = v).resetDefault("hitboxTargetEyeLine", () -> defaults.hitboxTargetEyeLine)
                                .description("Uses the targeted-entity color/width for the entity you're currently aiming at."),
                        new BooleanSetting("Targeted Look Direction",
                                () -> cfg.hitboxTargetLookDirection, v -> cfg.hitboxTargetLookDirection = v).resetDefault("hitboxTargetLookDirection", () -> defaults.hitboxTargetLookDirection)
                                .description("Draws the facing look-vector line on the entity currently under your crosshair."),
                        new ColorSetting("Targeted Color",
                                () -> cfg.hitboxTargetColor, v -> cfg.hitboxTargetColor = v).resetDefault(() -> defaults.hitboxTargetColor)
                                .description("Color used for the entity you're currently aiming at, to make it stand out.")
                ));

        addWithSettings("hit_color",
                "Recolors the red flash that overlays an entity when it takes damage. A brighter or more saturated flash makes it much easier to confirm your hits landed during a fast fight — useful feedback in PvP and mob grinding.",
                () -> cfg.hitColorEnabled, v -> cfg.hitColorEnabled = v,
                List.of(
                        new ColorSetting("Flash Color", () -> cfg.hitColor, v -> cfg.hitColor = v).resetDefault(() -> defaults.hitColor)
                                .description("The color (and opacity) of the damage flash. Pick something that pops against the mobs you fight most — e.g. bright white or cyan reads more clearly than the default dim red."),
                        SliderSetting.ofInt("Flash Length", () -> cfg.hitColorFlashTicks,
                                v -> cfg.hitColorFlashTicks = v, 1, 10).resetDefault(() -> defaults.hitColorFlashTicks)
                                .valueFormatter(v -> Math.round(v) + (Math.round(v) == 1 ? " tick" : " ticks"))
                                .description("How long the flash stays on an entity after it is hit, in game ticks (20 per second). 10 is the vanilla length; lower values give a shorter, snappier flash."),
                        new BooleanSetting("Tint Armor",
                                () -> cfg.hitColorTintArmor,
                                v -> cfg.hitColorTintArmor = v).resetDefault("hitColorTintArmor", () -> defaults.hitColorTintArmor)
                                .description("Also tints worn armor with the flash color when an entity is hurt."),
                        new BooleanSetting("Tint Armor Trims",
                                () -> cfg.hitColorTintArmorTrims,
                                v -> cfg.hitColorTintArmorTrims = v).resetDefault("hitColorTintArmorTrims", () -> defaults.hitColorTintArmorTrims)
                                .description("Also applies the damage flash to armor trim patterns. Requires Tint Armor.")
                                .disabled(() -> !cfg.hitColorTintArmor)
                ));

        addWithSettings("glint_color",
                "Recolors the enchantment glint on items and armor. Alternative Glint also supports dark colors as moving shadows, with intensity independent of color brightness.",
                () -> cfg.glintColorEnabled, v -> cfg.glintColorEnabled = v,
                List.of(
                        new ColorSetting("Glint Color", () -> cfg.glintColor, v -> cfg.glintColor = v).resetDefault(() -> defaults.glintColor)
                                .description("The enchantment glint color. Opacity controls strength. Enable Alternative Glint to make dark colors visible as moving shadows."),
                        new BooleanSetting("Alternative Glint",
                                () -> cfg.glintColorAlternative,
                                v -> cfg.glintColorAlternative = v).resetDefault("glintColorAlternative", () -> defaults.glintColorAlternative)
                                .description("Uses the enchantment texture as a moving pattern mask, so dark colors can cast shadows and light colors can create highlights at the same intensity. Black becomes a visible shadow glint. Turn off to use the original additive shimmer."),
                        SliderSetting.ofInt("Intensity (%)", () -> cfg.glintColorIntensity,
                                v -> cfg.glintColorIntensity = v, 0, 100, 5).resetDefault(() -> defaults.glintColorIntensity)
                                .description("Strength of the glint, multiplied by the selected color's opacity and Minecraft's glint strength. Alternative Glint makes this equally effective for dark and light colors."),
                        new BooleanSetting("Tint Armor",
                                () -> cfg.glintColorTintArmor,
                                v -> cfg.glintColorTintArmor = v).resetDefault("glintColorTintArmor", () -> defaults.glintColorTintArmor)
                                .description("Also recolor the glint on worn armor pieces. When off, only held and inventory items are recolored and armor keeps the vanilla purple shimmer.")
                ));

        // HUD MODULES â€” each has Background mode + Background Color

        addWithSettings("info_module",
                "A configurable corner readout of useful at-a-glance info — FPS, coordinates, time of day, facing, biome, dimension, light level, playtime and more. Toggle exactly the rows you want so you get the data you care about without opening the F3 debug screen.",
                () -> cfg.infoEnabled, v -> cfg.infoEnabled = v,
                List.of(
                        new ColorSetting("Text Color", () -> cfg.infoModuleTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.infoModuleTextColor, v -> cfg.infoModuleTextColor = v).resetDefault(() -> cfg.infoModuleTextColor, () -> defaults.infoModuleTextColor, () -> defaults.infoModuleTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.infoModuleTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.infoBgMode, v -> cfg.infoBgMode = v).resetDefault(() -> defaults.infoBgMode)
                                .description("Backdrop drawn behind the HUD text. NONE is transparent; SOLID fills a panel with the color below (best for readability over bright scenery)."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.infoBgColor, v -> cfg.infoBgColor = v).resetDefault(() -> defaults.infoBgColor)
                                .disabled(() -> cfg.infoBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("The fill color and opacity used when Background is set to Solid. Ignored for other background modes."),
                        // Loose dropdown categories (owner ruling 2026-10-30): the
                        // flat toggle list became four collapsible groups.
                        new SectionHeaderSetting("Performance"),
                        new BooleanSetting("Show FPS", () -> cfg.showFps, v -> cfg.showFps = v).resetDefault("showFps", () -> defaults.showFps)
                                .description("Displays your current frames per second on the Info HUD."),
                        new BooleanSetting("Show Frame Time",
                                () -> cfg.infoShowFrameTime, v -> cfg.infoShowFrameTime = v).resetDefault("infoShowFrameTime", () -> defaults.infoShowFrameTime)
                                .description("Average milliseconds per frame, derived from the FPS counter. Lower is smoother; watch for spikes that indicate stutter even when average FPS looks fine."),
                        new BooleanSetting("Frame Time Graph", () -> cfg.infoFrameGraph, v -> cfg.infoFrameGraph = v)
                                .resetDefault("infoFrameGraph", () -> defaults.infoFrameGraph)
                                .description("Last 60 frames. Bars above the FPS goal turn amber. Red marks 50 ms or longer."),
                        new BooleanSetting("Show CPU", () -> cfg.infoShowCpu, v -> cfg.infoShowCpu = v)
                                .resetDefault("infoShowCpu", () -> defaults.infoShowCpu)
                                .description("Minecraft process time across all logical processors."),
                        new BooleanSetting("Show GPU", () -> cfg.infoShowGpu, v -> cfg.infoShowGpu = v)
                                .resetDefault("infoShowGpu", () -> defaults.infoShowGpu)
                                .description("GPU render time as a share of frame time. Uses Minecraft's frame timer."),
                        new BooleanSetting("Show Memory",
                                () -> cfg.infoShowMemory, v -> cfg.infoShowMemory = v).resetDefault("infoShowMemory", () -> defaults.infoShowMemory)
                                .description("JVM heap usage as a percentage and used/max in MB. A steadily climbing figure that never drops can hint at a memory leak; frequent jumps to 100% cause GC lag spikes."),
                        new BooleanSetting("Show Ping",
                                () -> cfg.infoShowPing, v -> cfg.infoShowPing = v).resetDefault("infoShowPing", () -> defaults.infoShowPing)
                                .description("Round-trip latency to the current server in milliseconds. Only shown in multiplayer; updates each server tick."),
                        new BooleanSetting("Show CPS",
                                () -> cfg.infoShowCps, v -> cfg.infoShowCps = v).resetDefault("infoShowCps", () -> defaults.infoShowCps)
                                .description("Left/right mouse clicks per second over the last second — handy for monitoring click speed without a separate CPS overlay."),
                        new SectionHeaderSetting("Position"),
                        new BooleanSetting("Show Coords", () -> cfg.showCoords, v -> cfg.showCoords = v).resetDefault("showCoords", () -> defaults.showCoords)
                                .description("Displays your current X, Y, Z block coordinates on the Info HUD."),
                        new BooleanSetting("Show Facing",
                                () -> cfg.infoShowFacing, v -> cfg.infoShowFacing = v).resetDefault("infoShowFacing", () -> defaults.infoShowFacing)
                                .description("Displays your compass facing direction and axis (+/-X, +/-Z)."),
                        new BooleanSetting("Show In-chunk Position",
                                () -> cfg.infoShowChunkLocal, v -> cfg.infoShowChunkLocal = v).resetDefault("infoShowChunkLocal", () -> defaults.infoShowChunkLocal)
                                .description("Displays your 0-15 block offset within the current chunk."),
                        new BooleanSetting("Show Chunk Coords",
                                () -> cfg.infoShowChunkCoords, v -> cfg.infoShowChunkCoords = v).resetDefault("infoShowChunkCoords", () -> defaults.infoShowChunkCoords)
                                .description("Displays the chunk coordinates you are currently standing in."),
                        new BooleanSetting("Show Y vs Sea Level",
                                () -> cfg.infoShowYRelSea, v -> cfg.infoShowYRelSea = v).resetDefault("infoShowYRelSea", () -> defaults.infoShowYRelSea)
                                .description("Displays your height relative to Overworld sea level (Y=63)."),
                        new SectionHeaderSetting("World"),
                        new BooleanSetting("Show Time", () -> cfg.showTime, v -> cfg.showTime = v).resetDefault("showTime", () -> defaults.showTime)
                                .description("Displays the current in-game world time of day."),
                        new BooleanSetting("Show Biome",
                                () -> cfg.infoShowBiome, v -> cfg.infoShowBiome = v).resetDefault("infoShowBiome", () -> defaults.infoShowBiome)
                                .description("Displays the name of the biome at your current position."),
                        new BooleanSetting("Show Dimension",
                                () -> cfg.infoShowDimension, v -> cfg.infoShowDimension = v).resetDefault("infoShowDimension", () -> defaults.infoShowDimension)
                                .description("Displays the dimension you are currently in (Overworld, Nether, End)."),
                        new BooleanSetting("Show Light Level",
                                () -> cfg.infoShowLightAtFeet, v -> cfg.infoShowLightAtFeet = v).resetDefault("infoShowLightAtFeet", () -> defaults.infoShowLightAtFeet)
                                .description("Displays the block and sky light levels at your feet."),
                        new SectionHeaderSetting("Playtime"),
                        new BooleanSetting("Show Playtime",
                                () -> cfg.infoShowPlaytime, v -> cfg.infoShowPlaytime = v).resetDefault("infoShowPlaytime", () -> defaults.infoShowPlaytime)
                                .description("Tracks real wall-clock time spent in any world. Pauses when the game is paused or no world is loaded."),
                        new BooleanSetting("Playtime per-World",
                                () -> cfg.infoPlaytimePerWorld, v -> cfg.infoPlaytimePerWorld = v).resetDefault("infoPlaytimePerWorld", () -> defaults.infoPlaytimePerWorld)
                                .description("On = show time spent in the current world / server only. Off = show the global lifetime total.")
                ),
                List.of("info", "showCoords", "showFps", "showTime"));

        addWithSettings("cps",
                "Shows your current clicks-per-second as a HUD counter. Handy for practicing a consistent attack rhythm in PvP, verifying a clicking technique, or just satisfying curiosity about your click speed.",
                () -> cfg.cpsEnabled, v -> cfg.cpsEnabled = v,
                List.of(
                        new ColorSetting("Text Color", () -> cfg.cpsTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.cpsTextColor, v -> cfg.cpsTextColor = v).resetDefault(() -> cfg.cpsTextColor, () -> defaults.cpsTextColor, () -> defaults.cpsTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.cpsTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.cpsBgMode, v -> cfg.cpsBgMode = v).resetDefault(() -> defaults.cpsBgMode)
                                .description("Backdrop style behind the CPS HUD counter."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.cpsBgColor, v -> cfg.cpsBgColor = v).resetDefault(() -> defaults.cpsBgColor)
                                .disabled(() -> cfg.cpsBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the CPS HUD panel when Background is Solid.")
                ));

        addWithSettings("armor_hud",
                "Displays your equipped armor pieces — and optionally your main and off hands — with their remaining durability on the HUD. Empty slots are never drawn. Lets you watch your protection at a glance without opening the inventory, so you know when to repair or swap before something breaks mid-fight.",
                () -> cfg.armorHudEnabled, v -> cfg.armorHudEnabled = v,
                List.of(
                        new ColorSetting("Text Color", () -> cfg.armorHudTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.armorHudTextColor, v -> cfg.armorHudTextColor = v).resetDefault(() -> cfg.armorHudTextColor, () -> defaults.armorHudTextColor, () -> defaults.armorHudTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.armorHudTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Durability Format",
                                AuroraConfig.ArmorDurabilityFormat.class,
                                () -> cfg.armorDurabilityFormat,
                                v -> cfg.armorDurabilityFormat = v).resetDefault(() -> defaults.armorDurabilityFormat)
                                .description("How remaining armor durability is shown (percentage, remaining uses, or hidden)."),
                        new BooleanSetting("Show Durability Bars",
                                () -> cfg.armorShowDurabilityBars,
                                v -> cfg.armorShowDurabilityBars = v).resetDefault("armorShowDurabilityBars", () -> defaults.armorShowDurabilityBars)
                                .description("Draws Minecraft's colored durability bars across each piece in the Armor HUD."),
                        new BooleanSetting("Horizontal Layout",
                                () -> cfg.armorHorizontal,
                                v -> cfg.armorHorizontal = v).resetDefault("armorHorizontal", () -> defaults.armorHorizontal)
                                .description("Arranges armor slots side-by-side horizontally instead of stacked vertically."),
                        new BooleanSetting("Show Main Hand",
                                () -> cfg.armorHudShowMainHand,
                                v -> cfg.armorHudShowMainHand = v).resetDefault("armorHudShowMainHand", () -> defaults.armorHudShowMainHand)
                                .description("Adds your main hand to the strip whenever it holds something, after the armor pieces."),
                        new BooleanSetting("Show Off Hand",
                                () -> cfg.armorHudShowOffHand,
                                v -> cfg.armorHudShowOffHand = v).resetDefault("armorHudShowOffHand", () -> defaults.armorHudShowOffHand)
                                .description("Adds your off hand to the strip whenever it holds something, after the armor pieces."),
                        new EnumSetting<>("Background", AuroraConfig.HudBackground.class,
                                () -> cfg.armorHudBgMode, v -> cfg.armorHudBgMode = v).resetDefault(() -> defaults.armorHudBgMode)
                                .valueDescriptions(bg -> switch (bg) {
                                    case NONE -> "No background behind the armor icons.";
                                    case SOLID -> "Fills a panel behind the armor icons with the color below.";
                                    case VANILLA -> "The pieces sit on one continuous Minecraft hotbar-strip graphic, exactly where vanilla draws hotbar items; durability text appears beside it.";
                                }),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.armorHudBgColor, v -> cfg.armorHudBgColor = v).resetDefault(() -> defaults.armorHudBgColor)
                                .disabled(() -> cfg.armorHudBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Armor HUD panel when Background is Solid.")
                ),
                List.of("armorHud", "armorHorizontal", "armorShowDurabilityBars", "armorDurabilityFormat"));

        addWithSettings("inventory_hud",
                "Displays your main 27-slot inventory grid on the HUD — and optionally your hotbar — so you can check supplies, pearls, totems, and blocks at a glance without opening the inventory screen.",
                () -> cfg.inventoryHudEnabled, v -> cfg.inventoryHudEnabled = v,
                List.of(
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.inventoryHudBgMode, v -> cfg.inventoryHudBgMode = v).resetDefault(() -> defaults.inventoryHudBgMode)
                                .description("Solid adds a colored panel with slot dividers. None shows only the items."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.inventoryHudBgColor, v -> cfg.inventoryHudBgColor = v).resetDefault(() -> defaults.inventoryHudBgColor)
                                .disabled(() -> cfg.inventoryHudBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Inventory HUD panel when Background is Solid."),
                        new BooleanSetting("Compact Mode",
                                () -> cfg.inventoryHudCompact, v -> cfg.inventoryHudCompact = v).resetDefault("inventoryHudCompact", () -> defaults.inventoryHudCompact)
                                .description("Packs only occupied items into a tight grid instead of keeping the fixed 9×3 slot positions."),
                        new BooleanSetting("Show Hotbar",
                                () -> cfg.inventoryHudShowHotbar, v -> cfg.inventoryHudShowHotbar = v).resetDefault("inventoryHudShowHotbar", () -> defaults.inventoryHudShowHotbar)
                                .description("Adds the 9 hotbar slots below the main inventory."),
                        new BooleanSetting("Show Stack Counts",
                                () -> cfg.inventoryHudShowCounts, v -> cfg.inventoryHudShowCounts = v).resetDefault("inventoryHudShowCounts", () -> defaults.inventoryHudShowCounts)
                                .description("Displays item stack counts in each slot. Durability bars and cooldown overlays stay visible."),
                        new BooleanSetting("Hide When Empty",
                                () -> cfg.inventoryHudHideWhenEmpty, v -> cfg.inventoryHudHideWhenEmpty = v).resetDefault("inventoryHudHideWhenEmpty", () -> defaults.inventoryHudHideWhenEmpty)
                                .description("Hides the overlay during gameplay whenever all displayed slots are empty."),
                        new SectionHeaderSetting("Layout"),
                        ButtonSetting.semantic("Open HUD Editor", () -> {
                            var mc = net.minecraft.client.Minecraft.getInstance();
                            com.aurora.client.adapter.NativeUi.setScreen(mc, new com.aurora.client.screen.HudEditorScreen());
                        }).description("Drag, resize, lock or hide the Inventory HUD like any other HUD module.")
                ),
                List.of("inventoryHud"));

        addWithSettings("reach_display",
                "Shows the distance from your eyes to the point you targeted on the last entity you attacked. The reading fades after five seconds. It measures your own attack and does not confirm server damage.",
                () -> cfg.reachEnabled, v -> cfg.reachEnabled = v,
                List.of(
                        new ColorSetting("Text Color", () -> cfg.reachDisplayTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.reachDisplayTextColor, v -> cfg.reachDisplayTextColor = v).resetDefault(() -> cfg.reachDisplayTextColor, () -> defaults.reachDisplayTextColor, () -> defaults.reachDisplayTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.reachDisplayTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.reachBgMode, v -> cfg.reachBgMode = v).resetDefault(() -> defaults.reachBgMode)
                                .description("Backdrop style behind the Reach Display HUD readout."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.reachBgColor, v -> cfg.reachBgColor = v).resetDefault(() -> defaults.reachBgColor)
                                .disabled(() -> cfg.reachBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Reach Display panel when Background is Solid.")
                ),
                List.of("reach"));

        addWithSettings("potion_hud",
                "A cleaner replacement for the default status-effect icons, listing your active potion effects with a readable countdown timer. Makes it easy to track when buffs like Strength or Fire Resistance are about to expire so you can re-apply them in time.",
                () -> cfg.potionHudEnabled, v -> cfg.potionHudEnabled = v,
                List.of(
                        new ColorSetting("Text Color", () -> cfg.potionHudTextColor == null ? 0xFFFFFFFF : cfg.potionHudTextColor, v -> cfg.potionHudTextColor = v).resetDefault(() -> cfg.potionHudTextColor, () -> defaults.potionHudTextColor, () -> defaults.potionHudTextColor == null ? 0xFFFFFFFF : defaults.potionHudTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Background", AuroraConfig.HudBackground.class,
                                () -> cfg.potionBgMode, v -> cfg.potionBgMode = v).resetDefault(() -> defaults.potionBgMode)
                                .description("Backdrop style behind active status effects (None, Solid color, or Vanilla effect frame)."),
                        new SegmentedSetting<>("Vanilla Layout", AuroraConfig.PotionVanillaLayout.class,
                                () -> cfg.potionVanillaLayout, v -> { cfg.potionVanillaLayout = v; AuroraConfig.save(); },
                                AuroraConfig.PotionVanillaLayout::getLabel).resetDefault(() -> defaults.potionVanillaLayout)
                                .description("With the Vanilla background. Standard lists each effect in vanilla's container with its name, tier and timer beside it. Condensed is a row of containers like vanilla's own, with the time left in each one's corner: minutes (4m), then seconds (59s) in the last minute.")
                                .disabled(() -> cfg.potionBgMode != AuroraConfig.HudBackground.VANILLA),
                        SliderSetting.ofInt("Effects per Line",
                                () -> cfg.potionMaxPerLine, v -> cfg.potionMaxPerLine = v, 1, 12).resetDefault(() -> defaults.potionMaxPerLine)
                                .description("The list grows from the screen edge toward the centre. After this many effects it starts a new line beside it (a new row when Condensed), so it never runs too far or off the screen."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.potionBgColor, v -> cfg.potionBgColor = v).resetDefault(() -> defaults.potionBgColor)
                                .disabled(() -> cfg.potionBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Potion HUD panel when Background is Solid.")
                ),
                List.of("potion"));

        addWithSettings("ping",
                "Surfaces connection latency as real numbers instead of the vague signal-bar icon — as a HUD readout, as a value in the tab list, and optionally under player nametags. Knowing actual ping helps you account for hit registration delay on a server and spot laggy players.",
                () -> cfg.pingHudEnabled || cfg.tabPingEnabled,
                v -> { cfg.pingHudEnabled = v; cfg.tabPingEnabled = v; },
                List.of(
                        new ColorSetting("Text Color", () -> cfg.pingHudTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.pingHudTextColor, v -> cfg.pingHudTextColor = v).resetDefault(() -> cfg.pingHudTextColor, () -> defaults.pingHudTextColor, () -> defaults.pingHudTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.pingHudTextColor)
                                .description("Text color for the ping HUD. Until you pick one it follows your latency: green, yellow, then red. Reset restores that."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.pingHudBgMode, v -> cfg.pingHudBgMode = v).resetDefault(() -> defaults.pingHudBgMode)
                                .description("Backdrop style behind the Ping HUD readout."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.pingHudBgColor, v -> cfg.pingHudBgColor = v).resetDefault(() -> defaults.pingHudBgColor)
                                .disabled(() -> cfg.pingHudBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Ping HUD panel when Background is Solid."),
                        new BooleanSetting("Show Ping HUD",
                                () -> cfg.pingHudEnabled,
                                v -> cfg.pingHudEnabled = v).resetDefault("pingHudEnabled", () -> defaults.pingHudEnabled)
                                .description("Shows your ping as a corner HUD module."),
                        new BooleanSetting("Show in Tab List",
                                () -> cfg.tabPingEnabled,
                                v -> cfg.tabPingEnabled = v).resetDefault("tabPingEnabled", () -> defaults.tabPingEnabled)
                                .description("Replaces the bar icon with a numeric ping value in the tab list and widens the ping column so 3-digit values never overlap names."),
                        new BooleanSetting("Show \"ms\" Suffix",
                                () -> cfg.tabPingShowMs,
                                v -> cfg.tabPingShowMs = v).resetDefault("tabPingShowMs", () -> defaults.tabPingShowMs)
                                .disabled(() -> !cfg.tabPingEnabled)
                                .description("Appends \"ms\" to numeric ping values in the tab list (e.g. 42ms)."),
                        new BooleanSetting("Tab Ping Text Shadow",
                                () -> cfg.tabPingShadow,
                                v -> cfg.tabPingShadow = v).resetDefault("tabPingShadow", () -> defaults.tabPingShadow)
                                .disabled(() -> !cfg.tabPingEnabled)
                                .description("Draws a drop shadow behind numeric ping values in the tab list so they match player names."),
                        new BooleanSetting("Show in Player Nametags",
                                () -> cfg.nametagPingEnabled,
                                v -> cfg.nametagPingEnabled = v).resetDefault("nametagPingEnabled", () -> defaults.nametagPingEnabled)
                                .description("Adds a colored ping value next to each player's name.")
                ),
                List.of("pingHud", "tabPing", "nametagPing"));

        addWithSettings("totem_pop",
                "Counts how many Totems of Undying you've popped, and optionally tracks nearby players' pops too. In crystal PvP and similar fights, knowing how many totems an opponent has burned through tells you how close they are to being finishable.",
                () -> cfg.totemPopEnabled, v -> cfg.totemPopEnabled = v,
                List.of(
                        new ColorSetting("Text Color", () -> cfg.totemPopTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.totemPopTextColor, v -> cfg.totemPopTextColor = v).resetDefault(() -> cfg.totemPopTextColor, () -> defaults.totemPopTextColor, () -> defaults.totemPopTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.totemPopTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new KeybindSetting("Reset Counter Key",
                                () -> cfg.totemResetKey, v -> cfg.totemResetKey = v).resetDefault(() -> defaults.totemResetKey).keyId("key.aurora.totem_reset")
                                .description("Clear your totem pop count and the counts for all tracked players."),
                        new BooleanSetting("Show Other Players",
                                () -> cfg.totemShowOthers, v -> cfg.totemShowOthers = v).resetDefault("totemShowOthers", () -> defaults.totemShowOthers)
                                .description("Adds extra HUD lines for nearby players' pop counts."),
                        SliderSetting.ofInt("Max Other Players",
                                () -> cfg.totemTopOthers, v -> cfg.totemTopOthers = v, 1, 10).resetDefault(() -> defaults.totemTopOthers)
                                .disabled(() -> !cfg.totemShowOthers)
                                .description("Maximum number of other players shown on the Totem Pop HUD list."),
                        new BooleanSetting("Reset On Death",
                                () -> cfg.totemResetOnDeath, v -> cfg.totemResetOnDeath = v).resetDefault("totemResetOnDeath", () -> defaults.totemResetOnDeath)
                                .description("Resets your own counter to 0 every time you die."),
                        new BooleanSetting("Show in Player Nametags",
                                () -> cfg.nametagTotemPopsEnabled, v -> cfg.nametagTotemPopsEnabled = v).resetDefault("nametagTotemPopsEnabled", () -> defaults.nametagTotemPopsEnabled)
                                .description("Appends each player's pop count under their nametag."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.totemPopBgMode, v -> cfg.totemPopBgMode = v).resetDefault(() -> defaults.totemPopBgMode)
                                .description("Backdrop style behind the Totem Pop Counter HUD."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.totemPopBgColor, v -> cfg.totemPopBgColor = v).resetDefault(() -> defaults.totemPopBgColor)
                                .disabled(() -> cfg.totemPopBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Totem Pop HUD panel when Background is Solid."),
                        // §7.3: destructive actions go last, never interleaved with
                        // adjustable settings. Deliberately NO new section here,
                        // unlike Stats/Hitreg: this screen is a single flat 8-row
                        // list with no sections at all — minting its first section
                        // header around one button would make the header do no
                        // grouping work. The trailing position satisfies the rule's
                        // intent (nothing harmless sits below it to mis-click).
                        // The reset used to sit between Reset Counter Key and
                        // Show Other Players.
                        ButtonSetting.semantic("Reset Now", "Reset",
                                () -> {
                                    com.aurora.client.feature.impl.TotemPopFeature f =
                                            com.aurora.client.feature.impl.TotemPopFeature.get();
                                    if (f != null) f.resetAll();
                                })
                                .description("Clears all tracked totem pop counters for the current session immediately.")
                ),
                List.of("totemPop", "totemShowOthers", "totemTopOthers", "totemReset", "nametagTotemPops"));

        // ---- Better Hitreg (BetterHitreg by Jass, integrated with permission) ----
        // Only the custom client-side hitreg remains (owner direction
        // 2026-11-15): tracking, audio, render overlays, the practice arena,
        // colors and keybinds were removed. Reset covers the "hitreg" prefix
        // explicitly (the id-derived "betterHitreg" would match none).
        {
            List<FeatureSetting> hitregRows = new ArrayList<>();
            hitregRows.add(new SectionHeaderSetting("Hitreg"));
            hitregRows.add(hitregToggle(com.aurora.client.hitreg.settings.Toggle.TOGGLE, "Custom Hitreg", () -> defaults.hitregCustomHitreg)
                    .description("Plays your own hit feedback — the attack sound, the target's hurt animation and crit/sharpness particles — the moment you swing, instead of waiting for the server to confirm the hit. The server's own feedback for that hit is suppressed so you never hear it twice. This is the original mod's master switch; the card toggle above it turns the whole feature off."));
            hitregRows.add(SliderSetting.ofInt("Hitreg Delay",
                    () -> cfg.hitregDelayMs, v -> cfg.hitregDelayMs = v, 0, 300, 10).resetDefault(() -> defaults.hitregDelayMs)
                    .valueFormatter(v -> Math.round(v) + " ms")
                    .disabled(() -> !com.aurora.client.hitreg.settings.Toggle.TOGGLE.get())
                    .description("How long to wait after your swing before playing the client-side feedback. 0 plays it on the very next frame; raise it to approximate a server's typical registration delay. This is a delay, not a switch — Custom Hitreg controls whether it plays at all."));
            hitregRows.add(hitregToggle(com.aurora.client.hitreg.settings.Toggle.SAFE_REGS_ONLY, "Safe Regs Only", () -> defaults.hitregSafeRegsOnly)
                    .disabled(() -> !com.aurora.client.hitreg.settings.Toggle.TOGGLE.get())
                    .description("Only replace the server's feedback when the hit is very likely to register: skips your first hit on a target, hits right after a ghost, hits while someone else is also hitting them, and hits far from where you last swung."));
            hitregRows.add(hitregToggle(com.aurora.client.hitreg.settings.Toggle.IGNORE_SHIELD_HOLDERS, "Ignore Shield Holders", () -> defaults.hitregIgnoreShieldHolders)
                    .disabled(() -> !com.aurora.client.hitreg.settings.Toggle.TOGGLE.get())
                    .description("Never use custom hitreg against players holding a shield, raised or not — shield desync is the most common cause of a confidently-played hit that the server then rejects."));

            addWithSettings(com.aurora.client.hitreg.BetterHitreg.FEATURE_ID,
                    "Client-side hit registration feedback for PvP, from BetterHitreg by Jass: your hit sound, the target's hurt animation and particles play after a latency you choose instead of after the server's round trip, while the server's late copy is suppressed.",
                    () -> cfg.hitregEnabled, v -> cfg.hitregEnabled = v,
                    hitregRows,
                    List.of("hitreg"));
            MODULES.get(MODULES.size() - 1).subtitle("Original project by Jass");
        }

        addWithSettings("waypoints",
                "Place persistent world markers rendered as beacon beams and/or block highlights with a name and distance label. Find your way back to bases, mines, or points of interest — and have a waypoint dropped automatically wherever you die so you can recover your stuff.",
                () -> cfg.waypointsEnabled, v -> cfg.waypointsEnabled = v,
                List.of(
                        ButtonSetting.semantic("Manage Waypoints…",
                                () -> {
                                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                                    if (mc != null) {
                                        com.aurora.client.adapter.NativeUi.setScreen(mc, new WaypointManagerScreen(com.aurora.client.adapter.NativeUi.screen(mc)));
                                    }
                                })
                                .description("Opens the Waypoint Manager to view, edit, group, or delete saved waypoints."),
                        ButtonSetting.semantic("Drop at Player Position", "Drop",
                                () -> {
                                    com.aurora.client.feature.impl.WaypointFeature feat =
                                            com.aurora.client.feature.impl.WaypointFeature.get();
                                    if (feat != null) {
                                        feat.dropAtPlayer("Waypoint", 0xFFFFAA00, false);
                                    }
                                })
                                .description("Adds a waypoint at the player's current block position."),
                        new KeybindSetting("Drop Key",
                                () -> cfg.waypointDropKey, v -> cfg.waypointDropKey = v).resetDefault(() -> defaults.waypointDropKey).keyId("key.aurora.waypoint_drop")
                                .description("Press to drop a waypoint at your current position. Defaults to unbound."),
                        new KeybindSetting("Open Manager Key",
                                () -> cfg.waypointManagerKey, v -> cfg.waypointManagerKey = v).resetDefault(() -> defaults.waypointManagerKey).keyId("key.aurora.waypoint_manager")
                                .description("Press to open the Waypoint Manager screen. Defaults to unbound."),
                        new EnumSetting<>("Display Style", AuroraConfig.WaypointDisplay.class,
                                () -> cfg.waypointDisplay, v -> cfg.waypointDisplay = v).resetDefault(() -> defaults.waypointDisplay)
                                .description("Beam rises from the marked block and fades toward the sky. Block highlights the floor. Both combines them."),
                        SliderSetting.of("Beam Width",
                                () -> cfg.waypointBeamWidth, v -> cfg.waypointBeamWidth = v, 0.1, 1.0, 0.1).resetDefault(() -> defaults.waypointBeamWidth)
                                .disabled(() -> cfg.waypointDisplay == AuroraConfig.WaypointDisplay.BLOCK)
                                .description("Width of vertical waypoint beacon beams in world space."),
                        SliderSetting.ofInt("Block Highlight Radius",
                                () -> cfg.waypointBlockRadius, v -> cfg.waypointBlockRadius = v, 0, 4).resetDefault(() -> defaults.waypointBlockRadius)
                                .disabled(() -> cfg.waypointDisplay == AuroraConfig.WaypointDisplay.BEAM)
                                .description("Widens the floor slab on the horizontal plane only — the highlight is always one block tall. 0 = single block, 1 = 3×3 slab, etc. Only used when display style includes BLOCK."),
                        new BooleanSetting("Show Label",
                                () -> cfg.waypointShowLabel, v -> cfg.waypointShowLabel = v).resetDefault("waypointShowLabel", () -> defaults.waypointShowLabel)
                                .description("Shows waypoint names, distances and off-screen directions. Your destination also shows how far to climb or descend."),
                        SliderSetting.of("Label Scale",
                                () -> cfg.waypointLabelScale, v -> cfg.waypointLabelScale = v, 0.5, 2.5, 0.1).resetDefault(() -> defaults.waypointLabelScale)
                                .description("Text scale of floating in-world waypoint name and distance labels."),
                        new BooleanSetting("Death Waypoint",
                                () -> cfg.deathWaypointEnabled, v -> cfg.deathWaypointEnabled = v).resetDefault("deathWaypointEnabled", () -> defaults.deathWaypointEnabled)
                                .description("Automatically drops a waypoint where you died."),
                        new BooleanSetting("Replace Previous Death Waypoint",
                                () -> cfg.deathWaypointReplacesPrevious,
                                v -> cfg.deathWaypointReplacesPrevious = v).resetDefault("deathWaypointReplacesPrevious", () -> defaults.deathWaypointReplacesPrevious)
                                .description("When on, only the most recent death waypoint is kept."),
                        SliderSetting.ofInt("Max Death Waypoints",
                                () -> cfg.deathWaypointMaxCount, v -> cfg.deathWaypointMaxCount = v, 1, 20).resetDefault(() -> defaults.deathWaypointMaxCount)
                                .description("How many death waypoints to keep when Replace Previous is off; the oldest is pruned automatically. Death waypoints live in the Waypoints feature's list and also appear on the World Map as X markers."),
                        new SectionHeaderSetting("Visibility & Limits"),
                        SliderSetting.ofInt("Visible Marker Limit", () -> cfg.waypointMaxVisible,
                                v -> cfg.waypointMaxVisible = v, 8, 128, 8).resetDefault(() -> defaults.waypointMaxVisible)
                                .description("Nearest-first marker budget shared by map views and in-world rendering. Navigation selection has priority."),
                        SliderSetting.ofInt("World Beam Limit", () -> cfg.waypointWorldMarkerLimit,
                                v -> cfg.waypointWorldMarkerLimit = v, 1, 64, 4).resetDefault(() -> defaults.waypointWorldMarkerLimit)
                                .description("Limits in-world beam/block geometry. Labels avoid overlap and navigation selection is drawn first."),
                        SliderSetting.ofInt("In-World Range", () -> cfg.waypointMaxDistance,
                                v -> cfg.waypointMaxDistance = v, 64, 30000, 500).resetDefault(() -> defaults.waypointMaxDistance)
                                .description("Maximum horizontal distance for minimap and in-world markers. The world map follows its viewport."),
                        new ColorSetting("Death Waypoint Color",
                                () -> cfg.deathWaypointColor, v -> cfg.deathWaypointColor = v).resetDefault(() -> defaults.deathWaypointColor)
                                .description("Marker color used for automatically created death waypoints.")
                ),
                List.of("waypoint", "deathWaypoint"));

        addWithSettings("minimap",
                "A top-down map of the world around you, shown as a HUD overlay. Renders terrain sampled from loaded chunks, with waypoints and nearby entities drawn as colored dots. Optional circular frame, auto-rotation to match your facing, and a compass so you always know where north is.",
                () -> cfg.minimapEnabled, v -> cfg.minimapEnabled = v,
                List.of(
                        new KeybindSetting("Toggle Key",
                                () -> cfg.minimapToggleKey, v -> cfg.minimapToggleKey = v).resetDefault(() -> defaults.minimapToggleKey).keyId("key.aurora.minimap_toggle")
                                .description("Press to show or hide the minimap HUD overlay, independently of the fullscreen World Map. Defaults to unbound."),

                        new SectionHeaderSetting("Shape & Size"),
                        SliderSetting.ofInt("Size (px)",
                                () -> cfg.minimapSize, v -> cfg.minimapSize = v, 64, 256, 8).resetDefault(() -> defaults.minimapSize)
                                .description("Edge length of the minimap in pixels. Larger shows more detail but takes more screen space. 128 is a good default for most resolutions."),
                        new BooleanSetting("Circular",
                                () -> cfg.minimapCircular, v -> cfg.minimapCircular = v).resetDefault("minimapCircular", () -> defaults.minimapCircular)
                                .description("Renders the minimap as a round disc instead of a square. Corners outside the inscribed circle are masked with the border color."),
                        new BooleanSetting("Rotate with Player",
                                () -> cfg.minimapRotateWithPlayer, v -> cfg.minimapRotateWithPlayer = v).resetDefault("minimapRotateWithPlayer", () -> defaults.minimapRotateWithPlayer)
                                .description("When on, the map rotates so your facing direction is always up. When off, north is always up and the player arrow rotates to show your heading."),

                        new SectionHeaderSetting("Terrain"),
                        new BooleanSetting("Show Terrain",
                                () -> cfg.minimapShowTerrain, v -> cfg.minimapShowTerrain = v).resetDefault("minimapShowTerrain", () -> defaults.minimapShowTerrain)
                                .description("Draws block colors sampled from loaded chunks. Turn off for a blank map with just the overlays."),
                        SliderSetting.of("Terrain Alpha",
                                () -> cfg.minimapTerrainAlpha, v -> cfg.minimapTerrainAlpha = v, 0.0, 1.0, 0.05).resetDefault(() -> defaults.minimapTerrainAlpha)
                                .description("Opacity of the terrain layer. Lower values make the terrain translucent so the background shows through."),
                        new SectionFooterSetting("Both maps share captured terrain and persistent exploration. Capture continues while either map needs it."),

                        new SectionHeaderSetting("Overlays"),
                        new BooleanSetting("Show Waypoints",
                                () -> cfg.minimapShowWaypoints, v -> cfg.minimapShowWaypoints = v).resetDefault("minimapShowWaypoints", () -> defaults.minimapShowWaypoints)
                                .description("Draws your active waypoints as colored diamonds on the map. Uses the same waypoints as the Waypoints feature — drop one and it appears here."),
                        new BooleanSetting("Waypoint Distance",
                                () -> cfg.minimapShowWaypointDistance, v -> cfg.minimapShowWaypointDistance = v).resetDefault("minimapShowWaypointDistance", () -> defaults.minimapShowWaypointDistance)
                                .description("Shows up to four distances for waypoints beyond the map edge. Your destination has priority when pins overlap."),
                        new BooleanSetting("Show Entities",
                                () -> cfg.minimapShowEntities, v -> cfg.minimapShowEntities = v).resetDefault("minimapShowEntities", () -> defaults.minimapShowEntities)
                                .description("Draws nearby living entities as dots on the map. Configure which entity types appear below."),
                        new BooleanSetting("Show Hostile Mobs",
                                () -> cfg.minimapShowHostiles, v -> cfg.minimapShowHostiles = v).resetDefault("minimapShowHostiles", () -> defaults.minimapShowHostiles)
                                .description("Draws zombies, skeletons, and other monsters as red dots. Useful for PvP awareness and avoiding threats."),
                        new BooleanSetting("Show Passive Mobs",
                                () -> cfg.minimapShowPassives, v -> cfg.minimapShowPassives = v).resetDefault("minimapShowPassives", () -> defaults.minimapShowPassives)
                                .description("Draws animals and other peaceful mobs as green dots."),
                        new BooleanSetting("Show Players",
                                () -> cfg.minimapShowPlayers, v -> cfg.minimapShowPlayers = v).resetDefault("minimapShowPlayers", () -> defaults.minimapShowPlayers)
                                .description("Draws other players as white dots on the map."),
                        new BooleanSetting("Show Self Arrow",
                                () -> cfg.minimapShowSelfArrow, v -> cfg.minimapShowSelfArrow = v).resetDefault("minimapShowSelfArrow", () -> defaults.minimapShowSelfArrow)
                                .description("Draws an arrow at the center showing which direction you're facing."),
                        new BooleanSetting("Show Compass",
                                () -> cfg.minimapShowCompass, v -> cfg.minimapShowCompass = v).resetDefault("minimapShowCompass", () -> defaults.minimapShowCompass)
                                .description("Draws N/E/S/W letters around the edge of the minimap."),
                        new BooleanSetting("Show Coordinates",
                                () -> cfg.minimapShowCoords, v -> cfg.minimapShowCoords = v).resetDefault("minimapShowCoords", () -> defaults.minimapShowCoords)
                                .description("Shows your current X/Y/Z below the minimap."),
                        new BooleanSetting("Show Biome", () -> cfg.minimapShowBiome, v -> cfg.minimapShowBiome = v).resetDefault("minimapShowBiome", () -> defaults.minimapShowBiome)
                                .description("Displays your current biome name beneath the minimap."),

                        new SectionHeaderSetting("Zoom"),
                        SliderSetting.ofInt("Zoom (blocks across)",
                                () -> cfg.minimapZoom, v -> cfg.minimapZoom = v, 16, 256, 8).resetDefault(() -> defaults.minimapZoom)
                                .description("How many blocks fit across the minimap's diameter. Lower = more zoomed in (more detail per pixel); higher = wider view of the surrounding area."),

                        new SectionHeaderSetting("Appearance"),
                        new ColorSetting("Border Color",
                                () -> cfg.minimapBorderColor, v -> cfg.minimapBorderColor = v).resetDefault(() -> defaults.minimapBorderColor)
                                .description("Color of the frame ring around the minimap and the compass letters. Default (0) follows the theme accent; pick a color to override."),
                        new ColorSetting("Coordinate Text Color",
                                () -> cfg.minimapCoordColor, v -> cfg.minimapCoordColor = v).resetDefault(() -> defaults.minimapCoordColor)
                                .description("Color of the X/Y/Z readout shown below the minimap when Show Coordinates is on.")
                ),
                List.of("minimap"));

        addWithSettings("scoreboard",
                "Replaces the vanilla scoreboard sidebar with a HUD module you can move, resize and restyle. Shows the same rows, scores and ordering as vanilla. Off in a fresh install, so existing installs keep vanilla's sidebar.",
                () -> cfg.scoreboardEnabled, v -> cfg.scoreboardEnabled = v,
                List.of(
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.scoreboardBackground, v -> cfg.scoreboardBackground = v).resetDefault(() -> defaults.scoreboardBackground)
                                .description("Solid adds a colored panel behind the scoreboard. None shows only the text."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.scoreboardBgColor, v -> cfg.scoreboardBgColor = v).resetDefault(() -> defaults.scoreboardBgColor)
                                .disabled(() -> cfg.scoreboardBackground != AuroraConfig.HudBackground.SOLID)
                                .description("The fill color and opacity used when Background is set to Solid. Ignored for other background modes."),
                        new ColorSetting("Text Color", () -> cfg.scoreboardTextColor == null ? 0xFFFFFFFF : cfg.scoreboardTextColor, v -> cfg.scoreboardTextColor = v).resetDefault(() -> cfg.scoreboardTextColor, () -> defaults.scoreboardTextColor, () -> defaults.scoreboardTextColor == null ? 0xFFFFFFFF : defaults.scoreboardTextColor)
                                .description("Base color for the title and names. Score numbers keep vanilla's red, and text the server colors keeps its own color. Reset restores white."),
                        SliderSetting.of("Scale", () -> cfg.scoreboardScale,
                                v -> cfg.scoreboardScale = v, 0.5, 3.0, 0.1).resetDefault(() -> defaults.scoreboardScale)
                                .description("Extra size on top of the universal HUD scale, which the HUD editor controls. The scoreboard's width and height follow its live rows, so this only enlarges everything uniformly."),
                        new SectionHeaderSetting("Layout"),
                        // The universal HUD editor (drag, resize, lock, hide) owns
                        // the position; point at it rather than duplicating it.
                        ButtonSetting.semantic("Open HUD Editor", () -> {
                            var mc = net.minecraft.client.Minecraft.getInstance();
                            com.aurora.client.adapter.NativeUi.setScreen(mc, new com.aurora.client.screen.HudEditorScreen());
                        }).description("Drag, resize, lock or hide the scoreboard like any other HUD module. Reset restores its default placement.")
                ),
                List.of("scoreboard"));

        addWithSettings("vanilla_hud",
                "Move, scale or hide vanilla's boss bar, action bar, titles, subtitles, toasts and advancement pop-ups from Aurora's HUD editor. Off in a fresh install so vanilla HUD placement stays unchanged until enabled.",
                () -> cfg.vanillaHudEnabled, v -> cfg.vanillaHudEnabled = v,
                List.of(
                        new SectionHeaderSetting("Visibility"),
                        new BooleanSetting("Show Boss Bar",
                                () -> cfg.vanillaHudShowBossBar, v -> cfg.vanillaHudShowBossBar = v)
                                .resetDefault("vanillaHudShowBossBar", () -> defaults.vanillaHudShowBossBar)
                                .description("Show or hide the vanilla boss health bar. When shown, drag and scale it in the HUD editor."),
                        new BooleanSetting("Show Action Bar",
                                () -> cfg.vanillaHudShowActionBar, v -> cfg.vanillaHudShowActionBar = v)
                                .resetDefault("vanillaHudShowActionBar", () -> defaults.vanillaHudShowActionBar)
                                .description("Show or hide action bar messages (such as hotbar alerts and server status lines)."),
                        new BooleanSetting("Show Titles",
                                () -> cfg.vanillaHudShowTitles, v -> cfg.vanillaHudShowTitles = v)
                                .resetDefault("vanillaHudShowTitles", () -> defaults.vanillaHudShowTitles)
                                .description("Show or hide center-screen titles independently of subtitles."),
                        new BooleanSetting("Show Subtitles",
                                () -> cfg.vanillaHudShowSubtitles, v -> cfg.vanillaHudShowSubtitles = v)
                                .resetDefault("vanillaHudShowSubtitles", () -> defaults.vanillaHudShowSubtitles)
                                .description("Show or hide center-screen subtitles independently of titles."),
                        new BooleanSetting("Show Toasts",
                                () -> cfg.vanillaHudShowToasts, v -> cfg.vanillaHudShowToasts = v)
                                .resetDefault("vanillaHudShowToasts", () -> defaults.vanillaHudShowToasts)
                                .description("Show or hide vanilla system, recipe, tutorial and music toasts."),
                        new BooleanSetting("Show Advancements",
                                () -> cfg.vanillaHudShowAdvancements, v -> cfg.vanillaHudShowAdvancements = v)
                                .resetDefault("vanillaHudShowAdvancements", () -> defaults.vanillaHudShowAdvancements)
                                .description("Show or hide advancement pop-up toasts separately from other toasts."),
                        new SectionHeaderSetting("Layout"),
                        ButtonSetting.semantic("Open HUD Editor", () -> {
                            var mc = net.minecraft.client.Minecraft.getInstance();
                            com.aurora.client.adapter.NativeUi.setScreen(mc, new com.aurora.client.screen.HudEditorScreen());
                        }).description("Drag, resize, lock or right-click to hide each vanilla HUD element in the HUD editor.")
                ),
                List.of("vanillaHud"));

        addWithSettings("container_preview",
                "Hover over a shulker box (or your ender chest) in any inventory to see its full contents in a grid tooltip — no need to place and open it. Massively speeds up sorting storage and finding the right shulker at a glance.",
                () -> cfg.containerPreviewEnabled, v -> cfg.containerPreviewEnabled = v,
                List.of(
                        new BooleanSetting("Shulker Boxes",
                                () -> cfg.containerPreviewShulker,
                                v -> cfg.containerPreviewShulker = v).resetDefault("containerPreviewShulker", () -> defaults.containerPreviewShulker)
                                .description("Shows a 3x9 slot grid preview when hovering over a Shulker Box in any inventory."),
                        new BooleanSetting("Ender Chest",
                                () -> cfg.containerPreviewEnderChest,
                                v -> cfg.containerPreviewEnderChest = v).resetDefault("containerPreviewEnderChest", () -> defaults.containerPreviewEnderChest)
                                .description("Shows your ender chest contents. Only accurate after you've opened it at least once this session."),
                        new BooleanSetting("Show Stack Counts",
                                () -> cfg.containerPreviewShowCounts,
                                v -> cfg.containerPreviewShowCounts = v).resetDefault("containerPreviewShowCounts", () -> defaults.containerPreviewShowCounts)
                                .description("Displays item stack counts on each slot inside the container preview tooltip.")
                ));

        addWithSettings("item_physics",
                "Gives dropped items more natural physics — they lie flat where they land instead of hovering and spinning, and tumble realistically while airborne. Purely cosmetic flair that makes loot on the ground look more grounded and tactile.",
                () -> cfg.itemPhysicsEnabled, v -> cfg.itemPhysicsEnabled = v,
                List.of(
                        new BooleanSetting("Lie Flat on Ground",
                                () -> cfg.itemPhysicsFlatOnGround,
                                v -> cfg.itemPhysicsFlatOnGround = v).resetDefault("itemPhysicsFlatOnGround", () -> defaults.itemPhysicsFlatOnGround)
                                .description("When the item touches the ground, kill the bob and lay the sprite face-up."),
                        SliderSetting.of("Air Tumble Strength",
                                () -> cfg.itemPhysicsTumbleStrength,
                                v -> cfg.itemPhysicsTumbleStrength = v, 0.0, 2.0, 0.1).resetDefault(() -> defaults.itemPhysicsTumbleStrength)
                                .description("Adds an X-axis flip scaled by motion while the item is airborne. 0 disables.")
                ));

        // Particles — list every vanilla particle as a collapsible row,
        // wrapped in a single ParticleConfigSetting that provides a smart
        // search bar (like the Item Scale module) to filter the long list.
        // Each row exposes a visibility toggle, a 0–150% scale slider, and
        // a color overlay picker. Sorted alphabetically by display name so
        // the list is navigable. Built once at registry init; the registry
        // contents don't change at runtime so re-iteration on screen open
        // is unnecessary.
        List<ParticleRowSetting> particleRows = new ArrayList<>();
        List<Identifier> particleIds = new ArrayList<>();
        for (ParticleType<?> type : BuiltInRegistries.PARTICLE_TYPE) {
            Identifier key = BuiltInRegistries.PARTICLE_TYPE.getKey(type);
            if (key != null) particleIds.add(key);
        }
        particleIds.sort(Comparator.comparing(Identifier::getPath));
        for (Identifier id : particleIds) {
            particleRows.add(new ParticleRowSetting(id.toString(), humanizeParticleId(id.getPath())));
        }
        addWithSettings("particles",
                "Per-particle control over every vanilla particle type — hide ones you find distracting, resize the rest, or recolor them with a custom tint. Use the search bar to quickly find a specific particle by name. Great for cutting visual clutter (e.g. hiding explosion or splash-potion particles in busy fights) or reducing particle load for a small FPS gain.",
                () -> cfg.particleControlsEnabled, v -> cfg.particleControlsEnabled = v,
                List.of(new ParticleConfigSetting(particleRows)),
                List.of("particle"));

        addWithSettings("item_scale",
                "Customize the scale, rotation (pitch, yaw, roll), and screen translation of individual item models. Type any item name in the search bar and choose Add Item to start customizing its model to fit your visual preferences.",
                () -> cfg.itemScaleEnabled, v -> cfg.itemScaleEnabled = v,
                List.of(
                        SliderSetting.of("Main-Hand Default Scale",
                                () -> (double) cfg.mainHandDefaultScale,
                                v -> cfg.mainHandDefaultScale = (float) v, 0.5, 1.5, 0.05).resetDefault(() -> (double) defaults.mainHandDefaultScale).percent()
                                .description("Fallback scale for any item held in the main hand that doesn't have a specific scale override below."),
                        SliderSetting.of("Off-Hand Default Scale",
                                () -> (double) cfg.offHandDefaultScale,
                                v -> cfg.offHandDefaultScale = (float) v, 0.5, 1.5, 0.05).resetDefault(() -> (double) defaults.offHandDefaultScale).percent()
                                .description("Fallback scale for any item held in the off hand that doesn't have a specific scale override below."),
                        new ItemScaleSetting()
                ),
                // "itemScale" covers itemScaleEnabled + the itemScales overrides map;
                // the per-hand defaults have their own field names and need their own
                // prefixes (the FeatureMetadata javadoc's reason resetPrefixes exist).
                List.of("itemScale", "mainHandDefaultScale", "offHandDefaultScale"));

        addWithSettings("held_item_seams",
                "Removes the hairline seams that can appear between the faces of your first-person held items — thin texture-bleed lines that show up at certain camera angles, especially with higher-resolution resource packs. A tiny uniform scale-up (a fraction of a pixel by default) overlaps the adjacent cube faces just enough to hide them without visibly changing the item's size.",
                () -> cfg.fixHeldItemSeams, v -> cfg.fixHeldItemSeams = v,
                List.of(
                        SliderSetting.ofInt("Fix Strength",
                                () -> (int) Math.round((cfg.heldItemInflation - 1.0) * 1000.0),
                                v -> cfg.heldItemInflation = 1.0 + v / 1000.0, 0, 50).resetDefault(() -> (int) Math.round((defaults.heldItemInflation - 1.0) * 1000.0))
                                .description("How far the held-item model is scaled up, in thousandths of its size (1 = 0.1%). 0 applies no scaling at all; 1 (the default) is a sub-pixel nudge that hides the seams while staying invisible; 5 and up hide them aggressively but items start to read as very slightly larger; 50 is the maximum the renderer will apply.")
                ),
                // Field names share no common camelCase prefix, so reset them explicitly.
                List.of("fixHeldItemSeams", "heldItemInflation"));

        addWithSettings("custom_title",
                "Replaces Minecraft's default main menu with Aurora's title screen — your logo, buttons, player model and account over a softly animated gradient or a panorama — and themes the buttons and search field on the world-select and multiplayer screens, including In-Game Account Switcher's account button when that mod is installed. Purely cosmetic; turn it off to restore the vanilla look on all of them. The main menu changes the next time you return to it; the other screens change at once.",
                () -> cfg.customTitleScreen, v -> cfg.customTitleScreen = v,
                List.of(new BooleanSetting("Enabled", () -> cfg.customTitleScreen, v -> cfg.customTitleScreen = v)
                        .resetDefault("customTitleScreen", () -> defaults.customTitleScreen)
                        .description("Aurora's title screen and themed world-select and multiplayer screens. The main menu changes the next time you return to it."),
                        new EnumSetting<>("Backdrop", com.aurora.client.config.TitleBackdrop.class,
                                () -> cfg.customTitleBackdrop, v -> cfg.customTitleBackdrop = v)
                                .resetDefault(() -> defaults.customTitleBackdrop)
                                .labels(mode -> switch (mode) {
                                    case ROTATION -> "Aurora";
                                    case RESOURCE_PACK -> "Resource Pack";
                                    case GRADIENT -> "Gradient";
                                })
                                .valueDescriptions(mode -> switch (mode) {
                                    case ROTATION -> "Choose a northern lights scene at random when Minecraft starts and keep it for the session.";
                                    case RESOURCE_PACK -> "Use the active resource pack panorama or Minecraft's default panorama.";
                                    case GRADIENT -> "Show a soft gradient in your theme colors.";
                                })
                                .disabled(() -> !cfg.customTitleScreen)),
                List.of("customTitle"))
                .noSettingsToggle(true).pageGroup(true);

        // Unlisted (2026-12-07): the manager opens from Options -> Resource Packs and Settings -> Tools,
        // and its Modrinth browser only from the manager's footer.
        add("resourcepack_browser",
                "Aurora's folder-aware resource pack manager and its Modrinth browser.",
                () -> cfg.resourcepackFoldersEnabled, v -> cfg.resourcepackFoldersEnabled = v);

        double[] pendingSeek = {-1};
        FeatureSetting seekMusic = SliderSetting.of("Seek",
                () -> pendingSeek[0] >= 0 ? pendingSeek[0] : Math.max(0, MediaPlayback.current().progress(System.currentTimeMillis())),
                value -> pendingSeek[0] = value, 0, 1, .001).resetDefault(() -> 0).percent()
                .onCommit(() -> {
                    if (pendingSeek[0] >= 0) MediaPlayback.seek(pendingSeek[0]);
                    pendingSeek[0] = -1;
                }).description("Jump within the current local track. Drag and release to seek.")
                .visibleWhen(() -> cfg.mediaLocalMusic)
                .disabled(() -> !MediaPlayback.current().active());
        addWithSettings("media_controls",
                "Control desktop playback or play songs from your music folder. Show the current track and a live spectrum on the HUD.",
                () -> cfg.mediaControlsEnabled, v -> cfg.mediaControlsEnabled = v,
                List.of(
                        new SectionHeaderSetting("Quick Controls"),
                        new BooleanSetting("Local Music", () -> cfg.mediaLocalMusic, v -> cfg.mediaLocalMusic = v)
                                .resetDefault(() -> defaults.mediaLocalMusic)
                                .description("Use the game directory's music folder instead of desktop controls. Press Play to start in filename order. Turn off to stop."),
                        ButtonSetting.semantic("Music Folder", "Open", MediaPlayback::openFolder)
                                .description("Add Ogg Vorbis, WAV or AIFF songs here. Use Artist - Title as the filename to show both names.")
                                .visibleWhen(() -> cfg.mediaLocalMusic),
                        new MediaPreviewSetting().visibleWhen(() -> cfg.mediaLocalMusic || cfg.mediaNowPlayingHudEnabled),
                        seekMusic,
                        SliderSetting.ofInt("Local Volume", () -> cfg.mediaLocalVolume, v -> cfg.mediaLocalVolume = v, 0, 100)
                                .resetDefault(() -> defaults.mediaLocalVolume).valueFormatter(v -> Math.round(v) + "%")
                                .description("Adjust local music independently of the desktop volume.").visibleWhen(() -> cfg.mediaLocalMusic),
                        ButtonSetting.semantic("Play / Pause",
                                () -> MediaPlayback.dispatch(com.aurora.client.media.MediaAction.PLAY_PAUSE))
                                .icon("play_pause")
                                .description("Toggle playback in the selected player."),
                        ButtonSetting.semantic("Next Track",
                                () -> MediaPlayback.dispatch(com.aurora.client.media.MediaAction.NEXT))
                                .icon("skip_next")
                                .description("Skips to the next track."),
                        ButtonSetting.semantic("Previous Track",
                                () -> MediaPlayback.dispatch(com.aurora.client.media.MediaAction.PREVIOUS))
                                .icon("skip_previous")
                                .description("Returns to the previous track."),
                        new SectionHeaderSetting("Keybinds"),
                        new KeybindSetting("Play / Pause Key",
                                () -> cfg.mediaPlayPauseKey, v -> cfg.mediaPlayPauseKey = v).resetDefault(() -> defaults.mediaPlayPauseKey).keyId("key.aurora.media_play_pause")
                                .description("Toggles the selected player in-game."),
                        new KeybindSetting("Next Track Key",
                                () -> cfg.mediaNextKey, v -> cfg.mediaNextKey = v).resetDefault(() -> defaults.mediaNextKey).keyId("key.aurora.media_next")
                                .description("Skips to the next track."),
                        new KeybindSetting("Previous Track Key",
                                () -> cfg.mediaPrevKey, v -> cfg.mediaPrevKey = v).resetDefault(() -> defaults.mediaPrevKey).keyId("key.aurora.media_prev")
                                .description("Goes back to the previous track."),
                        new KeybindSetting("Volume Up Key",
                                () -> cfg.mediaVolUpKey, v -> cfg.mediaVolUpKey = v).resetDefault(() -> defaults.mediaVolUpKey).keyId("key.aurora.media_vol_up")
                                .description("Raises the selected player volume."),
                        new KeybindSetting("Volume Down Key",
                                () -> cfg.mediaVolDownKey, v -> cfg.mediaVolDownKey = v).resetDefault(() -> defaults.mediaVolDownKey).keyId("key.aurora.media_vol_down")
                                .description("Lowers the selected player volume."),
                        new SectionHeaderSetting("Now Playing HUD"),
                        new BooleanSetting("Show Now Playing HUD",
                                () -> cfg.mediaNowPlayingHudEnabled, v -> cfg.mediaNowPlayingHudEnabled = v).resetDefault(() -> defaults.mediaNowPlayingHudEnabled)
                                .description("Show local music on any platform or the active Windows media session."),
                        new BooleanSetting("Live Spectrum", () -> cfg.mediaHudSpectrum, v -> cfg.mediaHudSpectrum = v)
                                .resetDefault(() -> defaults.mediaHudSpectrum)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .valueLine(MediaPlayback::spectrumStatus)
                                .description("Show 16 live frequency bands for local music. Windows desktop playback also needs Desktop Audio below."),
                        new BooleanSetting("Desktop Audio", () -> cfg.mediaDesktopSpectrum, v -> cfg.mediaDesktopSpectrum = v)
                                .resetDefault(() -> defaults.mediaDesktopSpectrum)
                                .visibleWhen(() -> com.aurora.client.media.SystemMediaBridge.isWindows() && !cfg.mediaLocalMusic
                                        && cfg.mediaNowPlayingHudEnabled && cfg.mediaHudSpectrum)
                                .valueLine(() -> cfg.mediaDesktopSpectrum ? MediaPlayback.outputLabel() : "Includes calls and other apps")
                                .description("Allow analysis of the full Windows output mix, including calls and other apps. No microphone, recording or upload. This permission stays on this computer."),
                        ButtonSetting.semantic("Next Output", "Switch", MediaPlayback::outputLabel, MediaPlayback::nextOutput)
                                .description(() -> "Listening to " + MediaPlayback.outputLabel()
                                        + ". Switch to the playback device used by Spotify or your browser for this session.")
                                .visibleWhen(() -> MediaPlayback.wantsDesktop(cfg)),
                        new BooleanSetting("Show Artist",
                                () -> cfg.mediaHudShowArtist, v -> cfg.mediaHudShowArtist = v).resetDefault(() -> defaults.mediaHudShowArtist)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Shows the artist line below the track title."),
                        new BooleanSetting("Show Album Art",
                                () -> cfg.mediaHudShowArt, v -> cfg.mediaHudShowArt = v).resetDefault(() -> defaults.mediaHudShowArt)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Shows the track's cover art beside the title, as your media player publishes it (Spotify, browsers and most Windows players do)."),
                        new BooleanSetting("Show Progress Bar",
                                () -> cfg.mediaHudShowProgress, v -> cfg.mediaHudShowProgress = v).resetDefault(() -> defaults.mediaHudShowProgress)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Shows a subtle accent playback progress bar at the bottom of the HUD."),
                        new BooleanSetting("Hide When Idle",
                                () -> cfg.mediaHudHideWhenIdle, v -> cfg.mediaHudHideWhenIdle = v).resetDefault(() -> defaults.mediaHudHideWhenIdle)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Hides the HUD completely when no desktop media is playing."),
                        SliderSetting.ofInt("Max Width",
                                () -> cfg.mediaHudMaxWidth, v -> cfg.mediaHudMaxWidth = v, 120, 280, 10).resetDefault(() -> defaults.mediaHudMaxWidth)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Maximum width of the Now Playing HUD in pixels."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.mediaHudBgMode, v -> cfg.mediaHudBgMode = v).resetDefault(() -> defaults.mediaHudBgMode)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Backdrop style behind the Now Playing HUD module."),
                        new ColorSetting("Background Color",
                                () -> cfg.mediaHudBgColor, v -> cfg.mediaHudBgColor = v).resetDefault(() -> defaults.mediaHudBgColor)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled && cfg.mediaHudBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Now Playing HUD panel when Background is Solid."),
                        new ColorSetting("Text Color",
                                () -> cfg.mediaHudTextColor, v -> cfg.mediaHudTextColor = v).resetDefault(() -> defaults.mediaHudTextColor)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Text color of the track title and artist on the Now Playing HUD.")
                ),
                List.of("media"));

        // Memory (ADR 0012): clips from the always-on buffer, full recordings, the library and the viewer.
        addWithSettings("memory",
                "Save the last few minutes of play as a clip at any moment, or record a whole session, then watch either with a timeline and a free camera. Clips and recordings go to the memories folder in your game directory. Memory starts with the next world or server you join after turning it on. It only reads what the server sends you and never sends anything. Watching leaves the world you are in. Off in a fresh install, because a free camera over the recent past is a view vanilla does not allow.",
                () -> cfg.memoryEnabled, v -> cfg.memoryEnabled = v,
                List.of(
                        new SectionHeaderSetting("Clips"),
                        new KeybindSetting("Save Clip Key",
                                () -> cfg.memoryClipKey, v -> cfg.memoryClipKey = v).resetDefault(() -> defaults.memoryClipKey).keyId("key.aurora.memory_clip")
                                .description("Saves the last Clip Length of play as a clip."),
                        SliderSetting.ofInt("Clip Length",
                                () -> cfg.memoryLengthSeconds, v -> cfg.memoryLengthSeconds = v, 30, 600, 30).resetDefault(() -> defaults.memoryLengthSeconds)
                                .valueFormatter(v -> com.aurora.client.memory.MemoryNotices.duration(Math.round(v) * 1000L))
                                .description("How much play a clip covers. A clip can start up to 30 seconds earlier, at the last moment Memory can play from."),
                        SliderSetting.ofInt("RAM Limit",
                                () -> cfg.memoryBufferMb, v -> cfg.memoryBufferMb = v, 64, 1024, 64).resetDefault(() -> defaults.memoryBufferMb)
                                .valueFormatter(v -> Math.round(v) + " MB")
                                .description("The most RAM the clip buffer may use. Busy servers and long clips use more; when it runs out, the oldest minutes go first."),
                        new SectionHeaderSetting("Recording"),
                        new KeybindSetting("Record Key",
                                () -> cfg.memoryRecordKey, v -> cfg.memoryRecordKey = v).resetDefault(() -> defaults.memoryRecordKey).keyId("key.aurora.memory_record")
                                .description("Starts a recording, and stops and saves it. Recordings are written to disk as you play, so they can be any length."),
                        new KeybindSetting("Pause Recording Key",
                                () -> cfg.memoryPauseKey, v -> cfg.memoryPauseKey = v).resetDefault(() -> defaults.memoryPauseKey).keyId("key.aurora.memory_pause")
                                .description("Pauses the recording and resumes it. Playback skips the paused stretch."),
                        new KeybindSetting("Marker Key",
                                () -> cfg.memoryMarkerKey, v -> cfg.memoryMarkerKey = v).resetDefault(() -> defaults.memoryMarkerKey).keyId("key.aurora.memory_marker")
                                .description("Marks the moment, in recordings and in clips saved afterwards, so you can find it on the timeline."),
                        new BooleanSetting("Record When Joining",
                                () -> cfg.memoryAutoRecord, v -> cfg.memoryAutoRecord = v).resetDefault(() -> defaults.memoryAutoRecord)
                                .description("Starts a recording every time you join a world or server."),
                        new BooleanSetting("Keep Recording on Server Switch",
                                () -> cfg.memoryContinueAcrossServers, v -> cfg.memoryContinueAcrossServers = v).resetDefault(() -> defaults.memoryContinueAcrossServers)
                                .description("When a server network moves you to another server, the recording carries on as a new part instead of stopping."),
                        new BooleanSetting("Recording Indicator",
                                () -> cfg.memoryRecordingIndicator, v -> cfg.memoryRecordingIndicator = v).resetDefault(() -> defaults.memoryRecordingIndicator)
                                .description("Shows a red dot and the recorded time in the top-right corner while recording."),
                        new SectionHeaderSetting("Export"),
                        new EnumSetting<>("Video Format", com.aurora.client.memory.MemoryExportPlan.Format.class,
                                () -> cfg.memoryExportFormat, v -> cfg.memoryExportFormat = v).resetDefault(() -> defaults.memoryExportFormat)
                                .labels(f -> f.label)
                                .description("MP4, WebM and GIF use FFmpeg, which Aurora can download for you or find on your computer. GIF makes a small looping clip for sharing (no sound, at most 20 fps and 640 px wide). PNG Frames saves every frame as a picture instead."),
                        new EnumSetting<>("Resolution", com.aurora.client.memory.MemoryExportPlan.Resolution.class,
                                () -> cfg.memoryExportResolution, v -> cfg.memoryExportResolution = v).resetDefault(() -> defaults.memoryExportResolution)
                                .labels(r -> r.label)
                                .description("Size and orientation of exported videos. Window uses the game window's size; presets render at their own size and aspect ratio."),
                        new EnumSetting<>("Frame Rate", com.aurora.client.memory.MemoryExportPlan.FrameRate.class,
                                () -> cfg.memoryExportFrameRate, v -> cfg.memoryExportFrameRate = v).resetDefault(() -> defaults.memoryExportFrameRate)
                                .labels(f -> f.label)
                                .description("Frames per second of exported videos. Exports are smooth at either, however fast your computer draws the game."),
                        new EnumSetting<>("Video Quality", com.aurora.client.memory.MemoryExportPlan.Quality.class,
                                () -> cfg.memoryExportQuality, v -> cfg.memoryExportQuality = v).resetDefault(() -> defaults.memoryExportQuality)
                                .labels(q -> q.label)
                                .visibleWhen(() -> cfg.memoryExportFormat.hasQuality())
                                .description("Higher quality makes larger files."),
                        new BooleanSetting("Game Audio",
                                () -> cfg.memoryExportAudio, v -> cfg.memoryExportAudio = v).resetDefault(() -> defaults.memoryExportAudio)
                                .description("Includes Minecraft's in-game sounds and music in exports, synced to the video clock. Your speakers stay silent while an export with audio runs."),
                        new BooleanSetting("Include Interface",
                                () -> cfg.memoryExportHud, v -> cfg.memoryExportHud = v).resetDefault(() -> defaults.memoryExportHud)
                                .description("Records the clip's interface into exports: chat, the scoreboard, boss bars and titles. Aurora's own HUD, the crosshair and the replay bar stay out. Works at the Window resolution; progress shows in the window title."),
                        ButtonSetting.semantic("Get FFmpeg", "Download", () -> {
                                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                                    com.aurora.client.memory.MemoryFfmpeg.openConsent(mc, com.aurora.client.adapter.NativeUi.screen(mc), null);
                                })
                                .visibleWhen(() -> !com.aurora.client.memory.MemoryFfmpeg.hasManagedInstall())
                                .description("Download an LGPL build of FFmpeg into your game folder for MP4, WebM and GIF exports. Shows the source, size and license before downloading."),
                        ButtonSetting.semantic("Remove Downloaded FFmpeg", "Remove",
                                com.aurora.client.memory.MemoryFfmpeg::removeManaged)
                                .visibleWhen(com.aurora.client.memory.MemoryFfmpeg::hasManagedInstall)
                                .description("Deletes the FFmpeg build Aurora downloaded into aurora/ffmpeg. Leaves any FFmpeg installed elsewhere on your computer untouched."),
                        new SectionHeaderSetting("Library"),
                        ButtonSetting.semantic("Clips and Recordings", "Open", () -> {
                                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                                    com.aurora.client.adapter.NativeUi.setScreen(mc,
                                            new com.aurora.client.memory.MemoryLibraryScreen(com.aurora.client.adapter.NativeUi.screen(mc)));
                                })
                                .description("Browse, watch, rename and delete your clips and recordings."),
                        ButtonSetting.semantic("Latest Clip", "Watch", () -> {
                                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                                    com.aurora.client.memory.MemoryViewer.watchLatest(mc, com.aurora.client.adapter.NativeUi.screen(mc));
                                })
                                .description("Plays your most recently saved clip or recording. If you are in a world, it asks before leaving it."),
                        ButtonSetting.semantic("Memories Folder", "Open", () -> {
                                    java.nio.file.Path folder = com.aurora.client.memory.MemoryClips.directory();
                                    try { java.nio.file.Files.createDirectories(folder); } catch (java.io.IOException ignored) { }
                                    com.aurora.client.adapter.NativeUi.openPath(folder);
                                })
                                .description("Opens the folder your clips and recordings are in. Exported videos are in its exports folder.")
                ),
                List.of("memory"));



        // ============ SETTINGS TAB ============

        // Text (2026-11-12, after OneConfig's text editor): font, real
        // weights, modifiers and case apply wherever the Text Renderer does;
        // the shadow is the in-world HUD's (Aurora's menus never shadow text).
        addWithSettings("text_fonts",
                "Choose the font, weight and style of Aurora's text and, optionally, all of Minecraft's. Changes apply live.",
                () -> true,
                v -> {},
                List.of(
                        new EnumSetting<>("Text Renderer", AuroraConfig.TextRendererMode.class,
                                () -> cfg.textRendererMode, v -> { cfg.textRendererMode = v; persistThemeChange(); }).resetDefault(() -> defaults.textRendererMode)
                                .labels(AuroraConfig.TextRendererMode::getLabel)
                                .description("Which text uses these options: Off (Minecraft's own text everywhere), Aurora UI Only (text on Aurora's own windows, Pulsar's dashboard included — not the in-game HUD or vanilla screens), or All Text (Aurora windows, the in-game HUD and every vanilla string)."),
                        new EnumSetting<>("Font", AuroraConfig.FontType.choices(),
                                () -> cfg.activeFont == AuroraConfig.FontType.INTER_ITALIC ? AuroraConfig.FontType.INTER : cfg.activeFont,
                                v -> { cfg.activeFont = v; persistThemeChange(); }).resetDefault(() -> defaults.activeFont == AuroraConfig.FontType.INTER_ITALIC ? AuroraConfig.FontType.INTER : defaults.activeFont)
                                .labels(AuroraConfig.FontType::getLabel)
                                .description("Each name previews its font. Use Text Renderer to switch back to Minecraft text."),
                        new EnumSetting<>("Weight", AuroraConfig.TextWeight.class,
                                () -> cfg.textWeight, v -> { cfg.textWeight = v; persistThemeChange(); }).resetDefault(() -> defaults.textWeight)
                                .labels(AuroraConfig.TextWeight::getLabel)
                                .description("Choose a weight from Regular to Bold."),
                        new ToggleGroupSetting("Modifiers", List.of(
                                new ToggleGroupSetting.Toggle("Italic", () -> cfg.textItalic, v -> { cfg.textItalic = v; persistThemeChange(); }),
                                new ToggleGroupSetting.Toggle("Underline", () -> cfg.textUnderline, v -> { cfg.textUnderline = v; persistThemeChange(); })))
                                .description("Use the selected font's italic style."),
                        new SegmentedSetting<>("Case", AuroraConfig.TextCase.class,
                                () -> cfg.textCase, v -> { cfg.textCase = v; persistThemeChange(); }, AuroraConfig.TextCase::getLabel).resetDefault(() -> defaults.textCase)
                                .verbatimLabels()
                                .description("Show text as written (Aa), in capitals (AA) or in lower case (aa)."),
                        new SegmentedSetting<>("HUD Text Shadow", AuroraConfig.TextShadow.class,
                                () -> cfg.textHudShadow, v -> { cfg.textHudShadow = v; persistThemeChange(); }, AuroraConfig.TextShadow::getLabel).resetDefault(() -> defaults.textHudShadow)
                                .description("A shadow behind in-game HUD text: Minecraft's drop shadow (Normal) or a full outline (Full). Menus never shadow text."),
                        new TextPreviewSetting()
                ), List.of("text", "activeFont")).noSettingsToggle(true); // owner ruling 2026-10-30: the Text Renderer dropdown owns the scope; no master toggle

        addWithSettings("theme",
                "Customize Aurora's accent and background colors, and the opacity and blur of its surfaces.",
                () -> cfg.themeEnabled, v -> cfg.themeEnabled = v,
                List.of(
                        // An Enabled row, as every other Settings group has, instead of a switch on
                        // the group heading (council 2026-11-18: one control language per page).
                        new BooleanSetting("Enabled", () -> cfg.themeEnabled,
                                v -> { cfg.themeEnabled = v; persistThemeChange(); }).resetDefault("themeEnabled", () -> defaults.themeEnabled)
                                .description("Applies your colors below to every Aurora screen. Off uses the factory palette."),
                        new AccentSetting("Accent Color",
                                () -> cfg.themeOrDefault().accent,
                                v -> {
                                    cfg.themeOrDefault().accent = v;
                                    com.aurora.client.theme.ThemeManager.reload();
                                    persistThemeChange();
                                }).resetDefault(() -> defaults.themeOrDefault().accent)
                                .description("The color used for primary actions, selections, highlights and HUD accents. Click the swatch to open the color picker."),
                        new AccentSetting("Background Color",
                                () -> cfg.themeOrDefault().background,
                                v -> {
                                    cfg.themeOrDefault().background = v;
                                    com.aurora.client.theme.ThemeManager.reload();
                                    persistThemeChange();
                                }).resetDefault(() -> defaults.themeOrDefault().background)
                                .description("The color tint of every Aurora window. Very light colors are deepened so text stays readable. Translucency stays on Background Opacity."),
                        new SectionHeaderSetting("Surfaces"),
                        new ThemeOpacitySetting("Background Opacity",
                                () -> cfg.themeOrDefault().backgroundOpacity,
                                v -> {
                                    cfg.themeOrDefault().backgroundOpacity = v;
                                    com.aurora.client.theme.ThemeManager.reload();
                                    persistThemeChange();
                                }).resetDefault(() -> defaults.themeOrDefault().backgroundOpacity)
                                .description("How dense the tint of Aurora's windows and cards is. Lower values let more of the blurred backdrop through; Blur Radius sets how blurred it is. Drag previews the change live; release saves it."),
                        new ThemeSliderSetting("Blur Radius",
                                () -> cfg.themeOrDefault().blurRadius,
                                v -> {
                                    cfg.themeOrDefault().blurRadius = (int) Math.round(v);
                                    com.aurora.client.theme.ThemeManager.reload();
                                    persistThemeChange();
                                },
                                com.aurora.client.theme.ThemeDefinition.MIN_BLUR_RADIUS,
                                com.aurora.client.theme.ThemeDefinition.MAX_BLUR_RADIUS, 1, true).resetDefault(() -> defaults.themeOrDefault().blurRadius)
                                .valueFormatter(v -> v.intValue() <= 0 ? "Off" : v.intValue() + " px")
                                .description("How strongly the backdrop behind Aurora's glass windows and controls is blurred, in GUI pixels. Off shows the tint alone. Drag previews the change live; release saves it.")
                )).noSettingsToggle(true);

        boolean externalPoses = com.aurora.client.health.MixinHealth.stoodDown("ThirdPersonPoseMixin");
        addWithSettings("animations",
                "Adjust player poses, hand movement, item use and camera motion.",
                () -> cfg.smoothAnimationsEnabled, v -> cfg.smoothAnimationsEnabled = v,
                List.of(
                        new EnumSetting<>("Preset", new AnimationPreset[]{AnimationPreset.VANILLA,
                                AnimationPreset.CLASSIC_PVP, AnimationPreset.IMMERSIVE},
                                () -> AnimationPreset.current(cfg, externalPoses),
                                preset -> preset.apply(cfg, externalPoses))
                                .resetDefault(() -> AnimationPreset.VANILLA).labels(preset -> preset.label)
                                .description("Replace animation settings with a preset. Manual changes show as Custom."),
                        new SectionHeaderSetting("Hands & Held Items"),
                        new EnumSetting<>("Swing Curve",
                                AuroraConfig.AnimationCurve.class,
                                () -> cfg.swingAnimationCurve,
                                v -> cfg.swingAnimationCurve = v).resetDefault(() -> defaults.swingAnimationCurve)
                                .valueDescriptions(c -> switch (c) {
                                    case LINEAR -> "Vanilla swing timing.";
                                    case QUICK_STRIKE -> "Accelerate into an early strike, then ease back to rest.";
                                    case HEAVY_STRIKE -> "Build up slowly, then accelerate into a late strike.";
                                    case SINE -> "Gentle acceleration and a smooth return.";
                                    case SMOOTHSTEP -> "Soften both ends of the swing.";
                                    case QUARTIC -> "Concentrate the movement in the middle.";
                                    case QUINTIC, CUBIC_HERMITE -> "A gradual start and finish with a fast middle.";
                                    case CUBIC_OUT -> "Fast start with a longer follow-through.";
                                    case QUARTIC_OUT -> "Immediate strike with a very slow finish.";
                                }),
                        SliderSetting.of("Hand Sway",
                                () -> cfg.animHandSway,
                                v -> cfg.animHandSway = v, 0.0, 1.0, 0.05).resetDefault(() -> defaults.animHandSway).percent()
                                .description("How far your hands lag behind when you turn or look up and down. 100% is vanilla; 0% keeps them fixed to the view."),
                        new BooleanSetting("Idle Sway",
                                () -> cfg.idleSwayEnabled, v -> cfg.idleSwayEnabled = v).resetDefault("idleSwayEnabled", () -> defaults.idleSwayEnabled)
                                .description("Adds a breathing/float to your held items while standing still. Pauses during swings so it never fights the attack animation. Supports very high intensities for dramatic drift."),
                        new EnumSetting<>("Idle Sway Curve",
                                AuroraConfig.IdleSwayCurve.class,
                                () -> cfg.idleSwayCurve,
                                v -> cfg.idleSwayCurve = v).resetDefault(() -> defaults.idleSwayCurve)
                                .valueDescriptions(c -> switch (c) {
                                    case SINE_BREATH -> "Single pure sine — a gentle, even breathing motion.";
                                    case LISSAJOUS -> "Lissajous (1:2) — a smooth figure-8 / infinity path.";
                                    case SMOOTHSTEP_DRIFT -> "Cubic ease shaping — flatter at the ends, more deliberate drift.";
                                    case DOUBLE_SINE -> "Double-frequency sine — quicker, shallower wobble (nervous/twitchy).";
                                    case PENDULUM -> "Triple-harmonic pendulum — rich, organic, pendulum-like sway.";
                                    case CIRCULAR -> "Circular orbit — the item traces a clean circle (very dramatic at high intensity).";
                                })
                                .description("Movement curve shaping the idle sway oscillation. Some curves look far more dramatic at high intensity than others.")
                                .disabled(() -> !cfg.idleSwayEnabled),
                        SliderSetting.of("Idle Sway Strength",
                                () -> cfg.idleSwayStrength,
                                v -> cfg.idleSwayStrength = v, 0.0, 10.0, 0.5).resetDefault(() -> defaults.idleSwayStrength)
                                .disabled(() -> !cfg.idleSwayEnabled)
                                .description("How pronounced the idle sway is. 1.0 is a gentle breath; 5.0+ is dramatic drift. Some curves (Circular, Lissajous) shine at high values."),

                        new SectionHeaderSetting("Using & Switching Items"),
                        new SegmentedSetting<>("Eating & Drinking", AuroraConfig.EatStyle.class,
                                () -> cfg.animEatStyle, v -> { cfg.animEatStyle = v; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.animEatStyle)
                                .description("Compact keeps food and drinks low and to the side. Detailed gives bites, sips and bowl meals different first-person motions. Use time stays the same."),
                        new BooleanSetting("First-Person Brushing", () -> cfg.animFirstPersonBrush, v -> cfg.animFirstPersonBrush = v)
                                .resetDefault("animFirstPersonBrush", () -> defaults.animFirstPersonBrush)
                                .description("Sweep the brush across the block and pull it back between strokes."),
                        new BooleanSetting("First-Person Goat Horn", () -> cfg.animFirstPersonGoatHorn, v -> cfg.animFirstPersonGoatHorn = v)
                                .resetDefault("animFirstPersonGoatHorn", () -> defaults.animFirstPersonGoatHorn)
                                .description("Lift the horn as you start playing and lower it as the note ends."),
                        new SegmentedSetting<>("Block Pose", AuroraConfig.BlockStyle.class,
                                () -> cfg.animBlockStyle, v -> { cfg.animBlockStyle = v; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.animBlockStyle)
                                .description("How a sword or other non-shield item is held while blocking, on servers that let it block. Classic angles it up across your body as 1.7 and 1.8 did. Shields keep their Shield Style."),
                        new BooleanSetting("Block-Hit Swing",
                                () -> cfg.animBlockHitSwing, v -> cfg.animBlockHitSwing = v).resetDefault("animBlockHitSwing", () -> defaults.animBlockHitSwing)
                                .description("When you start blocking during a swing, the swing keeps playing over the block pose instead of stopping, as block-hitting looked in 1.7. It only shows swings that really happened."),
                        new ToggleGroupSetting("Skip Hand Dip", List.of(
                                new ToggleGroupSetting.Toggle("After Use", () -> cfg.animNoUseDip, v -> { cfg.animNoUseDip = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("On Cooldown", () -> cfg.animNoCooldownDip, v -> { cfg.animNoCooldownDip = v; AuroraConfig.save(); })))
                                .description("After Use: your hand no longer drops and rises again after placing a block or using an item. On Cooldown: the main hand stays up after an attack instead of sinking while the attack recharges. The attack cooldown itself is unchanged."),
                        new SegmentedSetting<>("Re-equip On", AuroraConfig.ReequipMode.class,
                                () -> cfg.animReequip, v -> { cfg.animReequip = v; AuroraConfig.save(); },
                                m -> m == AuroraConfig.ReequipMode.SLOT_ONLY ? "Slot Change" : "Item Change")
                                .resetDefault(() -> defaults.animReequip)
                                .description("When the main-hand item lowers and raises again. Item Change is vanilla. Slot Change re-equips whenever you change hotbar slots, even between two identical stacks, and shows count or durability changes in the same slot at once."),
                        new BooleanSetting("Hotbar Bounce", () -> cfg.hotbarBounceEnabled, v -> cfg.hotbarBounceEnabled = v).resetDefault("hotbarBounceEnabled", () -> defaults.hotbarBounceEnabled)
                                .description("Pulses the hotbar slot when a pickup adds an item or grows its stack."),

                        new SectionHeaderSetting("Camera & Body"),
                        SliderSetting.of("View Bob Amplitude",
                                () -> cfg.viewBobAmplitude,
                                v -> cfg.viewBobAmplitude = v, 0.0, 2.0, 0.1).resetDefault(() -> defaults.viewBobAmplitude).percent()
                                .description("Scales the camera head-bob strength. 100% is vanilla, 0% cancels the bob, 200% doubles it. Requires vanilla View Bobbing to be on."),
                        new BooleanSetting("Classic Damage Tilt",
                                () -> cfg.damageTiltEnabled, v -> cfg.damageTiltEnabled = v).resetDefault("damageTiltEnabled", () -> defaults.damageTiltEnabled)
                                .description("When you are hurt, the camera always rolls the same way, as in 1.7 and 1.8, instead of toward the hit."),
                        SliderSetting.of("Damage Tilt Strength",
                                () -> cfg.damageTiltStrength,
                                v -> cfg.damageTiltStrength = v, 0.0, 1.0, 0.1).resetDefault(() -> defaults.damageTiltStrength).percent()
                                .description("How far the classic tilt rolls. 100% is the full 1.8 roll; Minecraft's own Damage Tilt option still scales it.")
                                .disabled(() -> !cfg.damageTiltEnabled),
                        new ToggleGroupSetting("Player Models", List.of(
                                new ToggleGroupSetting.Toggle("1.8 Backwards Walk", () -> cfg.animRetroBackwardsWalk, v -> { cfg.animRetroBackwardsWalk = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("1.8 Sneak", () -> cfg.animClassicSneak, v -> { cfg.animClassicSneak = v; AuroraConfig.save(); })))
                                .description("Backwards Walk: players' bodies turn toward the way they walk, backwards too, with the head turning further, as in 1.8. It applies to every player you see, you included. Sneak: your own crouch keeps 1.8's taller silhouette, in third person and in your inventory. Only how models are drawn on your screen changes; hitboxes and movement are vanilla."),

                        new SectionHeaderSetting(externalPoses ? "Third Person (Not Enough Animations)" : "Third Person"),
                        new BooleanSetting("Sprinting", () -> cfg.animSprint, v -> cfg.animSprint = v)
                                .resetDefault("animSprint", () -> defaults.animSprint)
                                .description("Match arm swings and longer strides to running speed.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Swimming", () -> cfg.animSwim, v -> cfg.animSwim = v)
                                .resetDefault("animSwim", () -> defaults.animSwim)
                                .description("Alternate sweeping strokes with a flutter kick.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Elytra Gliding", () -> cfg.animGlide, v -> cfg.animGlide = v)
                                .resetDefault("animGlide", () -> defaults.animGlide)
                                .description("Shift the arms into turns and ease the legs back during flight.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Bow & Crossbow", () -> cfg.animArchery, v -> cfg.animArchery = v)
                                .resetDefault("animArchery", () -> defaults.animArchery)
                                .description("Draw a bow toward the cheek and pull a crossbow back as it charges.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Map Reading", () -> cfg.animMapReading, v -> cfg.animMapReading = v)
                                .resetDefault("animMapReading", () -> defaults.animMapReading)
                                .description("Look down at a held map. Use both hands when the other hand is empty.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Boat Rowing", () -> cfg.animRowing, v -> cfg.animRowing = v)
                                .resetDefault("animRowing", () -> defaults.animRowing)
                                .description("Follow the stroke of each paddle while steering a boat.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Ladder Climbing", () -> cfg.animLadder, v -> cfg.animLadder = v)
                                .resetDefault("animLadder", () -> defaults.animLadder)
                                .description("Alternate hand and foot placement as you climb up or down a ladder.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Eating & Drinking", () -> cfg.animConsumePose, v -> cfg.animConsumePose = v)
                                .resetDefault("animConsumePose", () -> defaults.animConsumePose)
                                .description("Raise food to the mouth for each bite and tilt the head back when drinking.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Detailed Bites & Sips", () -> cfg.animDetailedConsume, v -> cfg.animDetailedConsume = v)
                                .resetDefault("animDetailedConsume", () -> defaults.animDetailedConsume)
                                .description("Add a nod with each bite, tip drinks between sips and cradle soup or stew with a free hand. Requires Eating & Drinking.")
                                .disabled(() -> externalPoses || !cfg.animConsumePose),
                        new BooleanSetting("Brushing", () -> cfg.animBrush, v -> cfg.animBrush = v)
                                .resetDefault("animBrush", () -> defaults.animBrush)
                                .description("Sweep the brush across the block in time with each stroke.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Goat Horn", () -> cfg.animGoatHorn, v -> cfg.animGoatHorn = v)
                                .resetDefault("animGoatHorn", () -> defaults.animGoatHorn)
                                .description("Lift the horn to the mouth and lean the head back as the note sounds.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Shield Tracking", () -> cfg.animShieldTracking, v -> cfg.animShieldTracking = v)
                                .resetDefault("animShieldTracking", () -> defaults.animShieldTracking)
                                .description("Turn a raised shield with the player's gaze. The blocking angle stays vanilla.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Crawling", () -> cfg.animCrawl, v -> cfg.animCrawl = v)
                                .resetDefault("animCrawl", () -> defaults.animCrawl)
                                .description("Crawl on land with alternating arms and legs. Keep the swimming stroke in water.")
                                .disabled(() -> externalPoses),
                        new SectionFooterSetting("Inspired by Not Enough Animations.")
                ),
                java.util.List.of(
                        "smoothAnimations", "swingAnimationCurve", "swingStyle", "anim",
                        "viewBobAmplitude", "idleSway",
                        "damageTilt", "hotbarBounce"));

        // ---- Keystrokes Display ----
        addWithSettings("keystrokes",
                "A themed keystroke overlay with matching key surfaces, fine borders and soft press highlights: movement keys, mouse buttons, a CPS counter and jump/sneak inputs shown as one cohesive panel that lights up with a smooth animated accent while pressed. Popular for PvP montages, streaming, and analyzing your inputs. Fully draggable and resizable in the HUD editor.",
                () -> cfg.keystrokesEnabled, v -> cfg.keystrokesEnabled = v,
                List.of(
                        // Two groups (UI polish 2026-11-14): which keys show, then how they look.
                        new SectionHeaderSetting("Keys"),
                        new BooleanSetting("Show WASD Keys",
                                () -> cfg.keystrokesShowMovement,
                                v -> cfg.keystrokesShowMovement = v).resetDefault("keystrokesShowMovement", () -> defaults.keystrokesShowMovement)
                                .description("The W/A/S/D block, following your movement keybinds."),
                        new BooleanSetting("Show Mouse Buttons",
                                () -> cfg.keystrokesShowMouse,
                                v -> cfg.keystrokesShowMouse = v).resetDefault("keystrokesShowMouse", () -> defaults.keystrokesShowMouse)
                                .description("Left and right mouse buttons below the movement keys."),
                        new BooleanSetting("Show Middle Mouse",
                                () -> cfg.keystrokesShowMiddleMouse,
                                v -> cfg.keystrokesShowMiddleMouse = v).resetDefault("keystrokesShowMiddleMouse", () -> defaults.keystrokesShowMiddleMouse)
                                .description("Also show the middle (pick-block) mouse button.")
                                .disabled(() -> !cfg.keystrokesShowMouse),
                        new BooleanSetting("Show CPS Counter",
                                () -> cfg.keystrokesShowCps,
                                v -> cfg.keystrokesShowCps = v).resetDefault("keystrokesShowCps", () -> defaults.keystrokesShowCps)
                                .description("Rolling clicks-per-second readout under the mouse buttons (left / right, 1-second window)."),
                        new BooleanSetting("Show Spacebar",
                                () -> cfg.keystrokesShowSpacebar,
                                v -> cfg.keystrokesShowSpacebar = v).resetDefault("keystrokesShowSpacebar", () -> defaults.keystrokesShowSpacebar)
                                .description("A wide bar for the jump input."),
                        new BooleanSetting("Show Sneak/Sprint",
                                () -> cfg.keystrokesShowExtra,
                                v -> cfg.keystrokesShowExtra = v).resetDefault("keystrokesShowExtra", () -> defaults.keystrokesShowExtra)
                                .description("Sneak and sprint keys in a split row, following your keybinds."),
                        new KeyListSetting("Extra Keys",
                                () -> cfg.keystrokesExtraKeys,
                                v -> cfg.keystrokesExtraKeys = v)
                                .description("Additional keys to track (Space, Shift, hotbar or ability keys). Click \"+ Add Key\", then press a key; ESC cancels. Keys auto-arrange in rows of three."),
                        new SectionHeaderSetting("Style"),
                        new EnumSetting<>("Key Style", AuroraConfig.KeystrokesKeyStyle.class,
                                () -> cfg.keystrokesKeyStyle, v -> cfg.keystrokesKeyStyle = v).resetDefault(() -> defaults.keystrokesKeyStyle)
                                .labels(AuroraConfig.KeystrokesKeyStyle::getLabel)
                                .valueDescriptions(style -> switch (style) {
                                    case FLAT -> "Each key's text on a flat coloured background, with no outline or depth; a pressed key turns the accent color.";
                                    case KEYCAP -> "Sculpted Cherry-profile caps with sloped walls, a concave top and a soft contact shadow.";
                                }),
                        new ColorSetting("Text Color", () -> cfg.keystrokesTextColor == null ? com.aurora.client.theme.ThemeManager.color(com.aurora.client.theme.ThemeToken.ON_SURFACE) : cfg.keystrokesTextColor, v -> cfg.keystrokesTextColor = v).resetDefault(() -> cfg.keystrokesTextColor, () -> defaults.keystrokesTextColor, () -> defaults.keystrokesTextColor == null ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ON_SURFACE) : defaults.keystrokesTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new ColorSetting("Accent Color",
                                () -> cfg.keystrokesAccentColor,
                                v -> cfg.keystrokesAccentColor = v).resetDefault(() -> defaults.keystrokesAccentColor)
                                .description("The color a key turns while pressed. Defaults to following your theme accent; pick an explicit color to override it. Reset via \"Reset to defaults\"."),
                        SliderSetting.of("Panel Opacity",
                                () -> cfg.keystrokesBgOpacity,
                                v -> cfg.keystrokesBgOpacity = v, 0.0, 1.0, 0.05).resetDefault(() -> defaults.keystrokesBgOpacity).percent()
                                .description("Opacity of the backing panel only — key labels stay fully legible even at 0%."),
                        SliderSetting.of("Scale",
                                () -> {
                                    var mgr = com.aurora.client.AuroraClient.modules();
                                    var m = mgr == null ? null : mgr.get(com.aurora.client.hud.module.KeystrokesModule.ID);
                                    return m == null ? 1.0 : m.scale;
                                },
                                v -> {
                                    var mgr = com.aurora.client.AuroraClient.modules();
                                    var m = mgr == null ? null : mgr.get(com.aurora.client.hud.module.KeystrokesModule.ID);
                                    if (m != null) {
                                        m.scale = (float) Math.max(com.aurora.client.hud.module.HudModule.MIN_SCALE,
                                                Math.min(com.aurora.client.hud.module.HudModule.MAX_SCALE, v));
                                    }
                                },
                                com.aurora.client.hud.module.HudModule.MIN_SCALE,
                                com.aurora.client.hud.module.HudModule.MAX_SCALE,
                                0.1)
                                .noReset("HUD layout scale belongs to the HUD editor, not a plain config field")
                                .description("Uniform size multiplier for the whole cluster. You can also drag the module's corner in the HUD editor (Right Shift) to resize."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.keystrokesBgMode, v -> cfg.keystrokesBgMode = v).resetDefault(() -> defaults.keystrokesBgMode)
                                .description("Backdrop style behind the Keystrokes HUD module."),
                        new ColorSetting("Background Color (when Solid)",
                                () -> cfg.keystrokesBgColor, v -> cfg.keystrokesBgColor = v).resetDefault(() -> defaults.keystrokesBgColor)
                                .disabled(() -> cfg.keystrokesBgMode != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Keystrokes backdrop when Background is Solid.")
                ));

        addWithSettings("chat",
                "Enhances Minecraft's chat locally without sending any messages or packets: compact duplicate lines, local timestamps, online player chat heads, in-chat search (Ctrl+F), click-to-copy, hold-to-peek while moving, longer history, and per-server session history.",
                () -> cfg.chatEnabled, v -> cfg.chatEnabled = v,
                List.of(
                        new SectionHeaderSetting("Formatting & Readability"),
                        new BooleanSetting("Compact Duplicate Messages",
                                () -> cfg.chatCompactDuplicates,
                                v -> cfg.chatCompactDuplicates = v).resetDefault("chatCompactDuplicates", () -> defaults.chatCompactDuplicates)
                                .description("Merges repeated chat messages within the lookback window into a single line with a [xN] counter."),
                        SliderSetting.ofInt("Duplicate Lookback",
                                () -> cfg.chatCompactWindow,
                                v -> cfg.chatCompactWindow = v, 1, 50, 5).resetDefault(() -> defaults.chatCompactWindow)
                                .description("How many recent messages to scan when collapsing repeated chat lines.")
                                .disabled(() -> !cfg.chatCompactDuplicates),
                        new BooleanSetting("Timestamps",
                                () -> cfg.chatTimestampsEnabled,
                                v -> cfg.chatTimestampsEnabled = v).resetDefault("chatTimestampsEnabled", () -> defaults.chatTimestampsEnabled)
                                .description("Prepends your local wall-clock time to each incoming chat message."),
                        new EnumSetting<>("Timestamp Format",
                                AuroraConfig.ChatTimestampFormat.class,
                                () -> cfg.chatTimestampFormat,
                                v -> cfg.chatTimestampFormat = v).resetDefault(() -> defaults.chatTimestampFormat)
                                .labels(AuroraConfig.ChatTimestampFormat::getLabel)
                                .description("Choose between 24-hour (HH:mm), 24-hour with seconds (HH:mm:ss), or 12-hour (h:mm AM/PM).")
                                .disabled(() -> !cfg.chatTimestampsEnabled),
                        new BooleanSetting("Player Chat Heads",
                                () -> cfg.chatHeadsEnabled,
                                v -> cfg.chatHeadsEnabled = v).resetDefault("chatHeadsEnabled", () -> defaults.chatHeadsEnabled)
                                .description("Draws the sender's player head inline before messages sent by players currently on the server."),
                        new SectionHeaderSetting("Search, Copy & Peek"),
                        new BooleanSetting("In-Chat Search",
                                () -> cfg.chatSearchEnabled,
                                v -> cfg.chatSearchEnabled = v).resetDefault("chatSearchEnabled", () -> defaults.chatSearchEnabled)
                                .description("Adds a live search bar inside the chat screen (press Ctrl+F to focus, Escape to clear)."),
                        new BooleanSetting("Click-to-Copy Message",
                                () -> cfg.chatCopyEnabled,
                                v -> cfg.chatCopyEnabled = v).resetDefault("chatCopyEnabled", () -> defaults.chatCopyEnabled)
                                .description("Right-click or Ctrl+Left-click any chat message while chat is open to copy its clean text to your clipboard."),
                        new BooleanSetting("Chat Peek",
                                () -> cfg.chatPeekEnabled,
                                v -> cfg.chatPeekEnabled = v).resetDefault("chatPeekEnabled", () -> defaults.chatPeekEnabled)
                                .description("Hold the Chat Peek key while playing to view full focused-height chat without opening the chat screen or stopping movement."),
                        new KeybindSetting("Chat Peek Key",
                                () -> cfg.chatPeekKey,
                                v -> cfg.chatPeekKey = v).resetDefault(() -> defaults.chatPeekKey).keyId("key.aurora.chat_peek")
                                .description("Hold this key in-world to peek at full chat while keeping full movement control. Press ESC or Backspace while rebinding to clear it.")
                                .disabled(() -> !cfg.chatPeekEnabled),
                        new SectionHeaderSetting("History"),
                        SliderSetting.ofInt("Chat History Limit",
                                () -> cfg.chatHistoryLimit,
                                v -> cfg.chatHistoryLimit = v, 100, 5000, 250).resetDefault(() -> defaults.chatHistoryLimit)
                                .description("Maximum number of chat lines retained in memory (vanilla default is 100)."),
                        new BooleanSetting("Per-Server Chat History",
                                () -> cfg.chatPerServerHistory,
                                v -> cfg.chatPerServerHistory = v).resetDefault("chatPerServerHistory", () -> defaults.chatPerServerHistory)
                                .description("Saves recent chat lines per server/world locally and restores them above a session divider when you rejoin."),
                        SliderSetting.ofInt("Saved Lines Per Server",
                                () -> cfg.chatPerServerMaxSaved,
                                v -> cfg.chatPerServerMaxSaved = v, 50, 500, 50).resetDefault(() -> defaults.chatPerServerMaxSaved)
                                .description("Maximum number of chat lines stored on disk for each server or singleplayer world.")
                                .disabled(() -> !cfg.chatPerServerHistory)
                ),
                List.of("chat"));

        // ---- Former Display Settings ----
        // Decoupled input, tab list, nametags, per-sound volume, Streamer Mode
        // and server-list dragging were one catalog feature ("miscellaneous")
        // until 2026-11-23; each is now its own feature with its own fair-play
        // class, health note and reset, shown as an entry on a Settings-tab
        // page. The rows are built once and shared, so a detail screen (opened
        // from search) and the page edit the same values.
        FeatureSetting decoupledInputEnabled = new BooleanSetting("Enabled",
                () -> cfg.inputSamplingDecoupled,
                v -> cfg.inputSamplingDecoupled = v).resetDefault("inputSamplingDecoupled", () -> defaults.inputSamplingDecoupled)
                .description("Feeds your mouse movement into the game at the very top of each rendered frame — ahead of the game-tick logic, instead of at vanilla's own per-frame application point just before the world renders. On frames that run a game tick, your aim is already in place before tick decisions are made instead of landing just after. Applies the raw batch, so vanilla's cinematic-camera smoothing is bypassed while this is on.");
        FeatureSetting serverListDragEnabled = new BooleanSetting("Enabled",
                () -> cfg.serverListDragReorder,
                v -> cfg.serverListDragReorder = v).resetDefault("serverListDragReorder", () -> defaults.serverListDragReorder)
                .description("Lets you reorder servers in the Multiplayer server list by click-and-drag instead of vanilla's up/down arrow buttons. Click and hold a server, drag it to a new position, and release — the new order is saved instantly. Normal clicks still select and join servers as usual.");
        FeatureSetting tabListHideHeader = new BooleanSetting("Hide Server Header",
                () -> cfg.tabListHideHeader, v -> cfg.tabListHideHeader = v).resetDefault("tabListHideHeader", () -> defaults.tabListHideHeader)
                .description("Hides the server-supplied header banner above the multiplayer tab list.");
        FeatureSetting tabListHideFooter = new BooleanSetting("Hide Server Footer",
                () -> cfg.tabListHideFooter, v -> cfg.tabListHideFooter = v).resetDefault("tabListHideFooter", () -> defaults.tabListHideFooter)
                .description("Hides the server-supplied footer banner below the multiplayer tab list.");
        FeatureSetting tabListHideHeads = new BooleanSetting("Hide Player Heads",
                () -> cfg.tabListHideHeads, v -> cfg.tabListHideHeads = v).resetDefault("tabListHideHeads", () -> defaults.tabListHideHeads)
                .description("Hides player face icons in the tab list and reclaims their column width.");
        FeatureSetting tabListHighlightSelf = new BooleanSetting("Highlight Own Row",
                () -> cfg.tabListHighlightSelf, v -> cfg.tabListHighlightSelf = v).resetDefault("tabListHighlightSelf", () -> defaults.tabListHighlightSelf)
                .description("Tints your own row in the tab list with your theme accent so you can spot yourself instantly.");
        FeatureSetting tabListCustomBg = new BooleanSetting("Custom Background",
                () -> cfg.tabListCustomBackground, v -> cfg.tabListCustomBackground = v).resetDefault("tabListCustomBackground", () -> defaults.tabListCustomBackground)
                .description("Overrides vanilla's tab-list backdrop opacity with the slider below.");
        FeatureSetting tabListBgOpacity = SliderSetting.of("Background Opacity",
                () -> cfg.tabListBgOpacity, v -> cfg.tabListBgOpacity = v, 0.0, 1.0, 0.05).resetDefault(() -> defaults.tabListBgOpacity).percent()
                .disabled(() -> !cfg.tabListCustomBackground)
                .description("Opacity of the tab-list container and row fills. 0% removes the backing panels completely; 50% matches vanilla.");

        FeatureSetting nametagShowSelf = new BooleanSetting("Show Own Nametag (3rd Person)",
                () -> cfg.nametagStyleShowSelf, v -> cfg.nametagStyleShowSelf = v).resetDefault("nametagStyleShowSelf", () -> defaults.nametagStyleShowSelf)
                .description("Renders your own nametag above your head in third-person camera views (F5).");
        FeatureSetting nametagTextShadow = new BooleanSetting("Text Shadow",
                () -> cfg.nametagStyleTextShadow, v -> cfg.nametagStyleTextShadow = v).resetDefault("nametagStyleTextShadow", () -> defaults.nametagStyleTextShadow)
                .description("Draws a drop shadow behind floating nametag text for extra readability, especially with low background opacity.");
        FeatureSetting nametagCustomBg = new BooleanSetting("Custom Background",
                () -> cfg.nametagStyleCustomBackground, v -> cfg.nametagStyleCustomBackground = v).resetDefault("nametagStyleCustomBackground", () -> defaults.nametagStyleCustomBackground)
                .description("Overrides vanilla's nametag background box opacity instead of using Minecraft's global Text Background Opacity.");
        FeatureSetting nametagBgOpacity = SliderSetting.of("Background Opacity",
                () -> cfg.nametagStyleBgOpacity, v -> cfg.nametagStyleBgOpacity = v, 0.0, 1.0, 0.05).resetDefault(() -> defaults.nametagStyleBgOpacity).percent()
                .disabled(() -> !cfg.nametagStyleCustomBackground)
                .description("Opacity of the dark plate behind floating nametags. 0% hides the box completely; 25% matches vanilla.");
        FeatureSetting nametagScale = SliderSetting.of("Nametag Scale",
                () -> cfg.nametagStyleScale, v -> cfg.nametagStyleScale = v, 0.5, 2.0, 0.1).resetDefault(() -> defaults.nametagStyleScale)
                .valueFormatter(v -> String.format(java.util.Locale.ROOT, "%.1fx", v))
                .description("Uniform size multiplier for floating entity and player nametags.");

        FeatureSetting soundVolumesEnabled = new BooleanSetting("Enabled",
                () -> cfg.soundVolumesEnabled, v -> cfg.soundVolumesEnabled = v).resetDefault("soundVolumesEnabled", () -> defaults.soundVolumesEnabled)
                .description("Enables per-sound volume attenuation (0–100% only; sounds can be lowered or muted, never boosted above vanilla).");
        FeatureMetadata soundMixerMeta = new FeatureMetadata(
                "sound_volume_mixer",
                "Sound Volume Mixer",
                "Lower or mute individual Minecraft sounds (0–100% attenuation only). Search any sound id or adjust recently played sounds.",
                () -> cfg.soundVolumesEnabled,
                v -> cfg.soundVolumesEnabled = v,
                List.of(new SoundVolumeSetting()),
                List.of("soundVolumes"));
        FeatureSetting openSoundMixer = ButtonSetting.semantic("Open Sound Volume Mixer…",
                () -> {
                    var mc = net.minecraft.client.Minecraft.getInstance();
                    if (mc != null) {
                        com.aurora.client.adapter.NativeUi.setScreen(mc,
                                FeatureDetailScreen.destination(com.aurora.client.adapter.NativeUi.screen(mc), soundMixerMeta));
                    }
                })
                .disabled(() -> !cfg.soundVolumesEnabled)
                .description(() -> {
                    int n = cfg.soundVolumes == null ? 0 : cfg.soundVolumes.size();
                    return n == 0
                            ? "Search every Minecraft sound and lower or mute noisy ones (0–100% only)."
                            : n + (n == 1 ? " sound currently attenuated." : " sounds currently attenuated.");
                });
        FeatureSetting clearSoundOverrides = ButtonSetting.semantic("Reset All Sound Overrides", "Reset",
                () -> {
                    if (cfg.soundVolumes != null) cfg.soundVolumes.clear();
                    AuroraConfig.save();
                }).destructive()
                .disabled(() -> cfg.soundVolumes == null || cfg.soundVolumes.isEmpty())
                .description("Restores every customized sound back to 100% vanilla volume.");

        FeatureSetting streamerModeEnabled = new BooleanSetting("Enabled",
                () -> cfg.streamerModeEnabled,
                v -> cfg.streamerModeEnabled = v).resetDefault("streamerModeEnabled", () -> defaults.streamerModeEnabled)
                .description("Master switch for Streamer Mode. Masks identifying details on your screen without affecting what the game sends to servers.");
        FeatureSetting streamerHideOwnName = new BooleanSetting("Hide Own Name",
                () -> cfg.streamerHideOwnName,
                v -> cfg.streamerHideOwnName = v).resetDefault("streamerHideOwnName", () -> defaults.streamerHideOwnName)
                .description("Replaces your Minecraft username with your chosen alias on the title screen, tab list, chat, and nametag.")
                .disabled(() -> !cfg.streamerModeEnabled);
        FeatureSetting streamerSelfAlias = new TextSetting("Own Alias",
                () -> cfg.streamerSelfAlias,
                v -> cfg.streamerSelfAlias = v).resetDefault(() -> defaults.streamerSelfAlias)
                .placeholder("You")
                .maxLength(com.aurora.client.util.StreamerPrivacy.MAX_ALIAS_LENGTH)
                .description("Replacement name shown in place of your username while Hide Own Name is enabled.")
                .disabled(() -> !cfg.streamerModeEnabled || !cfg.streamerHideOwnName);
        FeatureSetting streamerHideOwnSkin = new BooleanSetting("Hide Own Skin",
                () -> cfg.streamerHideOwnSkin,
                v -> cfg.streamerHideOwnSkin = v).resetDefault("streamerHideOwnSkin", () -> defaults.streamerHideOwnSkin)
                .description("Replaces your own player skin with the default Steve skin in-world, in the tab list, and on the title screen.")
                .disabled(() -> !cfg.streamerModeEnabled);
        FeatureSetting streamerHideServerAddress = new BooleanSetting("Hide Server Address",
                () -> cfg.streamerHideServerAddress,
                v -> cfg.streamerHideServerAddress = v).resetDefault("streamerHideServerAddress", () -> defaults.streamerHideServerAddress)
                .description("Masks server IP fields on Direct Connection and Edit Server screens, redacts connecting status addresses, hides raw IP titles in the server list, and redacts server addresses in chat.")
                .disabled(() -> !cfg.streamerModeEnabled);
        FeatureSetting streamerHideCoords = new BooleanSetting("Hide Coordinates",
                () -> cfg.streamerHideCoords,
                v -> cfg.streamerHideCoords = v).resetDefault("streamerHideCoords", () -> defaults.streamerHideCoords)
                .description("Hides XYZ, chunk coordinates, relative height, and minimap coordinates from Aurora's Info HUD and Minimap while streaming.")
                .disabled(() -> !cfg.streamerModeEnabled);
        FeatureSetting streamerHideOtherNames = new BooleanSetting("Hide Opponent Names",
                () -> cfg.streamerHideOtherNames,
                v -> cfg.streamerHideOtherNames = v).resetDefault("streamerHideOtherNames", () -> defaults.streamerHideOtherNames)
                .description("Replaces other players' nametags, tab-list names, and chat mentions with customizable anonymous labels.")
                .disabled(() -> !cfg.streamerModeEnabled);
        FeatureSetting streamerOpponentLabel = new TextSetting("Opponent Nametag",
                () -> cfg.streamerOpponentLabel,
                v -> cfg.streamerOpponentLabel = v).resetDefault(() -> defaults.streamerOpponentLabel)
                .placeholder("Opponent")
                .maxLength(com.aurora.client.util.StreamerPrivacy.MAX_ALIAS_LENGTH)
                .description("Custom label prefix shown for other players while Hide Opponent Names is enabled (for example, Opponent, Player, or Rival).")
                .disabled(() -> !cfg.streamerModeEnabled || !cfg.streamerHideOtherNames);
        FeatureSetting streamerOpponentNumbered = new BooleanSetting("Number Opponents",
                () -> cfg.streamerOpponentNumbered,
                v -> cfg.streamerOpponentNumbered = v).resetDefault("streamerOpponentNumbered", () -> defaults.streamerOpponentNumbered)
                .description("Appends a consistent per-session number to each masked opponent (Opponent 1, Opponent 2, ...) so you can still tell players apart.")
                .disabled(() -> !cfg.streamerModeEnabled || !cfg.streamerHideOtherNames);
        FeatureSetting streamerOpponentColorEnabled = new BooleanSetting("Custom Opponent Color",
                () -> cfg.streamerOpponentColorEnabled,
                v -> cfg.streamerOpponentColorEnabled = v).resetDefault("streamerOpponentColorEnabled", () -> defaults.streamerOpponentColorEnabled)
                .description("Applies a custom text color to masked opponent nametags and tab-list names.")
                .disabled(() -> !cfg.streamerModeEnabled || !cfg.streamerHideOtherNames);
        FeatureSetting streamerOpponentColor = new ColorSetting("Opponent Tag Color",
                () -> cfg.streamerOpponentColor,
                v -> cfg.streamerOpponentColor = v).resetDefault(() -> defaults.streamerOpponentColor)
                .description("Text color used for masked opponent nametags when Custom Opponent Color is enabled.")
                .disabled(() -> !cfg.streamerModeEnabled || !cfg.streamerHideOtherNames || !cfg.streamerOpponentColorEnabled);
        // A page entry's rows carry each switch, so these entries draw no header
        // toggle and no detail link (pageGroup), exactly as their groups did; the
        // getter, setter and detail screen remain for search and the GUI audit.
        addWithSettings("decoupled_input",
                "Applies mouse movement at the very start of each frame, so the view follows the mouse one step sooner.",
                () -> cfg.inputSamplingDecoupled, v -> cfg.inputSamplingDecoupled = v,
                List.of(decoupledInputEnabled),
                List.of("inputSamplingDecoupled"))
                .noSettingsToggle(true).pageGroup(true);
        addWithSettings("tab_list",
                "Cleans up and restyles the multiplayer player list.",
                () -> cfg.tabListHideHeader || cfg.tabListHideFooter || cfg.tabListHideHeads
                        || cfg.tabListHighlightSelf || cfg.tabListCustomBackground,
                v -> {
                    if (!v) {
                        cfg.tabListHideHeader = false;
                        cfg.tabListHideFooter = false;
                        cfg.tabListHideHeads = false;
                        cfg.tabListHighlightSelf = false;
                        cfg.tabListCustomBackground = false;
                    }
                },
                List.of(tabListHideHeader, tabListHideFooter, tabListHideHeads,
                        tabListHighlightSelf, tabListCustomBg, tabListBgOpacity),
                List.of("tabList"))
                .noSettingsToggle(true).pageGroup(true);
        addWithSettings("nametags",
                "Your own nametag in third person, and the scale, shadow and background of floating nametags.",
                () -> cfg.nametagStyleShowSelf || cfg.nametagStyleTextShadow || cfg.nametagStyleCustomBackground
                        || Math.abs(cfg.nametagStyleScale - 1.0) > 1e-4,
                v -> {
                    if (!v) {
                        cfg.nametagStyleShowSelf = false;
                        cfg.nametagStyleTextShadow = false;
                        cfg.nametagStyleCustomBackground = false;
                        cfg.nametagStyleScale = 1.0;
                    }
                },
                List.of(nametagShowSelf, nametagTextShadow, nametagCustomBg, nametagBgOpacity, nametagScale),
                List.of("nametagStyle"))
                .noSettingsToggle(true).pageGroup(true);
        boolean modernUi = com.aurora.client.health.MixinHealth.stoodDown("TextEditingMixin");
        addWithSettings("text_editing",
                "Choose how single-line fields handle characters, words and editing shortcuts.",
                () -> cfg.textEditingUnicode || cfg.textEditingUndo,
                v -> { cfg.textEditingUnicode = v; cfg.textEditingUndo = v; },
                List.of(new BooleanSetting("Unicode Navigation",
                        () -> cfg.textEditingUnicode, v -> cfg.textEditingUnicode = v)
                        .resetDefault("textEditingUnicode", () -> defaults.textEditingUnicode)
                        .disabled(() -> modernUi)
                        .description(modernUi ? "Modern UI handles text navigation."
                                : "Move, select and delete whole emoji and accented letters. Ctrl+arrows follow word boundaries. Slash commands keep Minecraft's word shortcuts."),
                        new BooleanSetting("Undo in Minecraft Fields",
                                () -> cfg.textEditingUndo, v -> cfg.textEditingUndo = v)
                                .resetDefault("textEditingUndo", () -> defaults.textEditingUndo)
                                .disabled(() -> modernUi)
                                .description(modernUi ? "Modern UI handles undo and redo."
                                        : "Extend Aurora's Ctrl+Z and Ctrl+Y shortcuts to single-line fields like chat drafts and anvil names. Ctrl+Shift+Z also redoes.")),
                List.of("textEditing"))
                .noSettingsToggle(true).pageGroup(true);
        addWithSettings("sound_volumes",
                "Lower or mute individual Minecraft sounds (0–100% attenuation only).",
                () -> cfg.soundVolumesEnabled, v -> cfg.soundVolumesEnabled = v,
                List.of(soundVolumesEnabled, openSoundMixer, clearSoundOverrides),
                List.of("soundVolumes"))
                .noSettingsToggle(true).pageGroup(true);
        addWithSettings("streamer_mode",
                "Masks your username, skin, coordinates and server address on your screen, and can replace other players' names with labels.",
                () -> cfg.streamerModeEnabled, v -> cfg.streamerModeEnabled = v,
                List.of(streamerModeEnabled, streamerHideOwnName, streamerSelfAlias,
                        streamerHideOwnSkin, streamerHideServerAddress, streamerHideCoords,
                        streamerHideOtherNames, streamerOpponentLabel, streamerOpponentNumbered,
                        streamerOpponentColorEnabled, streamerOpponentColor),
                List.of("streamer"))
                .noSettingsToggle(true).pageGroup(true);
        addWithSettings("server_list",
                "Reorder servers in the Multiplayer list by dragging them.",
                () -> cfg.serverListDragReorder, v -> cfg.serverListDragReorder = v,
                List.of(serverListDragEnabled),
                List.of("serverListDragReorder"))
                .noSettingsToggle(true).pageGroup(true);

        // Client optimizations Aurora owns (ADR 0009). Only the switches
        // with a visible trade-off have rows; the rest are config-only
        // perf* gates that ship on.
        FeatureSetting debugEntryCache = new BooleanSetting("Update F3 at Tick Rate",
                () -> cfg.perfDebugEntryCache, v -> cfg.perfDebugEntryCache = v).resetDefault("perfDebugEntryCache", () -> defaults.perfDebugEntryCache)
                .description("Updates the lines of the F3 debug screen 20 times a second, as often as the game itself changes, instead of on every frame. Raises the frame rate while F3 is open; values such as your coordinates update in steps of a game tick.");
        FeatureSetting minimapRefreshCap = new BooleanSetting("Cap Minimap Redraws",
                () -> cfg.perfMinimapRefreshCap, v -> cfg.perfMinimapRefreshCap = v).resetDefault("perfMinimapRefreshCap", () -> defaults.perfMinimapRefreshCap)
                .description("While you move or turn, the minimap redraws its terrain at most 60 times a second instead of on every frame, which saves time at high frame rates. Markers stay lined up with the terrain. On screens faster than 60 Hz the terrain scrolls in small steps.");
        addWithSettings("performance",
                "Loading, caching and drawing optimizations. Most are always on; the switches here are the ones you might notice.",
                () -> cfg.perfDebugEntryCache || cfg.perfMinimapRefreshCap,
                v -> {
                    cfg.perfDebugEntryCache = v;
                    cfg.perfMinimapRefreshCap = v;
                },
                List.of(debugEntryCache, minimapRefreshCap),
                List.of("perf"));

        // Settings-tab switches are Enabled rows, like every other page entry
        // (council 2026-11-18: one control language per page), not header toggles.
        addWithSettings("gradient_dither",
                "Smooths the color bands in skies, sunsets, fog, underwater views, clouds and dark scenes by adding a fine, fixed pattern of less than one color step. Average colors are unchanged, and menus and the HUD are never touched. Turns itself off while an Iris shader pack is active.",
                () -> cfg.gradientDither, v -> cfg.gradientDither = v,
                List.of(new BooleanSetting("Enabled", () -> cfg.gradientDither, v -> cfg.gradientDither = v)
                        .resetDefault("gradientDither", () -> defaults.gradientDither)
                        .description("Adds a fine, fixed pattern of less than one color step that hides banding in skies, fog and dark scenes. Off while an Iris shader pack is active.")),
                List.of("gradientDither"))
                .noSettingsToggle(true).pageGroup(true);

        addWithSettings("smooth_fog",
                "Replaces Minecraft's linear distance fog with a smooth S-curve over the exact same start and end distances, softening harsh fog edges on terrain, sky, clouds and entities. Composes with Gradient Dithering and turns itself off while an Iris shader pack is active.",
                () -> cfg.smoothFog, v -> cfg.smoothFog = v,
                List.of(new BooleanSetting("Enabled", () -> cfg.smoothFog, v -> cfg.smoothFog = v)
                        .resetDefault("smoothFog", () -> defaults.smoothFog)
                        .description("Fades distance fog in along a smooth curve over the same start and end distances. Off while an Iris shader pack is active.")),
                List.of("smoothFog"))
                .noSettingsToggle(true).pageGroup(true);

        // The Settings tab's pages, built from the features registered above.
        SettingsPages.build(new SettingsPages.FeatureRows(debugEntryCache, minimapRefreshCap), defaults);

    }



    /** Boolean row bound to one Better Hitreg {@code Toggle} (raw stored value, not the master-gated read). */
    private static BooleanSetting hitregToggle(com.aurora.client.hitreg.settings.Toggle toggle, String label, BooleanSupplier defaultValue) {
        return new BooleanSetting(label, toggle::get, toggle::set).resetDefault(defaultValue::getAsBoolean);
    }

    /**
     * The feature's name and tab come from {@link FeatureCatalog}, the one
     * list of features; this class adds only the description and settings UI.
     */
    private static List<FeatureMetadata> bucketFor(FeatureCatalog.Feature feature) {
        return feature.tab() == FeatureCatalog.Tab.SETTINGS ? SETTINGS : MODULES;
    }

    private static void add(String id, String description, BooleanSupplier getter, Consumer<Boolean> setter) {
        FeatureCatalog.Feature feature = FeatureCatalog.require(id);
        bucketFor(feature).add(new FeatureMetadata(id, feature.name(), description, getter, setter));
    }

    /** Converts a particle registry path like {@code "dripping_water"}
     *  into a display label like {@code "Dripping Water"}. */
    private static String humanizeParticleId(String path) {
        StringBuilder sb = new StringBuilder(path.length());
        boolean upper = true;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '_') {
                sb.append(' ');
                upper = true;
            } else if (upper) {
                sb.append(Character.toUpperCase(c));
                upper = false;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static FeatureMetadata addWithSettings(String id, String description,
                                        BooleanSupplier getter, Consumer<Boolean> setter,
                                        List<FeatureSetting> settings) {
        FeatureCatalog.Feature feature = FeatureCatalog.require(id);
        FeatureMetadata meta = new FeatureMetadata(id, feature.name(), description, getter, setter,
                new ArrayList<>(settings));
        bucketFor(feature).add(meta);
        return meta;
    }

    /**
     * Variant that lets the caller specify explicit reset-prefixes for
     * combined features whose underlying config fields don't share a
     * single camelCase prefix derived from the feature id.
     */
    private static FeatureMetadata addWithSettings(String id, String description,
                                        BooleanSupplier getter, Consumer<Boolean> setter,
                                        List<FeatureSetting> settings,
                                        List<String> resetPrefixes) {
        FeatureCatalog.Feature feature = FeatureCatalog.require(id);
        FeatureMetadata meta = new FeatureMetadata(id, feature.name(), description, getter, setter,
                new ArrayList<>(settings), resetPrefixes);
        bucketFor(feature).add(meta);
        return meta;
    }

    /**
     * Every registered feature across both tabs, modules first then
     * settings. Id lookups by callers that should not care which tab a
     * feature lives on (e.g. the dev harness) use this.
     */
    public static List<FeatureMetadata> all() {
        List<FeatureMetadata> out = new ArrayList<>(MODULES);
        out.addAll(SETTINGS);
        return out;
    }

    /**
     * Persists a theme edit to BOTH the main config and the active profile's
     * snapshot. Theme fields are profile-scoped: without the profile sync, a
     * change saved to aurora.json alone is silently reverted by the profile's
     * stale snapshot on the next startup or profile apply (the "I turned it
     * on and it was off again" failure mode once seen with a past theme toggle).
     */
    private static void persistThemeChange() {
        try {
            AuroraConfig.save();
        } catch (Throwable t) {
            AuroraClient.LOGGER.warn("[Theme] failed to save config after theme change", t);
        }
        try {
            ProfileManager.getInstance().saveCurrent();
        } catch (Throwable t) {
            AuroraClient.LOGGER.warn("[Theme] failed to sync active profile after theme change", t);
        }
    }
}
