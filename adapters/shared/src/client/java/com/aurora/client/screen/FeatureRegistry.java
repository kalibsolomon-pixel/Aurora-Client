package com.aurora.client.screen;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.InfoHud;
import com.aurora.client.config.AnimationPreset;
import com.aurora.client.config.CrosshairSettings;
import com.aurora.client.config.MemorySettings;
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
 *       theme, input, tab list, sound and the
 *       server list. The tab draws them as {@link #settingsPages() pages}
 *       behind sub-tabs ({@link SettingsPages}) rather than one entry per
 *       feature.</li>
 * </ul>
 */
public final class FeatureRegistry {

    private enum Playtime { OFF, WORLD, TOTAL }
    private enum ThirdPersonEating { VANILLA, CLASSIC, DETAILED }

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

    private enum PlaybackSource { DESKTOP, LOCAL_FILES }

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

    static ButtonSetting jump(String label, String id, String rowLabel) {
        return mappingAction(label, "Open " + label, parent -> {
            var target = new FeatureDetailScreen(parent, find(id));
            target.revealMatch(rowLabel, rowLabel);
            com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), target);
        });
    }

    static ButtonSetting pageLink(String label, String page, String section) {
        return mappingAction(label, "Open " + page, parent -> {
            var target = (FeatureDetailScreen) new SplitMenu(parent).settings(page);
            target.revealMatch(section, section);
            com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), target);
        });
    }

    private static String skyState(AuroraConfig cfg) {
        if (!cfg.overlaysEnabled) return "Overlays off · preview only";
        var level = net.minecraft.client.Minecraft.getInstance().level;
        if (level == null) return "Preview only · join a world to see the sky";
        long ticks = cfg.localTimeEnabled ? cfg.localTimeTicks
                : Math.floorMod(com.aurora.client.adapter.NativeGame.dayTime(level), 24000);
        if (cfg.customSkyNightOnly && ticks < 12000) return "Appears at dusk";
        if (cfg.reducedMotion) return "Drift paused by Reduced Motion";
        return cfg.customSkySpeed == 0 ? "Still" : "Drift on";
    }

    private enum FireMode { HIDE, ADJUST }
    private enum DeathRetention { LATEST, KEEP }

    private static ButtonSetting mapLink(String feature, String name, String setting, BooleanSupplier state) {
        return mappingAction(name + " · " + setting, "", parent -> {
            var page = new FeatureDetailScreen(parent, find(feature));
            page.revealMatch(setting, setting);
            com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), page);
        }).description(() -> state.getAsBoolean() ? "On" : "Off");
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
                        new SectionHeaderSetting("Map"),
                        mappingAction("Open World Map", "Shift-click a waypoint to navigate. Press D to center it or P to follow yourself.", screen ->
                                com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), new com.aurora.client.worldmap.screen.WorldMapScreen(screen)))
                                .disabled(() -> net.minecraft.client.Minecraft.getInstance().level == null || !cfg.worldMapEnabled),
                        new KeybindSetting("Open Key",
                                () -> cfg.worldMapKey, v -> cfg.worldMapKey = v).resetDefault(() -> defaults.worldMapKey).keyId("key.aurora.world_map")
                                .description("Opens the full-screen world map. Drag to pan, scroll to zoom, and switch dimensions from the toolbar. Press ESC or Backspace while rebinding to clear it."),
                        new BooleanSetting("Waypoint Names", () -> cfg.worldMapShowWaypointNames,
                                v -> cfg.worldMapShowWaypointNames = v).resetDefault("worldMapShowWaypointNames", () -> defaults.worldMapShowWaypointNames)
                                .description("Shows waypoint names next to markers on the world map."),
                        new StatusRow("Minimap markers", () -> cfg.minimapShowWaypoints ? "On" : "Off"),
                        mapLink("minimap", "Minimap", "Show Waypoints", () -> cfg.minimapShowWaypoints),
                        mappingAction("Waypoint Settings", "Visibility, in-world markers and automatic death locations.", screen ->
                                com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), new FeatureDetailScreen(screen, find("waypoints")))),
                        new SectionHeaderSetting("Performance & Data"),
                        new SectionFooterSetting("World Map and Minimap share terrain. Capture continues while either map needs it."),
                        SliderSetting.ofInt("Capture Speed",
                                () -> cfg.worldMapCaptureBudget, v -> cfg.worldMapCaptureBudget = v, 1, 8).resetDefault(() -> defaults.worldMapCaptureBudget)
                                .description("Maximum chunks captured per tick for both maps (default 2). Higher values fill new terrain faster at a small frame-time cost."),
                        SliderSetting.ofInt("Region Cache",
                                () -> cfg.worldMapCacheRegions, v -> cfg.worldMapCacheRegions = v, 8, 192, 8).resetDefault(() -> defaults.worldMapCacheRegions)
                                .description("Each region uses about 2 MB per dimension. Changes take effect on the next world load."),
                        mappingAction("Import Old Map Data", "Copy terrain and waypoints from older world-name folders. Originals stay intact.", screen ->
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
                        new WorldSample(WorldSample.Mode.LIGHT),
                        SliderSetting.ofInt("Brightness",
                                () -> cfg.fullBrightGamma,
                                v -> cfg.fullBrightGamma = v, 100, 1500, 50).resetDefault(() -> defaults.fullBrightGamma)
                                .valueFormatter(v -> Math.round(v) + "%")
                                .description("How much darkness is lifted. 100% is vanilla Bright; most players prefer 500–1000% to light up caves without washing out contrast.")
                ));

        addWithSettings("visual_effects",
                "Adjust motion blur and color saturation in the world while keeping menus and the HUD sharp.",
                () -> cfg.visualEffectsEnabled, v -> cfg.visualEffectsEnabled = v,
                List.of(
                        new WorldSample(WorldSample.Mode.MOTION),
                        SliderSetting.of("Motion Blur",
                                () -> cfg.motionBlurStrength,
                                v -> cfg.motionBlurStrength = v, 0.0, 0.85, 0.05).resetDefault(() -> defaults.motionBlurStrength)
                                .valueFormatter(v -> v <= 0.001 ? "Off" : Math.round(v * 100.0) + "%")
                                .description("Smooth motion blur on the world only — HUD and menus stay sharp. Off has zero cost."),
                        new EnumSetting<>("Blur Type", AuroraConfig.MotionBlurType.class,
                                () -> cfg.motionBlurType, v -> cfg.motionBlurType = v)
                                .resetDefault(() -> defaults.motionBlurType)
                                .labels(type -> switch (type) {
                                    case CLASSIC -> "Classic";
                                    case DIRECTIONAL -> "Directional";
                                    case FRAME_BLEND -> "Frame Blend";
                                    case NATURAL -> "Natural";
                                    case HYBRID -> "Hybrid";
                                })
                                .description("Choose how motion looks in the world. Memory export blur is separate."),
                        new SectionFooterSetting("", () -> switch (cfg.motionBlurType) {
                            case CLASSIC -> "Higher intensity makes trails last longer behind moving objects.";
                            case DIRECTIONAL -> "Higher intensity spreads blur farther along camera turns. Stop turning and the view clears.";
                            case FRAME_BLEND -> "Higher intensity shows more of the previous frame. At 85%, both frames count equally.";
                            case NATURAL -> "Higher intensity smooths motion over a longer time. Trails fade faster at sharp edges.";
                            case HYBRID -> "Higher intensity widens blur on camera turns and lengthens the short trails behind moving objects.";
                        }),
                        new BooleanSetting("Keep Hands Sharp", () -> cfg.motionBlurKeepHandsSharp,
                                v -> cfg.motionBlurKeepHandsSharp = v)
                                .resetDefault(() -> defaults.motionBlurKeepHandsSharp)
                                .description("Keep both hands and held items clear in first person with any blur type."),
                        new WorldSample(WorldSample.Mode.COLOR),
                        SliderSetting.of("Color Saturation",
                                () -> cfg.colorSaturation,
                                v -> cfg.colorSaturation = v, 0.0, 2.0, 0.1).resetDefault(() -> defaults.colorSaturation).percent()
                                .description("World color vibrance from 0% (grayscale) through 100% (vanilla) up to 200% (vivid). Leaves HUD and menus untouched.")
                ), List.of("visualEffects", "motionBlur", "colorSaturation"));

        addWithSettings("overlays",
                "Adjust fire, shield position and tint, fog, liquid clarity, time, weather and skies. Switch off to pause all overrides.",
                () -> cfg.overlaysEnabled, v -> cfg.overlaysEnabled = v,
                List.of(
                        mappingAction("Sky & Weather", "Skybox, Northern Lights, Sunset and local weather", screen -> {
                            if (screen instanceof FeatureDetailScreen detail) detail.revealMatch("Sky Style", null);
                        }),
                        new SectionHeaderSetting("Sky & Weather"),
                        new EnumSetting<>("Sky Style",
                                AuroraConfig.CustomSkyMode.class,
                                () -> cfg.customSkyMode,
                                v -> cfg.customSkyMode = v).resetDefault(() -> defaults.customSkyMode)
                                .labels(m -> switch (m) {
                                    case VANILLA -> "Vanilla";
                                    case CLEAR_DAY -> "Clear Day";
                                    case SUNSET -> "Sunset";
                                    case AURORA_NIGHT -> "Aurora Sky";
                                    case CUSTOM_COLOR -> "Custom Color";
                                })
                                .valueDescriptions(m -> switch (m) {
                                    case VANILLA -> "Vanilla sky and horizon colors.";
                                    case CLEAR_DAY -> "Clean azure daytime sky.";
                                    case SUNSET -> "Warm amber-coral sunset sky with horizon glow.";
                                    case AURORA_NIGHT -> "Northern lights over a starry sky. Choose a palette and adjust the glow below.";
                                    case CUSTOM_COLOR -> "Uses the Custom Sky Color selected below.";
                                }),
                        new AuroraPreviewSetting(cfg)
                                .visibleWhen(() -> cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT),
                        new StatusRow("Night preview", () -> skyState(cfg))
                                .visibleWhen(() -> cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT),
                        new SectionFooterSetting("Turning on Overlays activates all your saved overrides, including fire, fog and shields.")
                                .visibleWhen(() -> !cfg.overlaysEnabled),
                        mappingAction("Overlays switch", "Return to the switch in the header", screen -> {
                            if (screen instanceof FeatureDetailScreen detail) detail.focusMaster();
                        }).visibleWhen(() -> !cfg.overlaysEnabled),
                        new BooleanSetting("Night Only", () -> cfg.customSkyNightOnly, v -> cfg.customSkyNightOnly = v)
                                .resetDefault("customSkyNightOnly", () -> defaults.customSkyNightOnly)
                                .visibleWhen(() -> cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT)
                                .description("Fade in at dusk and out at dawn. Turn off to keep the night sky all day."),
                        new SegmentedSetting<>("Palette", AuroraConfig.AuroraPalette.class,
                                () -> cfg.customSkyPalette, v -> { cfg.customSkyPalette = v; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.customSkyPalette)
                                .description("Choose emerald and violet, icy blue, or pink and purple lights.")
                                .visibleWhen(() -> cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT),
                        new SegmentedSetting<>("Sky Quality", AuroraConfig.AuroraQuality.class,
                                () -> cfg.customSkyQuality, v -> { cfg.customSkyQuality = v; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.customSkyQuality)
                                .description("Low draws one curtain. High adds depth and fine rays. Ultra adds a third layer.")
                                .visibleWhen(() -> cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT),
                        new SectionFooterSetting("Quality", () -> switch (cfg.customSkyQuality) {
                            case LOW -> "One curtain · lightest GPU load";
                            case HIGH -> "Two curtains for extra depth";
                            case ULTRA -> "Three layers · highest GPU load";
                        }).visibleWhen(() -> cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT),
                        SliderSetting.of("Aurora Glow", () -> cfg.customSkyBrightness,
                                v -> cfg.customSkyBrightness = v, 0, 2, 0.05).resetDefault(() -> defaults.customSkyBrightness)
                                .valueFormatter(v -> Math.round(v * 100) + "%")
                                .visibleWhen(() -> cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT)
                                .description("Brighten or dim the northern lights independently of the stars."),
                        SliderSetting.of("Drift Speed", () -> cfg.customSkySpeed,
                                v -> cfg.customSkySpeed = v, 0, 2, 0.1).resetDefault(() -> defaults.customSkySpeed)
                                .valueFormatter(v -> v == 0 ? "Still" : Math.round(v * 100) + "%")
                                .visibleWhen(() -> cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT && !cfg.reducedMotion)
                                .description("Set to zero to freeze the lights. Reduced Motion also keeps them still."),
                        new ColorSetting("Custom Sky Color",
                                () -> cfg.customSkyColor,
                                v -> cfg.customSkyColor = v).resetDefault(() -> defaults.customSkyColor)
                                .visibleWhen(() -> cfg.customSkyMode == AuroraConfig.CustomSkyMode.CUSTOM_COLOR)
                                .description("Solid sky color used when Sky Style is set to Custom Color."),
                        new SectionHeaderSetting("Time & Weather"),
                        new SectionFooterSetting("Only your view changes. Server time, weather and gameplay stay the same."),
                        new BooleanSetting("Custom Time",
                                () -> cfg.localTimeEnabled,
                                v -> cfg.localTimeEnabled = v).resetDefault("localTimeEnabled", () -> defaults.localTimeEnabled)
                                .description("Locks your sky and lighting to a fixed time of day on your screen only. Off in a fresh install."),
                        SliderSetting.ofInt("Time of Day",
                                () -> cfg.localTimeTicks,
                                v -> cfg.localTimeTicks = v, 0, 23500, 500).resetDefault(() -> defaults.localTimeTicks)
                                .valueFormatter(v -> {
                                    int t = v.intValue();
                                    // The readout shares a half-width row with the track.
                                    return switch (t) {
                                        case 0 -> "Sunrise";
                                        case 6000 -> "Noon";
                                        case 12000 -> "Sunset";
                                        case 18000 -> "Midnight";
                                        default -> Integer.toString(t);
                                    };
                                })
                                .visibleWhen(() -> cfg.localTimeEnabled)
                                .description("0 = Sunrise, 6000 = Noon, 12000 = Sunset, 18000 = Midnight."),
                        new BooleanSetting("Custom Weather",
                                () -> cfg.localWeatherEnabled,
                                v -> cfg.localWeatherEnabled = v).resetDefault("localWeatherEnabled", () -> defaults.localWeatherEnabled)
                                .description("Overrides rain and thunder on your screen only. Off in a fresh install."),
                        new EnumSetting<>("Weather",
                                AuroraConfig.LocalWeather.class,
                                () -> cfg.localWeatherMode,
                                v -> cfg.localWeatherMode = v).resetDefault(() -> defaults.localWeatherMode)
                                .valueDescriptions(w -> switch (w) {
                                    case CLEAR -> "Clear skies with no rain or thunder.";
                                    case RAIN -> "Steady rainfall on your screen.";
                                    case THUNDER -> "Storm clouds and thunder on your screen.";
                                })
                                .visibleWhen(() -> cfg.localWeatherEnabled),

                        new SectionHeaderSetting("Sun, Moon & Stars"),
                        new BooleanSetting("Show Sun",
                                () -> cfg.customSkyShowSun,
                                v -> cfg.customSkyShowSun = v).resetDefault("customSkyShowSun", () -> defaults.customSkyShowSun)
                                .description("Shows or hides the sun."),
                        new BooleanSetting("Show Moon",
                                () -> cfg.customSkyShowMoon,
                                v -> cfg.customSkyShowMoon = v).resetDefault("customSkyShowMoon", () -> defaults.customSkyShowMoon)
                                .description("Shows or hides the moon."),
                        new BooleanSetting("Show Stars",
                                () -> cfg.customSkyShowStars,
                                v -> cfg.customSkyShowStars = v).resetDefault("customSkyShowStars", () -> defaults.customSkyShowStars)
                                .description("Shows or hides stars at night."),
                        SliderSetting.of("Star Brightness",
                                () -> cfg.customSkyStarBrightness,
                                v -> cfg.customSkyStarBrightness = v, 0.0, 3.0, 0.25).resetDefault(() -> defaults.customSkyStarBrightness)
                                .valueFormatter(v -> String.format(java.util.Locale.ROOT, "%.2fx", v))
                                .visibleWhen(() -> cfg.customSkyShowStars)
                                .description("Boosts or dims star visibility at night."),
                        new BooleanSetting("Hide Dark Void",
                                () -> cfg.customSkyHideVoid,
                                v -> cfg.customSkyHideVoid = v).resetDefault("customSkyHideVoid", () -> defaults.customSkyHideVoid)
                                .description("Hides the pitch-black lower sky disc that appears below sea level."),
                        new SectionHeaderSetting("Fire"),
                        new SectionFooterSetting("Choose Adjust to set the height and opacity of visible flames.")
                                .visibleWhen(() -> cfg.fireOverlayHide),
                        new SegmentedSetting<>("Fire Overlay", FireMode.class,
                                () -> cfg.fireOverlayHide ? FireMode.HIDE : FireMode.ADJUST,
                                v -> { cfg.fireOverlayHide = v == FireMode.HIDE; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.fireOverlayHide ? FireMode.HIDE : FireMode.ADJUST)
                                .description("Hide the fire overlay, or adjust its height and opacity."),
                        SliderSetting.of("Fire Height",
                                () -> cfg.fireOverlayHeight,
                                v -> cfg.fireOverlayHeight = v, -0.50, 0.20, 0.05).resetDefault(() -> defaults.fireOverlayHeight)
                                .valueFormatter(v -> String.format(java.util.Locale.ROOT, "%+.2f", v))
                                .visibleWhen(() -> !cfg.fireOverlayHide)
                                .description("Lowers (negative) or raises (positive) the first-person flames. Try -0.30 for classic PvP low fire."),
                        SliderSetting.of("Fire Opacity",
                                () -> cfg.fireOverlayOpacity,
                                v -> cfg.fireOverlayOpacity = v, 0.0, 1.0, 0.05).resetDefault(() -> defaults.fireOverlayOpacity).percent()
                                .visibleWhen(() -> !cfg.fireOverlayHide)
                                .description("Opacity of the first-person fire overlay (90% is vanilla)."),

                        new SectionHeaderSetting("Shields"),
                        new BooleanSetting("Custom Shield Position",
                                () -> cfg.shieldTweaksEnabled,
                                v -> cfg.shieldTweaksEnabled = v).resetDefault("shieldTweaksEnabled", () -> defaults.shieldTweaksEnabled)
                                .description("Repositions your held shield in first person so it blocks less of your view while still protecting you."),
                        new EnumSetting<>("Shield Style",
                                AuroraConfig.ShieldStyle.class,
                                () -> cfg.shieldStyle,
                                v -> cfg.shieldStyle = v).resetDefault(() -> defaults.shieldStyle)
                                .glassButton(true) // glass pilot: overlays detail screen
                                .valueDescriptions(style -> switch (style) {
                                    case VANILLA -> "Default first-person shield position.";
                                    case LOWERED -> "Pulls the shield downward to clear your view while still protecting you.";
                                    case SIDE -> "Turns the shield edge-on near the side of your screen and switches to a compact front view while blocking.";
                                    case COMPACT -> "Shrinks the shield in its default position.";
                                })
                                .visibleWhen(() -> cfg.shieldTweaksEnabled),
                        new SectionHeaderSetting("Shield cooldown"),
                        new SectionFooterSetting("Only your cooldown is available. Other players’ shield cooldowns are unknown."),
                        new BooleanSetting("Shield Status Tint",
                                () -> cfg.shieldStatusEnabled,
                                v -> cfg.shieldStatusEnabled = v).resetDefault("shieldStatusEnabled", () -> defaults.shieldStatusEnabled)
                                .description("Tints your shield when usable or on cooldown after an axe hit. Other entities' cooldowns aren't synced, so theirs always show Available."),
                        new PairSetting(
                                new ColorSetting("Available Color",
                                        () -> cfg.shieldStatusAvailableColor,
                                        v -> cfg.shieldStatusAvailableColor = v).resetDefault(() -> defaults.shieldStatusAvailableColor)
                                        .description("Tint applied to usable shields. Use opacity to control how strong the tint is.")
                                        .visibleWhen(() -> cfg.shieldStatusEnabled),
                                new ColorSetting("Disabled Color",
                                        () -> cfg.shieldStatusDisabledColor,
                                        v -> cfg.shieldStatusDisabledColor = v).resetDefault(() -> defaults.shieldStatusDisabledColor)
                                        .description("Tint applied to your shield during the cooldown after an axe disables it.")
                                        .visibleWhen(() -> cfg.shieldStatusEnabled)),
                        new SectionHeaderSetting("Fog & Clarity"),
                        pageLink(com.aurora.client.compat.EphemeraOwnership.ownsWorldVisuals()
                                ? "World & HUD · Ephemera" : "World & HUD · smoothing and banding", "World & HUD", null),
                        new BooleanSetting("Distance Fog", () -> cfg.noFogEnabled, v -> cfg.noFogEnabled = v)
                                .resetDefault("noFogEnabled", () -> defaults.noFogEnabled)
                                .description("Push atmospheric fog farther away within your render distance."),
                        SliderSetting.of("Fog Distance",
                                () -> cfg.fogDistanceMultiplier,
                                v -> cfg.fogDistanceMultiplier = v, 1.0, 20.0, 1.0).resetDefault(() -> defaults.fogDistanceMultiplier)
                                .valueFormatter(v -> Math.round(v) + "x")
                                .visibleWhen(() -> cfg.noFogEnabled)
                                .description("Pushes distance fog farther out. 1x is vanilla; visible terrain is still capped by your Render Distance."),
                        new SectionFooterSetting("Check server rules before extending underwater or lava visibility."),
                        new BooleanSetting("Underwater Clarity",
                                () -> cfg.underwaterClarityEnabled,
                                v -> cfg.underwaterClarityEnabled = v).resetDefault("underwaterClarityEnabled", () -> defaults.underwaterClarityEnabled)
                                .description("See farther underwater. Check your server's rules before using this."),
                        SliderSetting.of("Underwater View Distance",
                                () -> cfg.underwaterFogMultiplier,
                                v -> cfg.underwaterFogMultiplier = v, 1.0, 20.0, 1.0).resetDefault(() -> defaults.underwaterFogMultiplier)
                                .valueFormatter(v -> Math.round(v) + "x")
                                .visibleWhen(() -> cfg.underwaterClarityEnabled)
                                .description("How far you can see underwater. Higher values can reduce FPS in deep oceans."),
                        new BooleanSetting("Lava Clarity",
                                () -> cfg.lavaClarityEnabled,
                                v -> cfg.lavaClarityEnabled = v).resetDefault("lavaClarityEnabled", () -> defaults.lavaClarityEnabled)
                                .description("See farther while submerged in lava. Check your server's rules before using this."),
                        SliderSetting.of("Lava View Distance",
                                () -> cfg.lavaFogMultiplier,
                                v -> cfg.lavaFogMultiplier = v, 1.0, 50.0, 1.0).resetDefault(() -> defaults.lavaFogMultiplier)
                                .valueFormatter(v -> Math.round(v) + "x")
                                .visibleWhen(() -> cfg.lavaClarityEnabled)
                                .description("How far you can see through lava. 1x keeps normal fog distance.")
                ),
                List.of("overlays", "noFog", "fogDistanceMultiplier", "shield",
                        "underwaterClarity", "underwaterFog",
                        "lavaClarity", "lavaFog",
                        "localTime", "localWeather",
                        "customSky", "fireOverlay"));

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
                                .visibleWhen(() -> cfg.playerHealthIndicators),
                        new BooleanSetting("Only Attacked",
                                () -> cfg.playerHealthOnlyAttacked,
                                v -> cfg.playerHealthOnlyAttacked = v).resetDefault("playerHealthOnlyAttacked", () -> defaults.playerHealthOnlyAttacked)
                                .description("Only show the health number above entities you've actually hit this session, instead of every entity in view. Keeps the screen uncluttered in crowded areas while still tracking your current targets.")
                                .visibleWhen(() -> cfg.playerHealthIndicators),
                        new BooleanSetting("Show Players",
                                () -> cfg.playerHealthShowPlayers,
                                v -> cfg.playerHealthShowPlayers = v).resetDefault("playerHealthShowPlayers", () -> defaults.playerHealthShowPlayers)
                                .description("Also show other players' health, not only mobs'. Off by default: vanilla does not show other players' health, and some servers do not allow it.")
                                .visibleWhen(() -> cfg.playerHealthIndicators),
                        new SectionFooterSetting("Some servers forbid showing other players’ health. Check their rules first.")
                                .visibleWhen(() -> cfg.playerHealthIndicators),
                        new SectionHeaderSetting("My health"),
                        new BooleanSetting("Show on HUD",
                                () -> cfg.playerHealthHudEnabled,
                                v -> cfg.playerHealthHudEnabled = v).resetDefault("playerHealthHudEnabled", () -> defaults.playerHealthHudEnabled)
                                .description("Shows your own health as an exact number with two decimals (20.00 at full health). Absorption hearts add to the same number, so a golden apple shows 28.00. Works with or without the health above entities. Move it in the HUD editor."),
                        HudControls.layout("health"),
                        new ColorSetting("Text Color", () -> cfg.playerHealthHudTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.playerHealthHudTextColor, v -> cfg.playerHealthHudTextColor = v).resetDefault(() -> cfg.playerHealthHudTextColor, () -> defaults.playerHealthHudTextColor, () -> defaults.playerHealthHudTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.playerHealthHudTextColor)
                                .description("Text color for the health number. Reset restores its default color.")
                                .visibleWhen(() -> cfg.playerHealthHudEnabled),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.playerHealthHudBgMode, v -> cfg.playerHealthHudBgMode = v).resetDefault(() -> defaults.playerHealthHudBgMode)
                                .visibleWhen(() -> cfg.playerHealthHudEnabled)
                                .description("Backdrop style behind the Health HUD readout (None or Solid)."),
                        new ColorSetting("Background Color",
                                () -> cfg.playerHealthHudBgColor, v -> cfg.playerHealthHudBgColor = v).resetDefault(() -> defaults.playerHealthHudBgColor)
                                .visibleWhen(() -> cfg.playerHealthHudEnabled && cfg.playerHealthHudBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Health HUD panel when Background is Solid.")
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
                                .description("Camera turn speed while looking around. 1.0 matches your normal sensitivity.")
                ));

        addWithSettings("saturation_bar",
                "Overlays your hidden saturation level on top of the food bar. Saturation is the buffer that must drain before your hunger shanks start dropping — seeing it tells you exactly when you'll next need to eat, so you can manage food efficiently and avoid wasting it.",
                () -> cfg.saturationBarEnabled, v -> cfg.saturationBarEnabled = v,
                List.of(new SectionFooterSetting("Saturation drains before hunger. The outline shows how much is left.")));

        addWithSettings("block_overlay",
                "Replaces the thin vanilla block-selection box with a customizable outline and/or colored fill on whatever block you're aiming at. Makes your target far easier to see, which helps with precise building, mining the right block, and lining up clutch placements.",
                () -> cfg.blockOverlayEnabled, v -> cfg.blockOverlayEnabled = v,
                List.of(
                        new SectionHeaderSetting("Color Style"),
                        new WorldSample(WorldSample.Mode.BLOCK),
                        new EnumSetting<>("Color Mode", AuroraConfig.BlockOverlayMode.class,
                                () -> cfg.blockOverlayMode, v -> cfg.blockOverlayMode = v).resetDefault(() -> defaults.blockOverlayMode)
                                .glassButton(true) // glass pilot: block_overlay detail screen
                                .description("Solid uses the colors picked above; Rainbow cycles the hue automatically over time."),
                        SliderSetting.of("Rainbow Speed",
                                () -> (double) cfg.blockOverlayRainbowSpeed,
                                v -> cfg.blockOverlayRainbowSpeed = (float) v, 0.25, 10.0, 0.25).resetDefault(() -> (double) defaults.blockOverlayRainbowSpeed)
                                .visibleWhen(() -> cfg.blockOverlayMode == AuroraConfig.BlockOverlayMode.RAINBOW)
                                .description("How fast the hue cycles in Rainbow mode."),
                        new SectionHeaderSetting("Outline & Fill"),
                        new PairSetting(
                                new BooleanSetting("Show Outline",
                                        () -> cfg.blockOverlayOutlineEnabled,
                                        v -> cfg.blockOverlayOutlineEnabled = v).resetDefault("blockOverlayOutlineEnabled", () -> defaults.blockOverlayOutlineEnabled)
                                        .description("Draws a colored outline around the targeted block's edges."),
                                new ColorSetting("Outline Color",
                                        () -> cfg.blockOverlayOutlineColor,
                                        v -> cfg.blockOverlayOutlineColor = v).resetDefault(() -> defaults.blockOverlayOutlineColor)
                                        .disabled(() -> !cfg.blockOverlayOutlineEnabled)
                                        .description("Color and opacity of the block selection outline.")),
                        SliderSetting.of("Outline Width",
                                () -> cfg.blockOverlayLineWidth,
                                v -> cfg.blockOverlayLineWidth = v, 1.0, 6.0, 0.5).resetDefault(() -> defaults.blockOverlayLineWidth)
                                .disabled(() -> !cfg.blockOverlayOutlineEnabled)
                                .description("Thickness of the block outline in screen pixels."),
                        new PairSetting(
                                new BooleanSetting("Show Fill",
                                        () -> cfg.blockOverlayFillEnabled,
                                        v -> cfg.blockOverlayFillEnabled = v).resetDefault("blockOverlayFillEnabled", () -> defaults.blockOverlayFillEnabled)
                                        .description("Tints the targeted block's faces with a translucent color. Combine with the outline or use on its own."),
                                new ColorSetting("Fill Color",
                                        () -> cfg.blockOverlayFillColor,
                                        v -> cfg.blockOverlayFillColor = v).resetDefault(() -> defaults.blockOverlayFillColor)
                                        .disabled(() -> !cfg.blockOverlayFillEnabled)
                                        .description("Color and opacity used to fill the targeted block's faces."))
                ));

        addWithSettings("toggle_sprint_sneak",
                "Turns sprint and sneak into press-once toggles instead of hold-to-keep keys. Tap to start sprinting or sneaking and it stays active until you tap again — saving your fingers on long journeys and letting you hold a sneak edge without keeping a key pressed. An optional HUD shows which toggles are active.",
                () -> cfg.toggleSprintSneakEnabled, v -> cfg.toggleSprintSneakEnabled = v,
                List.of(
                        new SectionHeaderSetting("Sprint & Sneak Keys"),
                        new KeybindSetting("Toggle Sprint Key",
                                () -> cfg.toggleSprintKey, v -> cfg.toggleSprintKey = v).resetDefault(() -> defaults.toggleSprintKey).keyId("key.aurora.toggle_sprint")
                                .description("Press once to start sprinting, again to stop."),
                        new KeybindSetting("Toggle Sneak Key",
                                () -> cfg.toggleSneakKey, v -> cfg.toggleSneakKey = v).resetDefault(() -> defaults.toggleSneakKey).keyId("key.aurora.toggle_sneak")
                                .description("Press once to start sneaking, again to stop."),
                        new SectionHeaderSetting("Status HUD"),
                        new BooleanSetting("Show Status HUD",
                                () -> cfg.toggleSprintSneakHudEnabled,
                                v -> cfg.toggleSprintSneakHudEnabled = v).resetDefault("toggleSprintSneakHudEnabled", () -> defaults.toggleSprintSneakHudEnabled)
                                .description("Hide the status text without changing either movement shortcut."),
                        new EnumSetting<>("Display Mode",
                                AuroraConfig.ToggleSprintDisplayMode.class,
                                () -> cfg.toggleSprintSneakDisplayMode,
                                v -> cfg.toggleSprintSneakDisplayMode = v).resetDefault(() -> defaults.toggleSprintSneakDisplayMode)
                                .valueDescriptions(m -> switch (m) {
                                    case BOTH -> "Two-row layout showing both \"Sprint: ON/OFF\" and \"Sneak: ON/OFF\" in one module.";
                                    case INDIVIDUAL -> "Splits into separate Sprint and Sneak HUD modules you can position independently in the HUD editor.";
                                    case BRACKETED_TEXT -> "Compact single line listing only active toggles, e.g. [Sprint] [Sneak]. Hidden when neither is active.";
                                })
                                .description("Controls how the toggle status appears on the HUD."),
                        new SectionFooterSetting("Both shortcuts still work when the status HUD is hidden."),
                        HudControls.layout("toggle_sprint_sneak")
                                .visibleWhen(() -> cfg.toggleSprintSneakDisplayMode != AuroraConfig.ToggleSprintDisplayMode.INDIVIDUAL),
                        HudControls.layout("toggle_sprint", "Sprint")
                                .visibleWhen(() -> cfg.toggleSprintSneakDisplayMode == AuroraConfig.ToggleSprintDisplayMode.INDIVIDUAL),
                        HudControls.layout("toggle_sneak", "Sneak")
                                .visibleWhen(() -> cfg.toggleSprintSneakDisplayMode == AuroraConfig.ToggleSprintDisplayMode.INDIVIDUAL),
                        new SectionHeaderSetting("Appearance"),
                        new ColorSetting("Text Color", () -> cfg.toggleSprintSneakTextColor == null ? 0xFFFFFFFF : cfg.toggleSprintSneakTextColor, v -> cfg.toggleSprintSneakTextColor = v).resetDefault(() -> cfg.toggleSprintSneakTextColor, () -> defaults.toggleSprintSneakTextColor, () -> defaults.toggleSprintSneakTextColor == null ? 0xFFFFFFFF : defaults.toggleSprintSneakTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.sprintHudBgMode, v -> cfg.sprintHudBgMode = v).resetDefault(() -> defaults.sprintHudBgMode)
                                .description("Backdrop style behind the Sprint & Sneak HUD readout."),
                        new ColorSetting("Background Color",
                                () -> cfg.sprintHudBgColor, v -> cfg.sprintHudBgColor = v).resetDefault(() -> defaults.sprintHudBgColor)
                                .visibleWhen(() -> cfg.sprintHudBgMode == AuroraConfig.HudBackground.SOLID)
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
                        new SectionHeaderSetting("Armor & Tools"),
                        new BooleanSetting("Armor Durability Alert",
                                () -> cfg.armorAlertEnabled,
                                v -> cfg.armorAlertEnabled = v).resetDefault("armorAlertEnabled", () -> defaults.armorAlertEnabled)
                                .description("Warns when equipped armor is about to break. Stays visible while you hold or wear the item; repairing or swapping re-arms the alert."),
                        SliderSetting.ofInt("Armor Alert Below",
                                () -> cfg.armorAlertThresholdPct,
                                v -> cfg.armorAlertThresholdPct = v, 1, 100, 5).resetDefault(() -> defaults.armorAlertThresholdPct)
                                .valueFormatter(v -> Math.round(v) + "%")
                                .description("Durability percentage at which the warning fires. Around 10–15% gives enough time to react."),
                        new BooleanSetting("Include Held Tools",
                                () -> cfg.toolDurabilityAlertEnabled,
                                v -> cfg.toolDurabilityAlertEnabled = v).resetDefault("toolDurabilityAlertEnabled", () -> defaults.toolDurabilityAlertEnabled)
                                .description("Also warn for low durability on items held in your main hand or off hand."),
                        new BooleanSetting("Show Armor Alert HUD",
                                () -> cfg.armorAlertHudEnabled,
                                v -> cfg.armorAlertHudEnabled = v).resetDefault("armorAlertHudEnabled", () -> defaults.armorAlertHudEnabled)
                                .description("Shows low-durability warnings in the \"Armor Alert\" HUD module. Move or resize it in the HUD editor."),
                        HudControls.layout("armor_alert", "Armor Alert"),

                        new SectionHeaderSetting("Effects"),
                        new BooleanSetting("Effect Expiry Alert",
                                () -> cfg.effectExpiryAlertEnabled,
                                v -> cfg.effectExpiryAlertEnabled = v).resetDefault("effectExpiryAlertEnabled", () -> defaults.effectExpiryAlertEnabled)
                                .description("Warns when a watched potion effect is about to run out. Choose which effects to watch below."),
                        SliderSetting.ofInt("Warn Before Expiry",
                                () -> cfg.effectExpiryThresholdSeconds,
                                v -> cfg.effectExpiryThresholdSeconds = v, 1, 60, 5).resetDefault(() -> defaults.effectExpiryThresholdSeconds)
                                .valueFormatter(v -> Math.round(v) + " s")
                                .description("Seconds before a tracked effect expires when the alert fires."),

                        new EffectExpiryListSetting(),
                        new BooleanSetting("Show Potion Alert HUD",
                                () -> cfg.effectExpiryHudEnabled,
                                v -> cfg.effectExpiryHudEnabled = v).resetDefault("effectExpiryHudEnabled", () -> defaults.effectExpiryHudEnabled)
                                .description("Shows expiring effect warnings in the \"Potion Alert\" HUD module. Move or resize it in the HUD editor."),
                        HudControls.layout("potion_alert", "Potion Alert"),

                        new SectionHeaderSetting("HUD Appearance"),
                        new ColorSetting("Armor Text Color", () -> cfg.armorAlertTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.armorAlertTextColor, v -> cfg.armorAlertTextColor = v).resetDefault(() -> cfg.armorAlertTextColor, () -> defaults.armorAlertTextColor, () -> defaults.armorAlertTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.armorAlertTextColor)
                                .description("Text color for the Armor Alert HUD module. Reset restores its default color."),
                        new EnumSetting<>("Armor Background", FLAT_BACKGROUNDS,
                                () -> cfg.armorAlertBgMode, v -> cfg.armorAlertBgMode = v).resetDefault(() -> defaults.armorAlertBgMode)
                                .description("Backdrop style behind the Armor Alert HUD module."),
                        new ColorSetting("Armor Background Color",
                                () -> cfg.armorAlertBgColor, v -> cfg.armorAlertBgColor = v).resetDefault(() -> defaults.armorAlertBgColor)
                                .visibleWhen(() -> cfg.armorAlertBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Armor Alert HUD panel when Background is Solid."),
                        new ColorSetting("Potion Text Color", () -> cfg.effectExpiryTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.effectExpiryTextColor, v -> cfg.effectExpiryTextColor = v).resetDefault(() -> cfg.effectExpiryTextColor, () -> defaults.effectExpiryTextColor, () -> defaults.effectExpiryTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.effectExpiryTextColor)
                                .description("Text color for the Potion Alert HUD module. Reset restores its default color."),
                        new EnumSetting<>("Potion Background", FLAT_BACKGROUNDS,
                                () -> cfg.effectExpiryBgMode, v -> cfg.effectExpiryBgMode = v).resetDefault(() -> defaults.effectExpiryBgMode)
                                .description("Backdrop style behind the Potion Alert HUD module."),
                        new ColorSetting("Potion Background Color",
                                () -> cfg.effectExpiryBgColor, v -> cfg.effectExpiryBgColor = v).resetDefault(() -> defaults.effectExpiryBgColor)
                                .visibleWhen(() -> cfg.effectExpiryBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Potion Alert HUD panel when Background is Solid."),

                        new SectionHeaderSetting("Sound"),
                        new BooleanSetting("Play Sound",
                                () -> cfg.armorAlertSound, v -> cfg.armorAlertSound = v).resetDefault("armorAlertSound", () -> defaults.armorAlertSound)
                                .description("Play a sound whenever an armor or potion alert fires."),
                        new EnumSetting<>("Sound Choice",
                                AuroraConfig.ArmorAlertSoundChoice.class,
                                () -> cfg.armorAlertSoundChoice,
                                v -> cfg.armorAlertSoundChoice = v).resetDefault(() -> defaults.armorAlertSoundChoice)
                                .description("Sound effect played for alerts. Use Test Sound below to preview."),
                        ButtonSetting.semantic("Test Sound", "Preview",
                                () -> "Current sound: " + cfg.armorAlertSoundChoice,
                                com.aurora.client.feature.impl.ArmorAlertFeature::playPreview)
                                .description("Plays the selected alert sound once.")
                ),
                List.of("armorAlert", "toolDurability", "effectExpiry"));

        addWithSettings("crosshair",
                "Choose a preset or draw your own crosshair. Turn on Reach Indicator to switch to a second crosshair when a target is in reach.",
                () -> cfg.crosshairEnabled, v -> cfg.crosshairEnabled = v,
                // Each crosshair owns a section with the same rows in the same order; the inspector
                // shows one of the two beside the settings they share.
                List.of(
                        new CrosshairPreviewSetting(),
                        new SectionHeaderSetting("Normal crosshair"),
                        new SegmentedSetting<>("Style", AuroraConfig.CrosshairStyle.class,
                                () -> cfg.crosshairStyle, v -> { cfg.crosshairStyle = v; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.crosshairStyle).shapeIcons()
                                .description("Choose Cross, Dot, Circle or Square. Custom opens a pixel canvas below."),
                        new ColorSetting("Color", () -> cfg.crosshairColor, v -> cfg.crosshairColor = v).resetDefault(() -> defaults.crosshairColor)
                                .description("Tint and opacity of the custom crosshair."),
                        SliderSetting.ofInt(CrosshairSettings.SIZE, cfg, defaults).editableValue()
                                .description("Adjust the arm length of a cross, the size of a dot or outline, or the scale of your custom canvas."),
                        new PairSetting(
                                SliderSetting.ofInt(CrosshairSettings.THICKNESS, cfg, defaults).editableValue()
                                        .description("Stroke width of preset shapes. Custom canvases use their painted pixels.")
                                        .visibleWhen(() -> cfg.crosshairStyle != AuroraConfig.CrosshairStyle.CUSTOM),
                                SliderSetting.ofInt(CrosshairSettings.GAP, cfg, defaults).editableValue()
                                        .description("Center opening for dots and crosses; breaks the sides of circles and squares.")
                                        .visibleWhen(() -> cfg.crosshairStyle != AuroraConfig.CrosshairStyle.CUSTOM)),
                        new PixelCanvasSetting("Normal pattern",
                                () -> cfg.crosshairCustomPixels, v -> cfg.crosshairCustomPixels = v,
                                () -> cfg.crosshairCustomWidth, v -> cfg.crosshairCustomWidth = v,
                                () -> cfg.crosshairCustomHeight, v -> cfg.crosshairCustomHeight = v)
                                .description("Choose Paint or Erase, then drag. Right drag always erases. Enter any width × height up to "
                                        + PixelCanvasSetting.MAX_DIM + " and press Apply — growing the grid first measures the real render cost on your machine. Default restores the vanilla 15×15 crosshair shape.")
                                .visibleWhen(() -> cfg.crosshairStyle == AuroraConfig.CrosshairStyle.CUSTOM),
                        new SectionHeaderSetting("Reach Indicator"),
                        new BooleanSetting("Reach Indicator",
                                () -> cfg.crosshairIndicatorEnabled, v -> cfg.crosshairIndicatorEnabled = v).resetDefault("crosshairIndicatorEnabled", () -> defaults.crosshairIndicatorEnabled)
                                .valueLine(() -> "Replaces your crosshair when a target is in reach")
                                .description("Swaps the crosshair for a second one while an attackable entity is within reach. Turn it on to edit its style, color and size."),
                        new SegmentedSetting<>("Style", AuroraConfig.CrosshairStyle.class,
                                () -> cfg.crosshairIndicatorStyle, v -> { cfg.crosshairIndicatorStyle = v; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.crosshairIndicatorStyle).shapeIcons()
                                .disabled(() -> !cfg.crosshairIndicatorEnabled)
                                .description("Crosshair shape used while a target is within melee reach."),
                        new ColorSetting("Color",
                                () -> cfg.crosshairIndicatorColor, v -> cfg.crosshairIndicatorColor = v).resetDefault(() -> defaults.crosshairIndicatorColor)
                                .disabled(() -> !cfg.crosshairIndicatorEnabled)
                                .description("Crosshair tint used when a target is within melee reach."),
                        SliderSetting.ofInt(CrosshairSettings.INDICATOR_SIZE, cfg, defaults).editableValue()
                                .disabled(() -> !cfg.crosshairIndicatorEnabled)
                                .description("Size of the reach-indicator crosshair."),
                        new PairSetting(
                                SliderSetting.ofInt(CrosshairSettings.INDICATOR_THICKNESS, cfg, defaults).editableValue()
                                        .visibleWhen(() -> cfg.crosshairIndicatorStyle != AuroraConfig.CrosshairStyle.CUSTOM)
                                        .disabled(() -> !cfg.crosshairIndicatorEnabled)
                                        .description("Line thickness of the reach-indicator crosshair."),
                                SliderSetting.ofInt(CrosshairSettings.INDICATOR_GAP, cfg, defaults).editableValue()
                                        .visibleWhen(() -> cfg.crosshairIndicatorStyle != AuroraConfig.CrosshairStyle.CUSTOM)
                                        .disabled(() -> !cfg.crosshairIndicatorEnabled)
                                        .description("Opens the center of dots and crosses or breaks the sides of circles and squares.")),
                        new PixelCanvasSetting("Reach Indicator pattern",
                                () -> cfg.crosshairIndicatorCustomPixels, v -> cfg.crosshairIndicatorCustomPixels = v,
                                () -> cfg.crosshairIndicatorCustomWidth, v -> cfg.crosshairIndicatorCustomWidth = v,
                                () -> cfg.crosshairIndicatorCustomHeight, v -> cfg.crosshairIndicatorCustomHeight = v)
                                .description("Drawn when aiming at a targetable entity. Choose Paint or Erase. Right drag always erases.")
                                .visibleWhen(() -> cfg.crosshairIndicatorEnabled && cfg.crosshairIndicatorStyle == AuroraConfig.CrosshairStyle.CUSTOM),
                        new SectionHeaderSetting("Both crosshairs"),
                        new BooleanSetting("Vanilla Blending",
                                () -> cfg.crosshairVanillaBlend, v -> cfg.crosshairVanillaBlend = v).resetDefault("crosshairVanillaBlend", () -> defaults.crosshairVanillaBlend)
                                .valueLine(() -> "Inverts the colors behind")
                                .description("Invert the colors behind both crosshairs. White gives the strongest effect. Black has no effect."),
                        new BooleanSetting("Attack Cooldown",
                                () -> cfg.crosshairAttackIndicatorEnabled, v -> cfg.crosshairAttackIndicatorEnabled = v).resetDefault("crosshairAttackIndicatorEnabled", () -> defaults.crosshairAttackIndicatorEnabled)
                                .description("Vanilla's attack cooldown beneath the crosshair, plus a ready marker when aiming at a living target."),
                        SliderSetting.ofInt("Cooldown Size", () -> cfg.crosshairAttackIndicatorSize,
                                v -> cfg.crosshairAttackIndicatorSize = v, 25, 300, 25).resetDefault(() -> defaults.crosshairAttackIndicatorSize)
                                .valueFormatter(v -> v.intValue() + "%")
                                .description("Scales the attack indicator independently. 100% is vanilla size. It stays in its vanilla position unless the crosshair overlaps it, then moves below the crosshair with vanilla spacing.")
                                .visibleWhen(() -> cfg.crosshairAttackIndicatorEnabled)
                ));
        addWithSettings("hitbox",
                "Draws entity hitboxes with your own color, line width, and optional eye-level and look-direction lines — a cleaner, always-on replacement for vanilla's F3+B boxes. Seeing exact hitboxes helps you understand reach and where an entity can actually be hit.",
                () -> cfg.hitboxEnabled || cfg.hitboxTargetEnabled,
                v -> { cfg.hitboxEnabled = v; cfg.hitboxTargetEnabled = v; },
                List.of(
                        new KeybindSetting("Toggle Key",
                                () -> cfg.hitboxToggleKey, v -> cfg.hitboxToggleKey = v).resetDefault(() -> defaults.hitboxToggleKey).keyId("key.aurora.hitbox_toggle")
                                .description("Toggle entity and target hitboxes together."),
                        new SectionHeaderSetting("Default"),
                        new ColorSetting("Hitbox Color",
                                () -> cfg.hitboxColor, v -> cfg.hitboxColor = v).resetDefault(() -> defaults.hitboxColor)
                                .description("Color and opacity of entity hitboxes."),
                        SliderSetting.of("Line Width",
                                () -> cfg.hitboxLineWidth,
                                v -> cfg.hitboxLineWidth = v, 0.5, 6.0, 0.5).resetDefault(() -> defaults.hitboxLineWidth)
                                .description("Thickness of the hitbox outline in screen pixels."),
                        new BooleanSetting("Eye-Level Line",
                                () -> cfg.hitboxEyeLine, v -> cfg.hitboxEyeLine = v).resetDefault("hitboxEyeLine", () -> defaults.hitboxEyeLine)
                                .description("Draws a box at eye height inside the hitbox, matching vanilla F3+B."),
                        new BooleanSetting("Look Direction",
                                () -> cfg.hitboxLookDirection, v -> cfg.hitboxLookDirection = v).resetDefault("hitboxLookDirection", () -> defaults.hitboxLookDirection)
                                .description("Draws a line from each entity's eye showing which way it's facing."),
                        SliderSetting.of("Look Length",
                                () -> cfg.hitboxLookLength, v -> cfg.hitboxLookLength = v, 0.1, 20.0, 0.5).resetDefault(() -> defaults.hitboxLookLength)
                                .description("Length of the look-direction line, in blocks.")
                                .disabled(() -> !cfg.hitboxLookDirection && !cfg.hitboxTargetLookDirection),

                        new SectionFooterSetting("Turn on either Look Direction switch to adjust the shared length.")
                                .visibleWhen(() -> !cfg.hitboxLookDirection && !cfg.hitboxTargetLookDirection),
                        new SectionHeaderSetting("Targeted"),
                        new SectionFooterSetting("Targets use the default line width and shared look length."),
                        new ColorSetting("Targeted Color",
                                () -> cfg.hitboxTargetColor, v -> cfg.hitboxTargetColor = v).resetDefault(() -> defaults.hitboxTargetColor)
                                .description("Highlight color for the entity you're aiming at."),
                        new BooleanSetting("Targeted Eye-Level Line",
                                () -> cfg.hitboxTargetEyeLine, v -> cfg.hitboxTargetEyeLine = v).resetDefault("hitboxTargetEyeLine", () -> defaults.hitboxTargetEyeLine)
                                .description("Draws the eye-level box on the entity you're aiming at."),
                        new BooleanSetting("Targeted Look Direction",
                                () -> cfg.hitboxTargetLookDirection, v -> cfg.hitboxTargetLookDirection = v).resetDefault("hitboxTargetLookDirection", () -> defaults.hitboxTargetLookDirection)
                                .description("Draws the facing line on the entity you're aiming at."),

                        new SectionHeaderSetting("Projectile"),
                        new SectionFooterSetting("Projectiles use the default or targeted style until you enable a separate color and width."),
                        new BooleanSetting("Separate Projectile Color",
                                () -> cfg.hitboxProjectileColorEnabled, v -> cfg.hitboxProjectileColorEnabled = v).resetDefault("hitboxProjectileColorEnabled", () -> defaults.hitboxProjectileColorEnabled)
                                .description("Use a separate color for arrows, fireballs and other projectiles."),
                        new ColorSetting("Projectile Color",
                                () -> cfg.hitboxProjectileColor, v -> cfg.hitboxProjectileColor = v).resetDefault(() -> defaults.hitboxProjectileColor)
                                .description("Color used for projectile hitboxes when Separate Projectile Color is on.")
                                .disabled(() -> !cfg.hitboxProjectileColorEnabled),
                        SliderSetting.of("Projectile Line Width",
                                () -> cfg.hitboxProjectileLineWidth,
                                v -> cfg.hitboxProjectileLineWidth = v, 0.5, 6.0, 0.5).resetDefault(() -> defaults.hitboxProjectileLineWidth)
                                .description("Line thickness of projectile hitboxes.")
                                .disabled(() -> !cfg.hitboxProjectileColorEnabled)
                ));

        addWithSettings("hit_color",
                "Recolors the red flash that overlays an entity when it takes damage. A brighter or more saturated flash makes it much easier to confirm your hits landed during a fast fight — useful feedback in PvP and mob grinding.",
                () -> cfg.hitColorEnabled, v -> cfg.hitColorEnabled = v,
                List.of(
                        new SectionHeaderSetting("Damage Flash"),
                        new ColorSetting("Flash Color", () -> cfg.hitColor, v -> cfg.hitColor = v).resetDefault(() -> defaults.hitColor)
                                .description("Color and opacity of the damage flash."),
                        SliderSetting.ofInt("Flash Length", () -> cfg.hitColorFlashTicks,
                                v -> cfg.hitColorFlashTicks = v, 1, 10).resetDefault(() -> defaults.hitColorFlashTicks)
                                .valueFormatter(v -> Math.round(v) + (Math.round(v) == 1 ? " tick" : " ticks"))
                                .description("How long the flash lasts in ticks (20 per second). 10 is vanilla; lower values give a snappier flash."),
                        new BooleanSetting("Tint Armor on Hit",
                                () -> cfg.hitColorTintArmor,
                                v -> cfg.hitColorTintArmor = v).resetDefault("hitColorTintArmor", () -> defaults.hitColorTintArmor)
                                .description("Also tint worn armor with the flash color when an entity is hurt."),
                        new BooleanSetting("Tint Armor Trims",
                                () -> cfg.hitColorTintArmorTrims,
                                v -> cfg.hitColorTintArmorTrims = v).resetDefault("hitColorTintArmorTrims", () -> defaults.hitColorTintArmorTrims)
                                .description("Also apply the damage flash to armor trim patterns. Requires Tint Armor.")
                                .disabled(() -> !cfg.hitColorTintArmor)
                ));

        addWithSettings("glint_color",
                "Recolors the enchantment glint on items and armor. Alternative Glint also supports dark colors as moving shadows, with intensity independent of color brightness.",
                () -> cfg.glintColorEnabled, v -> cfg.glintColorEnabled = v,
                List.of(
                        new SectionHeaderSetting("Enchantment Glint"),
                        new ColorSetting("Glint Color", () -> cfg.glintColor, v -> cfg.glintColor = v).resetDefault(() -> defaults.glintColor)
                                .description("Enchantment glint color. Opacity controls strength; turn on Alternative Glint for dark shadow glints."),
                        SliderSetting.ofInt("Intensity", () -> cfg.glintColorIntensity,
                                v -> cfg.glintColorIntensity = v, 0, 100, 5).resetDefault(() -> defaults.glintColorIntensity)
                                .valueFormatter(v -> Math.round(v) + "%")
                                .description("Strength of the glint, combined with color opacity and Minecraft's glint strength."),
                        new BooleanSetting("Alternative Glint",
                                () -> cfg.glintColorAlternative,
                                v -> cfg.glintColorAlternative = v).resetDefault("glintColorAlternative", () -> defaults.glintColorAlternative)
                                .description("Uses the glint texture as a moving mask so dark colors cast shadows and light colors shine at equal strength. Turn off for vanilla additive shimmer."),
                        new BooleanSetting("Tint Armor Glint",
                                () -> cfg.glintColorTintArmor,
                                v -> cfg.glintColorTintArmor = v).resetDefault("glintColorTintArmor", () -> defaults.glintColorTintArmor)
                                .description("Also recolor the glint on worn armor. When off, armor keeps the vanilla purple shimmer.")
                ));

        // HUD MODULES â€” each has Background mode + Background Color

        var presetChoice = new HudControls.PresetChoice();
        addWithSettings("info_module",
                "Build a debug display. The main switch pauses every panel without changing your selected rows.",
                () -> cfg.infoEnabled, v -> cfg.infoEnabled = v,
                List.of(
                        new SectionHeaderSetting("Activation"),
                        new KeybindSetting("Info HUD Key", () -> cfg.infoKey, v -> cfg.infoKey = v)
                                .resetDefault(() -> defaults.infoKey).keyId("key.aurora.info")
                                .description("Press to toggle the whole display, or use Hold to Show. Unbound by default."),
                        new BooleanSetting("Hold to Show", () -> cfg.infoHold, v -> cfg.infoHold = v)
                                .resetDefault("infoHold", () -> defaults.infoHold)
                                .description("With Info HUD enabled, show it only while holding the key.")
                                .disabled(() -> cfg.infoKey < 0),
                        new SectionFooterSetting("Bind Info HUD Key to use Hold to Show. F3 refresh is separate.")
                                .visibleWhen(() -> cfg.infoKey < 0),
                        new SectionHeaderSetting("Apply Preset"),
                        new EnumSetting<>("Preset", new InfoHud.Preset[]{InfoHud.Preset.DEFAULT,
                                InfoHud.Preset.PVP, InfoHud.Preset.SURVIVAL, InfoHud.Preset.PERFORMANCE, InfoHud.Preset.DEBUG},
                                () -> presetChoice.shown(cfg),
                                presetChoice::choose).resetDefault(() -> InfoHud.Preset.DEFAULT).labels(v -> switch (v) {
                                    case CUSTOM -> "Custom";
                                    case DEFAULT -> "Default";
                                    case PVP -> "PvP";
                                    case SURVIVAL -> "Survival";
                                    case PERFORMANCE -> "Performance";
                                    case DEBUG -> "Debug";
                                }).description("Replace the selected readings while keeping your layout, colors and row order."),
                        new StatusRow("Performance", () -> presetChoice.rows(cfg, InfoHud.Group.PERFORMANCE)),
                        new StatusRow("Position", () -> presetChoice.rows(cfg, InfoHud.Group.POSITION)),
                        new StatusRow("World", () -> presetChoice.rows(cfg, InfoHud.Group.WORLD)),
                        ButtonSetting.semantic("Apply Preset", "Apply", () -> presetChoice.apply(cfg))
                                .description("Replace readings only. Colors, order and positions are kept.")
                                .disabled(() -> !presetChoice.pending()),
                        new SectionHeaderSetting("Performance"),
                        new BooleanSetting("Show Performance", () -> cfg.infoPerformance, v -> cfg.infoPerformance = v)
                                .resetDefault("infoPerformance", () -> defaults.infoPerformance)
                                .description("Pause frame and hardware readings while keeping your selections."),
                        new ToggleGroupSetting("Frames", List.of(
                                new ToggleGroupSetting.Toggle("FPS", () -> cfg.showFps, v -> { cfg.showFps = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("Time", () -> cfg.infoShowFrameTime, v -> { cfg.infoShowFrameTime = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("Graph", () -> cfg.infoFrameGraph, v -> { cfg.infoFrameGraph = v; AuroraConfig.save(); })))
                                .description("Frames per second, average frame time in milliseconds and a graph of the last 60 frames.")
                                .visibleWhen(() -> cfg.infoPerformance),
                        new ToggleGroupSetting("Hardware", List.of(
                                new ToggleGroupSetting.Toggle("CPU", () -> cfg.infoShowCpu, v -> { cfg.infoShowCpu = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("GPU", () -> cfg.infoShowGpu, v -> { cfg.infoShowGpu = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("RAM", () -> cfg.infoShowMemory, v -> { cfg.infoShowMemory = v; AuroraConfig.save(); })))
                                .description("Game CPU usage, GPU frame time and Java heap memory usage.")
                                .visibleWhen(() -> cfg.infoPerformance),
                        new InfoOrderSetting(cfg, InfoHud.Group.PERFORMANCE).visibleWhen(() -> cfg.infoPerformance),
                        infoOrder(cfg, defaults, InfoHud.Group.PERFORMANCE).visibleWhen(() -> cfg.infoPerformance),
                        new SectionHeaderSetting("Position"),
                        new BooleanSetting("Show Position", () -> cfg.infoPosition, v -> cfg.infoPosition = v)
                                .resetDefault("infoPosition", () -> defaults.infoPosition)
                                .description("Pause position readings. Streamer Mode still hides coordinates."),
                        new ToggleGroupSetting("Location", List.of(
                                new ToggleGroupSetting.Toggle("XYZ", () -> cfg.showCoords, v -> { cfg.showCoords = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("Facing", () -> cfg.infoShowFacing, v -> { cfg.infoShowFacing = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("Height", () -> cfg.infoShowYRelSea, v -> { cfg.infoShowYRelSea = v; AuroraConfig.save(); })))
                                .description("Block coordinates, direction with yaw, and height relative to sea level.")
                                .visibleWhen(() -> cfg.infoPosition),
                        new ToggleGroupSetting("Chunks", List.of(
                                new ToggleGroupSetting.Toggle("Chunk", () -> cfg.infoShowChunkCoords, v -> { cfg.infoShowChunkCoords = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("In chunk", () -> cfg.infoShowChunkLocal, v -> { cfg.infoShowChunkLocal = v; AuroraConfig.save(); })))
                                .description("Chunk coordinates and block position inside the current chunk.")
                                .visibleWhen(() -> cfg.infoPosition),
                        new InfoOrderSetting(cfg, InfoHud.Group.POSITION).visibleWhen(() -> cfg.infoPosition),
                        infoOrder(cfg, defaults, InfoHud.Group.POSITION).visibleWhen(() -> cfg.infoPosition),
                        new SectionFooterSetting("Streamer Mode hides coordinates, chunks and height.")
                                .visibleWhen(com.aurora.client.util.StreamerMode::hideCoords),
                        new SectionHeaderSetting("World"),
                        new BooleanSetting("Show World", () -> cfg.infoWorld, v -> cfg.infoWorld = v)
                                .resetDefault("infoWorld", () -> defaults.infoWorld)
                                .description("Pause world details and playtime without resetting your layout."),
                        new ToggleGroupSetting("Environment", List.of(
                                new ToggleGroupSetting.Toggle("Biome", () -> cfg.infoShowBiome, v -> { cfg.infoShowBiome = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("Light", () -> cfg.infoShowLightAtFeet, v -> { cfg.infoShowLightAtFeet = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("Dimension", () -> cfg.infoShowDimension, v -> { cfg.infoShowDimension = v; AuroraConfig.save(); })))
                                .description("Current biome, sky and block light, and dimension.")
                                .visibleWhen(() -> cfg.infoWorld),
                        new SegmentedSetting<>("Playtime", Playtime.class,
                                () -> !cfg.infoShowPlaytime ? Playtime.OFF : cfg.infoPlaytimePerWorld ? Playtime.WORLD : Playtime.TOTAL,
                                v -> { cfg.infoShowPlaytime = v != Playtime.OFF; cfg.infoPlaytimePerWorld = v != Playtime.TOTAL; AuroraConfig.save(); })
                                .resetDefault(() -> Playtime.OFF)
                                .description("Show time played in this world or server, or across all worlds.")
                                .visibleWhen(() -> cfg.infoWorld),
                        new InfoOrderSetting(cfg, InfoHud.Group.WORLD).visibleWhen(() -> cfg.infoWorld),
                        infoOrder(cfg, defaults, InfoHud.Group.WORLD).visibleWhen(() -> cfg.infoWorld),
                        new SectionHeaderSetting("Layout"),
                        new BooleanSetting("Compact Labels", () -> cfg.infoCompact, v -> cfg.infoCompact = v)
                                .resetDefault("infoCompact", () -> defaults.infoCompact)
                                .description("Shorten reading labels to make more room for their values."),
                        new BooleanSetting("Separate Panels", () -> cfg.infoSplit, v -> cfg.infoSplit = v)
                                .resetDefault("infoSplit", () -> defaults.infoSplit)
                                .description("Move and resize Performance, Position and World separately in the HUD Editor. Off keeps one panel."),
                        new BooleanSetting("Panel Colors", () -> cfg.infoPanelStyles, v -> cfg.infoPanelStyles = v)
                                .resetDefault("infoPanelStyles", () -> defaults.infoPanelStyles)
                                .description("Customize the text and background of each separate panel.")
                                .visibleWhen(() -> cfg.infoSplit),
                        StatusRow.summary("Panels", () -> HudControls.panels(cfg)),
                        HudControls.layout("info").visibleWhen(() -> !cfg.infoSplit),
                        HudControls.layout("info_performance", "Performance").visibleWhen(() -> cfg.infoSplit && cfg.infoPerformance),
                        HudControls.layout("info_position", "Position").visibleWhen(() -> cfg.infoSplit && cfg.infoPosition),
                        HudControls.layout("info_world", "World").visibleWhen(() -> cfg.infoSplit && cfg.infoWorld),
                        new SectionHeaderSetting("Panel Appearance").visibleWhen(() -> cfg.infoSplit && cfg.infoPanelStyles),
                        new ColorSetting("Performance Text", () -> cfg.infoPerformanceColor, v -> cfg.infoPerformanceColor = v)
                                .resetDefault(() -> defaults.infoPerformanceColor)
                                .description("Text color for the Performance panel.")
                                .visibleWhen(() -> cfg.infoPerformance && cfg.infoSplit && cfg.infoPanelStyles),
                        new EnumSetting<>("Performance Background", FLAT_BACKGROUNDS,
                                () -> cfg.infoPerformanceBgMode, v -> cfg.infoPerformanceBgMode = v)
                                .resetDefault(() -> defaults.infoPerformanceBgMode)
                                .description("Choose a solid background or leave this panel transparent.")
                                .visibleWhen(() -> cfg.infoPerformance && cfg.infoSplit && cfg.infoPanelStyles),
                        new ColorSetting("Performance Fill", () -> cfg.infoPerformanceBgColor, v -> cfg.infoPerformanceBgColor = v)
                                .resetDefault(() -> defaults.infoPerformanceBgColor)
                                .description("Background color and opacity for the Performance panel.")
                                .visibleWhen(() -> cfg.infoPerformance && cfg.infoSplit && cfg.infoPanelStyles
                                        && cfg.infoPerformanceBgMode == AuroraConfig.HudBackground.SOLID),
                        new ColorSetting("Position Text", () -> cfg.infoPositionColor, v -> cfg.infoPositionColor = v)
                                .resetDefault(() -> defaults.infoPositionColor)
                                .description("Text color for the Position panel.")
                                .visibleWhen(() -> cfg.infoPosition && cfg.infoSplit && cfg.infoPanelStyles),
                        new EnumSetting<>("Position Background", FLAT_BACKGROUNDS,
                                () -> cfg.infoPositionBgMode, v -> cfg.infoPositionBgMode = v)
                                .resetDefault(() -> defaults.infoPositionBgMode)
                                .description("Choose a solid background or leave this panel transparent.")
                                .visibleWhen(() -> cfg.infoPosition && cfg.infoSplit && cfg.infoPanelStyles),
                        new ColorSetting("Position Fill", () -> cfg.infoPositionBgColor, v -> cfg.infoPositionBgColor = v)
                                .resetDefault(() -> defaults.infoPositionBgColor)
                                .description("Background color and opacity for the Position panel.")
                                .visibleWhen(() -> cfg.infoPosition && cfg.infoSplit && cfg.infoPanelStyles
                                        && cfg.infoPositionBgMode == AuroraConfig.HudBackground.SOLID),
                        new ColorSetting("World Text", () -> cfg.infoWorldColor, v -> cfg.infoWorldColor = v)
                                .resetDefault(() -> defaults.infoWorldColor)
                                .description("Text color for the World panel.")
                                .visibleWhen(() -> cfg.infoWorld && cfg.infoSplit && cfg.infoPanelStyles),
                        new EnumSetting<>("World Background", FLAT_BACKGROUNDS,
                                () -> cfg.infoWorldBgMode, v -> cfg.infoWorldBgMode = v)
                                .resetDefault(() -> defaults.infoWorldBgMode)
                                .description("Choose a solid background or leave this panel transparent.")
                                .visibleWhen(() -> cfg.infoWorld && cfg.infoSplit && cfg.infoPanelStyles),
                        new ColorSetting("World Fill", () -> cfg.infoWorldBgColor, v -> cfg.infoWorldBgColor = v)
                                .resetDefault(() -> defaults.infoWorldBgColor)
                                .description("Background color and opacity for the World panel.")
                                .visibleWhen(() -> cfg.infoWorld && cfg.infoSplit && cfg.infoPanelStyles
                                        && cfg.infoWorldBgMode == AuroraConfig.HudBackground.SOLID),
                        new SectionHeaderSetting("Appearance").visibleWhen(() -> !cfg.infoSplit || !cfg.infoPanelStyles),
                        new ColorSetting("Text Color", () -> cfg.infoModuleTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.infoModuleTextColor, v -> cfg.infoModuleTextColor = v).resetDefault(() -> cfg.infoModuleTextColor, () -> defaults.infoModuleTextColor, () -> defaults.infoModuleTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.infoModuleTextColor)
                                .description("Text color for this HUD only. Reset restores its default color.").visibleWhen(() -> !cfg.infoSplit || !cfg.infoPanelStyles),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.infoBgMode, v -> cfg.infoBgMode = v).resetDefault(() -> defaults.infoBgMode)
                                .description("Backdrop drawn behind the HUD text (None or Solid).").visibleWhen(() -> !cfg.infoSplit || !cfg.infoPanelStyles),
                        new ColorSetting("Background Color",
                                () -> cfg.infoBgColor, v -> cfg.infoBgColor = v).resetDefault(() -> defaults.infoBgColor)
                                .visibleWhen(() -> (!cfg.infoSplit || !cfg.infoPanelStyles) && cfg.infoBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Info HUD panel when Background is Solid.")
                ),
                List.of("info", "showCoords", "showFps"));

        addWithSettings("cps",
                "The card controls the Standalone HUD. Keystrokes can show CPS independently.",
                () -> cfg.cpsEnabled, v -> cfg.cpsEnabled = v,
                List.of(
                        new SectionHeaderSetting("Show in"),
                        keystrokesCps(cfg, defaults),
                        jump("Linked · Keystrokes", "keystrokes", "CPS in Keystrokes"),
                        new SectionHeaderSetting("Standalone HUD"),
                        HudControls.layout("cps"),
                        new ColorSetting("Text Color", () -> cfg.cpsTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.cpsTextColor, v -> cfg.cpsTextColor = v).resetDefault(() -> cfg.cpsTextColor, () -> defaults.cpsTextColor, () -> defaults.cpsTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.cpsTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.cpsBgMode, v -> cfg.cpsBgMode = v).resetDefault(() -> defaults.cpsBgMode)
                                .description("Backdrop style behind the CPS HUD counter."),
                        new ColorSetting("Background Color",
                                () -> cfg.cpsBgColor, v -> cfg.cpsBgColor = v).resetDefault(() -> defaults.cpsBgColor)
                                .visibleWhen(() -> cfg.cpsBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the CPS HUD panel when Background is Solid.")
                ), List.of("cps", "keystrokesShowCps"));

        addWithSettings("armor_hud",
                "Displays your equipped armor pieces — and optionally your main and off hands — with their remaining durability on the HUD. Empty slots are never drawn. Lets you watch your protection at a glance without opening the inventory, so you know when to repair or swap before something breaks mid-fight.",
                () -> cfg.armorHudEnabled, v -> cfg.armorHudEnabled = v,
                List.of(
                        new SectionHeaderSetting("Display"),
                        new BooleanSetting("Show Main Hand",
                                () -> cfg.armorHudShowMainHand,
                                v -> cfg.armorHudShowMainHand = v).resetDefault("armorHudShowMainHand", () -> defaults.armorHudShowMainHand)
                                .description("Adds your held main-hand item to the strip when not empty."),
                        new BooleanSetting("Show Off Hand",
                                () -> cfg.armorHudShowOffHand,
                                v -> cfg.armorHudShowOffHand = v).resetDefault("armorHudShowOffHand", () -> defaults.armorHudShowOffHand)
                                .description("Adds your held off-hand item to the strip when not empty."),
                        new BooleanSetting("Horizontal Layout",
                                () -> cfg.armorHorizontal,
                                v -> cfg.armorHorizontal = v).resetDefault("armorHorizontal", () -> defaults.armorHorizontal)
                                .description("Arranges armor slots side by side instead of stacked vertically."),
                        new EnumSetting<>("Durability Format",
                                AuroraConfig.ArmorDurabilityFormat.class,
                                () -> cfg.armorDurabilityFormat,
                                v -> cfg.armorDurabilityFormat = v).resetDefault(() -> defaults.armorDurabilityFormat)
                                .description("How remaining armor durability is shown (percentage, remaining uses, or hidden)."),
                        new BooleanSetting("Durability Bars",
                                () -> cfg.armorShowDurabilityBars,
                                v -> cfg.armorShowDurabilityBars = v).resetDefault("armorShowDurabilityBars", () -> defaults.armorShowDurabilityBars)
                                .description("Draws Minecraft's colored durability bars across each piece."),
                        HudControls.layout("armor"),
                        new SectionHeaderSetting("Appearance"),
                        new ColorSetting("Text Color", () -> cfg.armorHudTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.armorHudTextColor, v -> cfg.armorHudTextColor = v).resetDefault(() -> cfg.armorHudTextColor, () -> defaults.armorHudTextColor, () -> defaults.armorHudTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.armorHudTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Background", AuroraConfig.HudBackground.class,
                                () -> cfg.armorHudBgMode, v -> cfg.armorHudBgMode = v).resetDefault(() -> defaults.armorHudBgMode)
                                .valueDescriptions(bg -> switch (bg) {
                                    case NONE -> "No background behind the armor icons.";
                                    case SOLID -> "Fills a panel behind the armor icons with the color below.";
                                    case VANILLA -> "Shows pieces on Minecraft's hotbar strip with durability text beside it.";
                                }),
                        new ColorSetting("Background Color",
                                () -> cfg.armorHudBgColor, v -> cfg.armorHudBgColor = v).resetDefault(() -> defaults.armorHudBgColor)
                                .visibleWhen(() -> cfg.armorHudBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Armor HUD panel when Background is Solid.")
                ),
                List.of("armorHud", "armorHorizontal", "armorShowDurabilityBars", "armorDurabilityFormat"));

        addWithSettings("inventory_hud",
                "Displays your main 27-slot inventory grid on the HUD — and optionally your hotbar — so you can check supplies, pearls, totems, and blocks at a glance without opening the inventory screen.",
                () -> cfg.inventoryHudEnabled, v -> cfg.inventoryHudEnabled = v,
                List.of(
                        new SectionHeaderSetting("Display & Layout"),
                        new BooleanSetting("Show Hotbar",
                                () -> cfg.inventoryHudShowHotbar, v -> cfg.inventoryHudShowHotbar = v).resetDefault("inventoryHudShowHotbar", () -> defaults.inventoryHudShowHotbar)
                                .description("Adds the 9 hotbar slots below the main inventory."),
                        new BooleanSetting("Compact Mode",
                                () -> cfg.inventoryHudCompact, v -> cfg.inventoryHudCompact = v).resetDefault("inventoryHudCompact", () -> defaults.inventoryHudCompact)
                                .description("Packs only occupied items into a tight grid instead of keeping the fixed 9×3 slot positions."),
                        new BooleanSetting("Show Stack Counts",
                                () -> cfg.inventoryHudShowCounts, v -> cfg.inventoryHudShowCounts = v).resetDefault("inventoryHudShowCounts", () -> defaults.inventoryHudShowCounts)
                                .description("Shows item stack counts in each slot. Durability bars and cooldown overlays stay visible."),
                        new BooleanSetting("Hide When Empty",
                                () -> cfg.inventoryHudHideWhenEmpty, v -> cfg.inventoryHudHideWhenEmpty = v).resetDefault("inventoryHudHideWhenEmpty", () -> defaults.inventoryHudHideWhenEmpty)
                                .description("Hides the overlay during gameplay whenever all shown slots are empty."),
                        HudControls.layout("inventory"),
                        new SectionHeaderSetting("Appearance"),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.inventoryHudBgMode, v -> cfg.inventoryHudBgMode = v).resetDefault(() -> defaults.inventoryHudBgMode)
                                .description("Solid adds a colored panel with slot dividers. None shows only the items."),
                        new ColorSetting("Background Color",
                                () -> cfg.inventoryHudBgColor, v -> cfg.inventoryHudBgColor = v).resetDefault(() -> defaults.inventoryHudBgColor)
                                .visibleWhen(() -> cfg.inventoryHudBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Inventory HUD panel when Background is Solid.")
                ),
                List.of("inventoryHud"));

        addWithSettings("reach_display",
                "Shows the distance from your eyes to the point you targeted on the last entity you attacked. The reading fades after five seconds. It measures your own attack and does not confirm server damage.",
                () -> cfg.reachEnabled, v -> cfg.reachEnabled = v,
                List.of(
                        new SectionHeaderSetting("Appearance"),
                        HudControls.layout("reach"),
                        new ColorSetting("Text Color", () -> cfg.reachDisplayTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.reachDisplayTextColor, v -> cfg.reachDisplayTextColor = v).resetDefault(() -> cfg.reachDisplayTextColor, () -> defaults.reachDisplayTextColor, () -> defaults.reachDisplayTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.reachDisplayTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.reachBgMode, v -> cfg.reachBgMode = v).resetDefault(() -> defaults.reachBgMode)
                                .description("Backdrop style behind the Reach Display HUD readout."),
                        new ColorSetting("Background Color",
                                () -> cfg.reachBgColor, v -> cfg.reachBgColor = v).resetDefault(() -> defaults.reachBgColor)
                                .visibleWhen(() -> cfg.reachBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Reach Display panel when Background is Solid.")
                ),
                List.of("reach"));

        addWithSettings("potion_hud",
                "A cleaner replacement for the default status-effect icons, listing your active potion effects with a readable countdown timer. Makes it easy to track when buffs like Strength or Fire Resistance are about to expire so you can re-apply them in time.",
                () -> cfg.potionHudEnabled, v -> cfg.potionHudEnabled = v,
                List.of(
                        new SectionHeaderSetting("Effects"),
                        new SegmentedSetting<>("Vanilla Layout", AuroraConfig.PotionVanillaLayout.class,
                                () -> cfg.potionVanillaLayout, v -> { cfg.potionVanillaLayout = v; AuroraConfig.save(); },
                                AuroraConfig.PotionVanillaLayout::getLabel).resetDefault(() -> defaults.potionVanillaLayout)
                                .description("Used with the Vanilla background. Standard lists each effect with its name, tier and timer; Condensed shows compact icons with the time left in each corner.")
                                .visibleWhen(() -> cfg.potionBgMode == AuroraConfig.HudBackground.VANILLA),
                        SliderSetting.ofInt("Effects per Line",
                                () -> cfg.potionMaxPerLine, v -> cfg.potionMaxPerLine = v, 1, 12).resetDefault(() -> defaults.potionMaxPerLine)
                                .description("Wraps to a new column or row after this many effects so the list stays on screen."),
                        HudControls.layout("potion"),
                        new SectionHeaderSetting("Appearance"),
                        new EnumSetting<>("Background", AuroraConfig.HudBackground.class,
                                () -> cfg.potionBgMode, v -> cfg.potionBgMode = v).resetDefault(() -> defaults.potionBgMode)
                                .description("Backdrop style behind active status effects (None, Solid, or Vanilla frame)."),
                        new ColorSetting("Background Color",
                                () -> cfg.potionBgColor, v -> cfg.potionBgColor = v).resetDefault(() -> defaults.potionBgColor)
                                .visibleWhen(() -> cfg.potionBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Potion HUD panel when Background is Solid."),
                        new ColorSetting("Text Color", () -> cfg.potionHudTextColor == null ? 0xFFFFFFFF : cfg.potionHudTextColor, v -> cfg.potionHudTextColor = v).resetDefault(() -> cfg.potionHudTextColor, () -> defaults.potionHudTextColor, () -> defaults.potionHudTextColor == null ? 0xFFFFFFFF : defaults.potionHudTextColor)
                                .description("Text color for this HUD only. Reset restores its default color.")
                ),
                List.of("potion"));

        FeatureSetting nametagShowSelf = new BooleanSetting("Show Own Nametag",
                () -> cfg.nametagStyleShowSelf, v -> cfg.nametagStyleShowSelf = v).resetDefault("nametagStyleShowSelf", () -> defaults.nametagStyleShowSelf)
                .description("Shows your own nametag above your head in third-person views (F5).");
        FeatureSetting nametagTextShadow = new BooleanSetting("Text Shadow",
                () -> cfg.nametagStyleTextShadow, v -> cfg.nametagStyleTextShadow = v).resetDefault("nametagStyleTextShadow", () -> defaults.nametagStyleTextShadow)
                .description("Draws a drop shadow behind floating nametag text for extra readability, especially with low background opacity.");
        FeatureSetting nametagCustomBg = new BooleanSetting("Custom Background",
                () -> cfg.nametagStyleCustomBackground, v -> cfg.nametagStyleCustomBackground = v).resetDefault("nametagStyleCustomBackground", () -> defaults.nametagStyleCustomBackground)
                .description("Overrides vanilla's nametag background box opacity instead of using Minecraft's global Text Background Opacity.");
        FeatureSetting nametagBgOpacity = SliderSetting.of("Background Opacity",
                () -> cfg.nametagStyleBgOpacity, v -> cfg.nametagStyleBgOpacity = v, 0.0, 1.0, 0.05).resetDefault(() -> defaults.nametagStyleBgOpacity).percent()
                .visibleWhen(() -> cfg.nametagStyleCustomBackground)
                .description("Opacity of the dark plate behind floating nametags. 0% hides the box completely; 25% matches vanilla.");
        FeatureSetting nametagScale = SliderSetting.of("Nametag Scale",
                () -> cfg.nametagStyleScale, v -> cfg.nametagStyleScale = v, 0.5, 2.0, 0.1).resetDefault(() -> defaults.nametagStyleScale)
                .valueFormatter(v -> String.format(java.util.Locale.ROOT, "%.1fx", v))
                .description("Uniform size multiplier for floating entity and player nametags.");
        FeatureSetting nametagLogo = new BooleanSetting("Show Aurora Logo",
                () -> cfg.nametagAuroraLogo, v -> cfg.nametagAuroraLogo = v)
                .resetDefault("nametagAuroraLogo", () -> defaults.nametagAuroraLogo)
                .description("Show shared Aurora logos on nametags and in the tab list for players loaded in your world. Streamer Mode hides the logo with the name.");
        FeatureSetting shareLogo = new BooleanSetting("Share Aurora Logo",
                () -> cfg.shareAuroraLogo, v -> cfg.shareAuroraLogo = v)
                .resetDefault("shareAuroraLogo", () -> defaults.shareAuroraLogo)
                .description("Tell servers you use Aurora at login and share your badge with players through skin settings. Applies across profiles. Reconnect after changing this to update both.");
        // The master switch and profile reset affect local decorations only.
        // Share Aurora Logo is an installation preference with its own row reset.
        addWithSettings("nametags",
                "Style floating names, show player details and manage Aurora logos. Turning off Nametags leaves logo sharing unchanged.",
                () -> cfg.nametagsEnabled, v -> cfg.nametagsEnabled = v,
                List.of(
                        new SectionHeaderSetting("Appearance"),
                        nametagShowSelf, nametagScale, nametagTextShadow, nametagCustomBg, nametagBgOpacity,
                        new SectionHeaderSetting("Player Details"),
                        nametagPing(cfg, defaults),
                        new BooleanSetting("Show Totem Pops",
                                () -> cfg.nametagTotemPopsEnabled, v -> cfg.nametagTotemPopsEnabled = v)
                                .resetDefault("nametagTotemPopsEnabled", () -> defaults.nametagTotemPopsEnabled)
                                .description("Shows other players' totem pop counts on their nametags."),
                        nametagLogo,
                        new SectionHeaderSetting("Logo sharing"),
                        new SectionFooterSetting("Servers learn you use Aurora at login. Players can see your badge through skin settings. Applies to all profiles, even with Nametags off. Reconnect to update."),
                        shareLogo),
                List.of("nametag"));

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
        addWithSettings("streamer_mode",
                "Hide identifying details on your screen without changing what the server sees.",
                () -> cfg.streamerModeEnabled, v -> cfg.streamerModeEnabled = v,
                List.of(new SectionHeaderSetting("My identity"),
                        new StatusRow("Name preview", () -> cfg.streamerHideOwnName ? cfg.streamerSelfAlias : "Minecraft name"),
                        new SectionFooterSetting("Covers your name in chat, the tab list, title screen and nametag. Skin masking also applies in the world."),
                        streamerHideOwnName, streamerSelfAlias, streamerHideOwnSkin,
                        new SectionHeaderSetting("World & server"),
                        new SectionFooterSetting("Masks server addresses in menus and chat. Hides XYZ, chunk and relative height on Info HUD and coordinates on Minimap."),
                        streamerHideServerAddress, streamerHideCoords,
                        new SectionHeaderSetting("Other Players"),
                        streamerHideOtherNames, streamerOpponentLabel, streamerOpponentNumbered,
                        streamerOpponentColorEnabled, streamerOpponentColor,
                        new WorldSample(WorldSample.Mode.OPPONENT),
                        new SectionFooterSetting("Covers nametags, tab names and chat mentions. Check recorded names, chat and voices before sharing."),
                        new SectionHeaderSetting("Before sharing"),
                        jump("Share Aurora Logo", "nametags", "Share Aurora Logo"),
                        jump("Memory export checks", "memory", "Voice & Privacy"),
                        mappingAction("Pulsar · Anonymize reports", "Review report privacy", parent ->
                                com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(),
                                        new dev.phenomena.gui.screens.PhenomenaScreen(parent).showSetting("Anonymize reports")))),
                List.of("streamer"));

        addWithSettings("ping",
                "The card controls the Standalone HUD. Tab List and Nametags have their own linked display switches.",
                () -> cfg.pingHudEnabled, v -> cfg.pingHudEnabled = v,
                List.of(
                        new SectionHeaderSetting("Show in"),
                        nametagPing(cfg, defaults),
                        jump("Linked · Nametags", "nametags", "Ping on Nametags"),
                        tabPing(cfg, defaults),
                        pageLink("Linked · Tab List", "World & HUD", "Ping in Tab List"),
                        new SectionHeaderSetting("Standalone HUD"),
                        HudControls.layout("ping"),
                        new StatusRow("Latency color", () -> cfg.pingHudTextColor == null ? "Automatic" : "Custom"),
                        ButtonSetting.semantic("Automatic latency color", "Use", () -> {
                            cfg.pingHudTextColor = null;
                            AuroraConfig.save();
                        }).description("Use latency to choose the Ping HUD color.").visibleWhen(() -> cfg.pingHudTextColor != null),
                        new ColorSetting("Text Color", () -> cfg.pingHudTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.pingHudTextColor, v -> cfg.pingHudTextColor = v).resetDefault(() -> cfg.pingHudTextColor, () -> defaults.pingHudTextColor, () -> defaults.pingHudTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.pingHudTextColor)
                                .description("Text color for the Ping HUD. Default follows your latency (green, yellow, red)."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.pingHudBgMode, v -> cfg.pingHudBgMode = v).resetDefault(() -> defaults.pingHudBgMode)
                                .description("Backdrop style behind the Ping HUD readout."),
                        new ColorSetting("Background Color",
                                () -> cfg.pingHudBgColor, v -> cfg.pingHudBgColor = v).resetDefault(() -> defaults.pingHudBgColor)
                                .visibleWhen(() -> cfg.pingHudBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Ping HUD panel when Background is Solid.")
                ),
                List.of("pingHud", "tabPingEnabled", "nametagPingEnabled"));

        addWithSettings("totem_pop",
                "Counts how many Totems of Undying you've popped, and optionally tracks nearby players' pops too. In crystal PvP and similar fights, knowing how many totems an opponent has burned through tells you how close they are to being finishable.",
                () -> cfg.totemPopEnabled, v -> cfg.totemPopEnabled = v,
                List.of(
                        new SectionHeaderSetting("Tracking"),
                        new BooleanSetting("Show Other Players",
                                () -> cfg.totemShowOthers, v -> cfg.totemShowOthers = v).resetDefault("totemShowOthers", () -> defaults.totemShowOthers)
                                .description("Adds HUD lines for nearby players' pop counts."),
                        SliderSetting.ofInt("Max Other Players",
                                () -> cfg.totemTopOthers, v -> cfg.totemTopOthers = v, 1, 10).resetDefault(() -> defaults.totemTopOthers)
                                .visibleWhen(() -> cfg.totemShowOthers)
                                .description("Maximum number of other players shown on the Totem Pop HUD."),
                        new BooleanSetting("Reset on Death",
                                () -> cfg.totemResetOnDeath, v -> cfg.totemResetOnDeath = v).resetDefault("totemResetOnDeath", () -> defaults.totemResetOnDeath)
                                .description("Resets your own counter to 0 whenever you die."),
                        new KeybindSetting("Reset Counter Key",
                                () -> cfg.totemResetKey, v -> cfg.totemResetKey = v).resetDefault(() -> defaults.totemResetKey).keyId("key.aurora.totem_reset")
                                .description("Clear your totem pop count and all tracked players' counts."),
                        ButtonSetting.semantic("Reset Now", "Reset",
                                () -> {
                                    com.aurora.client.feature.impl.TotemPopFeature f =
                                            com.aurora.client.feature.impl.TotemPopFeature.get();
                                    if (f != null) f.resetAll();
                                })
                                .description("Clears all tracked totem pop counters for this session immediately."),
                        new SectionHeaderSetting("HUD Appearance"),
                        HudControls.layout("totem_pop"),
                        new ColorSetting("Text Color", () -> cfg.totemPopTextColor == null ? com.aurora.client.theme.HudText.color(cfg.hudColor) : cfg.totemPopTextColor, v -> cfg.totemPopTextColor = v).resetDefault(() -> cfg.totemPopTextColor, () -> defaults.totemPopTextColor, () -> defaults.totemPopTextColor == null ? (defaults.hudColor == 0 ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ACCENT) : defaults.hudColor) : defaults.totemPopTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.totemPopBgMode, v -> cfg.totemPopBgMode = v).resetDefault(() -> defaults.totemPopBgMode)
                                .description("Backdrop style behind the Totem Pop Counter HUD."),
                        new ColorSetting("Background Color",
                                () -> cfg.totemPopBgColor, v -> cfg.totemPopBgColor = v).resetDefault(() -> defaults.totemPopBgColor)
                                .visibleWhen(() -> cfg.totemPopBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Totem Pop HUD panel when Background is Solid.")
                ),
                List.of("totemPop", "totemShowOthers", "totemTopOthers", "totemReset"));

        // ---- Better Hitreg (BetterHitreg by Jass, integrated with permission) ----
        // Only the custom client-side hitreg remains (owner direction
        // 2026-11-15): tracking, audio, render overlays, the practice arena,
        // colors and keybinds were removed. Reset covers the "hitreg" prefix
        // explicitly (the id-derived "betterHitreg" would match none).
        {
            List<FeatureSetting> hitregRows = new ArrayList<>();
            hitregRows.add(new SectionHeaderSetting("Hit feedback"));
            hitregRows.add(hitregToggle(com.aurora.client.hitreg.settings.Toggle.TOGGLE, "Predict hit feedback", () -> defaults.hitregCustomHitreg)
                    .description("Predict sounds, hurt animations and particles locally. The server still decides which hits count."));
            hitregRows.add(new SectionFooterSetting("Predict sounds, hurt animations and particles locally. The server still decides which hits count."));
            hitregRows.add(SliderSetting.ofInt("Feedback delay",
                    () -> cfg.hitregDelayMs, v -> cfg.hitregDelayMs = v, 0, 300, 10).resetDefault(() -> defaults.hitregDelayMs)
                    .valueFormatter(v -> Math.round(v) + " ms")
                    .disabled(() -> !com.aurora.client.hitreg.settings.Toggle.TOGGLE.get())
                    .description("Off waits for the server. With prediction on, 0 ms plays feedback on the next frame."));
            hitregRows.add(new SectionFooterSetting("Off waits for the server. With prediction on, 0 ms plays feedback on the next frame."));
            hitregRows.add(hitregToggle(com.aurora.client.hitreg.settings.Toggle.SAFE_REGS_ONLY, "Safe Regs Only", () -> defaults.hitregSafeRegsOnly)
                    .disabled(() -> !com.aurora.client.hitreg.settings.Toggle.TOGGLE.get())
                    .description("Skip uncertain hits, including your first hit on a target and hits during another player’s attack."));
            hitregRows.add(new SectionFooterSetting("Skip uncertain hits, including your first hit on a target and hits during another player’s attack."));
            hitregRows.add(hitregToggle(com.aurora.client.hitreg.settings.Toggle.IGNORE_SHIELD_HOLDERS, "Ignore Shield Holders", () -> defaults.hitregIgnoreShieldHolders)
                    .disabled(() -> !com.aurora.client.hitreg.settings.Toggle.TOGGLE.get())
                    .description("Skip players carrying a shield in either hand, even when lowered."));
            hitregRows.add(new SectionFooterSetting("Skip players carrying a shield in either hand, even when lowered."));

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
                        new SectionHeaderSetting("Waypoints"),
                        ButtonSetting.semantic("Manage Waypoints…",
                                () -> {
                                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                                    if (mc != null) {
                                        com.aurora.client.adapter.NativeUi.setScreen(mc, new WaypointManagerScreen(com.aurora.client.adapter.NativeUi.screen(mc)));
                                    }
                                })
                                .description("Manage waypoints, choose icons and organize folders."),
                        ButtonSetting.semantic("Drop at Current Position", "Drop",
                                () -> {
                                    com.aurora.client.feature.impl.WaypointFeature feat =
                                            com.aurora.client.feature.impl.WaypointFeature.get();
                                    if (feat != null) {
                                        feat.dropAtPlayer("Waypoint", 0xFFFFAA00, false);
                                    }
                                })
                                .description("Adds a waypoint at your current block position."),
                        new StatusRow("Visibility", () -> cfg.waypointsEnabled ? "In-world markers on" : "In-world markers off"),
                        new StatusRow("Folders", () -> WaypointManagerScreen.hiddenSummary()),
                        mappingAction("Manage folders", "Hide or show a folder across worlds. Edit a waypoint to check its own visibility.", screen ->
                                com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(),
                                        new WaypointManagerScreen(screen).folderPicker())),
                        new BooleanSetting("Show Label",
                                () -> cfg.waypointShowLabel, v -> cfg.waypointShowLabel = v).resetDefault("waypointShowLabel", () -> defaults.waypointShowLabel)
                                .description("Shows floating waypoint labels. Open Edit label on a waypoint to choose its item, text, layout and distance."),
                        SliderSetting.ofInt("In-World Range", () -> cfg.waypointMaxDistance,
                                v -> cfg.waypointMaxDistance = v, 64, 30000, 500).resetDefault(() -> defaults.waypointMaxDistance)
                                .description("Maximum distance for minimap and in-world markers. World Map follows its viewport. Hidden points and folders stay hidden."),
                        SliderSetting.ofInt("Visible Marker Limit", () -> cfg.waypointMaxVisible,
                                v -> cfg.waypointMaxVisible = v, 8, 128, 8).resetDefault(() -> defaults.waypointMaxVisible)
                                .description("Maximum nearby markers shown on maps and in-world. Your destination has priority."),
                        SliderSetting.ofInt("World Beam Limit", () -> cfg.waypointWorldMarkerLimit,
                                v -> cfg.waypointWorldMarkerLimit = v, 1, 64, 4).resetDefault(() -> defaults.waypointWorldMarkerLimit)
                                .description("Maximum in-world beams and block highlights drawn at once. Your destination draws first."),

                        new StatusRow("Other maps", () -> "Minimap markers " + (cfg.minimapShowWaypoints ? "on" : "off")
                                + " · World Map names " + (cfg.worldMapShowWaypointNames ? "on" : "off")),
                        mapLink("minimap", "Minimap", "Show Waypoints", () -> cfg.minimapShowWaypoints),
                        mapLink("world_map", "World Map", "Waypoint Names", () -> cfg.worldMapShowWaypointNames),
                        new SectionHeaderSetting("Appearance"),
                        new EnumSetting<>("Display Style", AuroraConfig.WaypointDisplay.class,
                                () -> cfg.waypointDisplay, v -> cfg.waypointDisplay = v).resetDefault(() -> defaults.waypointDisplay)
                                .description("Beam rises from the marked block toward the sky. Block highlights the floor. Both combines them."),
                        SliderSetting.of("Beam Width",
                                () -> cfg.waypointBeamWidth, v -> cfg.waypointBeamWidth = v, 0.1, 1.0, 0.1).resetDefault(() -> defaults.waypointBeamWidth)
                                .disabled(() -> cfg.waypointDisplay == AuroraConfig.WaypointDisplay.BLOCK)
                                .description("Width of vertical waypoint beacon beams."),
                        SliderSetting.ofInt("Block Highlight Radius",
                                () -> cfg.waypointBlockRadius, v -> cfg.waypointBlockRadius = v, 0, 4).resetDefault(() -> defaults.waypointBlockRadius)
                                .disabled(() -> cfg.waypointDisplay == AuroraConfig.WaypointDisplay.BEAM)
                                .description("Size of a single waypoint highlight (0 = one block, 1 = 3×3). Multi-block marks keep their exact shape."),
                        new ColorSetting("Block Outline", () -> cfg.waypointBlockOutlineColorOverride,
                                v -> cfg.waypointBlockOutlineColorOverride = v)
                                .resetDefault(() -> defaults.waypointBlockOutlineColorOverride).opaqueOnly()
                                .disabled(() -> cfg.waypointDisplay == AuroraConfig.WaypointDisplay.BEAM)
                                .description("Set one outline color. Reset to follow each waypoint's color."),
                        SliderSetting.of("Label Scale",
                                () -> cfg.waypointLabelScale, v -> cfg.waypointLabelScale = v, 0.5, 2.5, 0.1).resetDefault(() -> defaults.waypointLabelScale)
                                .description("Text scale of floating in-world waypoint labels."),

                        new SectionHeaderSetting("Drop & shortcuts"),
                        new StatusRow("Drop gesture", () -> cfg.waypointMultiBlockDrop
                                ? "Tap for one block · hold to paint up to 64" : "Tap for one block"),
                        new KeybindSetting("Drop Key",
                                () -> cfg.waypointDropKey, v -> cfg.waypointDropKey = v).resetDefault(() -> defaults.waypointDropKey).keyId("key.aurora.waypoint_drop")
                                .description("Select the key field to bind Drop. Tap for one block · hold to paint up to 64 with Multi-Block Drop."),
                        new BooleanSetting("Multi-Block Drop",
                                () -> cfg.waypointMultiBlockDrop, v -> cfg.waypointMultiBlockDrop = v)
                                .resetDefault("waypointMultiBlockDrop", () -> defaults.waypointMultiBlockDrop)
                                .description("Paint while moving or aim with the crosshair. Release to save one waypoint."),
                        new BooleanSetting("Paint with Crosshair",
                                () -> cfg.waypointPaintCrosshair, v -> cfg.waypointPaintCrosshair = v)
                                .resetDefault("waypointPaintCrosshair", () -> defaults.waypointPaintCrosshair)
                                .description("Hold the Drop Key and aim at blocks to paint a wall or structure. Only blocks under the crosshair are marked.")
                                .visibleWhen(() -> cfg.waypointMultiBlockDrop),
                        new StatusRow("Release to save", () -> cfg.waypointPaintCrosshair ? "Aim at blocks" : "Walk over blocks")
                                .visibleWhen(() -> cfg.waypointMultiBlockDrop),
                        new KeybindSetting("Open Manager Key",
                                () -> cfg.waypointManagerKey, v -> cfg.waypointManagerKey = v).resetDefault(() -> defaults.waypointManagerKey).keyId("key.aurora.waypoint_manager")
                                .description("Press to open the Waypoint Manager screen. Defaults to unbound."),

                        new SectionHeaderSetting("Death Waypoints"),
                        new BooleanSetting("Death Waypoint",
                                () -> cfg.deathWaypointEnabled, v -> cfg.deathWaypointEnabled = v).resetDefault("deathWaypointEnabled", () -> defaults.deathWaypointEnabled)
                                .description("Automatically drops a waypoint where you die."),
                        new EnumSetting<>("Keep death waypoints", DeathRetention.class,
                                () -> cfg.deathWaypointReplacesPrevious ? DeathRetention.LATEST : DeathRetention.KEEP,
                                mode -> cfg.deathWaypointReplacesPrevious = mode == DeathRetention.LATEST)
                                .resetDefault(() -> defaults.deathWaypointReplacesPrevious ? DeathRetention.LATEST : DeathRetention.KEEP)
                                .labels(mode -> mode == DeathRetention.LATEST ? "Latest only" : "Keep up to")
                                .valueDescriptions(mode -> mode == DeathRetention.LATEST
                                        ? "Each death replaces the previous marker, so the maximum does not apply."
                                        : "The oldest marker is removed first.")
                                .description("Choose whether a new death replaces the previous marker or joins a limited history."),
                        SliderSetting.ofInt("Max Death Waypoints",
                                () -> cfg.deathWaypointMaxCount, v -> cfg.deathWaypointMaxCount = v, 1, 20).resetDefault(() -> defaults.deathWaypointMaxCount)
                                .description("Keeps this many death markers. The oldest marker is removed first.")
                                .visibleWhen(() -> !cfg.deathWaypointReplacesPrevious),
                        new SectionFooterSetting("Latest only replaces the previous marker, so the maximum does not apply.")
                                .visibleWhen(() -> cfg.deathWaypointReplacesPrevious),
                        new ColorSetting("Death Waypoint Color",
                                () -> cfg.deathWaypointColor, v -> cfg.deathWaypointColor = v).resetDefault(() -> defaults.deathWaypointColor)
                                .description("Marker color used for automatic death waypoints.")
                ),
                List.of("waypoint", "deathWaypoint"));

        addWithSettings("minimap",
                "A top-down map of the world around you, shown as a HUD overlay. Renders terrain sampled from loaded chunks, with waypoints and nearby entities drawn as colored dots. Optional circular frame, auto-rotation to match your facing, and a compass so you always know where north is.",
                () -> cfg.minimapEnabled, v -> cfg.minimapEnabled = v,
                List.of(
                        new SectionHeaderSetting("Map & Size"),
                        HudControls.layout("minimap"),
                        new KeybindSetting("Toggle Key",
                                () -> cfg.minimapToggleKey, v -> cfg.minimapToggleKey = v).resetDefault(() -> defaults.minimapToggleKey).keyId("key.aurora.minimap_toggle")
                                .description("Show or hide the minimap overlay independently of the World Map. Defaults to unbound."),
                        SliderSetting.ofInt("Size",
                                () -> cfg.minimapSize, v -> cfg.minimapSize = v, 64, 256, 8).resetDefault(() -> defaults.minimapSize)
                                .valueFormatter(v -> Math.round(v) + " px")
                                .description("Width and height of the minimap on screen (128 px default)."),
                        SliderSetting.ofInt("Zoom (blocks across)",
                                () -> cfg.minimapZoom, v -> cfg.minimapZoom = v, 16, 256, 8).resetDefault(() -> defaults.minimapZoom)
                                .description("Blocks shown across the minimap. Lower zooms in closer; higher shows a wider area."),
                        new BooleanSetting("Rotate with Player",
                                () -> cfg.minimapRotateWithPlayer, v -> cfg.minimapRotateWithPlayer = v).resetDefault("minimapRotateWithPlayer", () -> defaults.minimapRotateWithPlayer)
                                .description("Rotates the map so the direction you face is always up. When off, north stays up."),

                        new BooleanSetting("Circular",
                                () -> cfg.minimapCircular, v -> cfg.minimapCircular = v).resetDefault("minimapCircular", () -> defaults.minimapCircular)
                                .description("Draws the minimap as a circle instead of a square."),
                        new SectionHeaderSetting("Overlays"),
                        new BooleanSetting("Show Compass",
                                () -> cfg.minimapShowCompass, v -> cfg.minimapShowCompass = v).resetDefault("minimapShowCompass", () -> defaults.minimapShowCompass)
                                .description("Shows N/E/S/W letters around the edge of the minimap."),
                        new BooleanSetting("Show Self Arrow",
                                () -> cfg.minimapShowSelfArrow, v -> cfg.minimapShowSelfArrow = v).resetDefault("minimapShowSelfArrow", () -> defaults.minimapShowSelfArrow)
                                .description("Shows a center arrow pointing in your facing direction."),
                        new BooleanSetting("Show Biome", () -> cfg.minimapShowBiome, v -> cfg.minimapShowBiome = v).resetDefault("minimapShowBiome", () -> defaults.minimapShowBiome)
                                .description("Shows your current biome name beneath the minimap."),
                        new BooleanSetting("Show Coordinates",
                                () -> cfg.minimapShowCoords, v -> cfg.minimapShowCoords = v).resetDefault("minimapShowCoords", () -> defaults.minimapShowCoords)
                                .description("Shows your X/Y/Z coordinates below the minimap."),
                        new BooleanSetting("Show Waypoints",
                                () -> cfg.minimapShowWaypoints, v -> cfg.minimapShowWaypoints = v).resetDefault("minimapShowWaypoints", () -> defaults.minimapShowWaypoints)
                                .description("Shows your saved waypoints as colored markers on the minimap."),
                        new BooleanSetting("Waypoint Distance",
                                () -> cfg.minimapShowWaypointDistance, v -> cfg.minimapShowWaypointDistance = v).resetDefault("minimapShowWaypointDistance", () -> defaults.minimapShowWaypointDistance)
                                .description("Shows distances for up to four off-map waypoints, prioritizing your destination.")
                                .visibleWhen(() -> cfg.minimapShowWaypoints),
                        new StatusRow("Other maps", () -> "Floating labels " + (cfg.waypointShowLabel ? "on" : "off")
                                + " · World Map names " + (cfg.worldMapShowWaypointNames ? "on" : "off")),
                        mapLink("waypoints", "Waypoints", "Show Label", () -> cfg.waypointShowLabel),
                        mapLink("world_map", "World Map", "Waypoint Names", () -> cfg.worldMapShowWaypointNames),

                        new SectionHeaderSetting("Entities"),
                        new SectionFooterSetting("Check server rules before showing nearby mobs or players."),
                        new BooleanSetting("Show Entities",
                                () -> cfg.minimapShowEntities, v -> cfg.minimapShowEntities = v).resetDefault("minimapShowEntities", () -> defaults.minimapShowEntities)
                                .description("Shows nearby entities as dots on the minimap. Choose which types appear below."),
                        new BooleanSetting("Show Hostile Mobs",
                                () -> cfg.minimapShowHostiles, v -> cfg.minimapShowHostiles = v).resetDefault("minimapShowHostiles", () -> defaults.minimapShowHostiles)
                                .description("Shows hostile mobs as red dots.")
                                .visibleWhen(() -> cfg.minimapShowEntities),
                        new BooleanSetting("Show Passive Mobs",
                                () -> cfg.minimapShowPassives, v -> cfg.minimapShowPassives = v).resetDefault("minimapShowPassives", () -> defaults.minimapShowPassives)
                                .description("Shows passive mobs as green dots.")
                                .visibleWhen(() -> cfg.minimapShowEntities),
                        new BooleanSetting("Show Players",
                                () -> cfg.minimapShowPlayers, v -> cfg.minimapShowPlayers = v).resetDefault("minimapShowPlayers", () -> defaults.minimapShowPlayers)
                                .description("Shows other players as white dots on the minimap.")
                                .visibleWhen(() -> cfg.minimapShowEntities),

                        new SectionHeaderSetting("Terrain & Colors"),
                        new BooleanSetting("Show Terrain",
                                () -> cfg.minimapShowTerrain, v -> cfg.minimapShowTerrain = v).resetDefault("minimapShowTerrain", () -> defaults.minimapShowTerrain)
                                .description("Draws terrain from explored chunks. Turn off for a blank map with overlays only."),
                        new BooleanSetting("Map Backdrop", () -> cfg.minimapBgMode != AuroraConfig.HudBackground.NONE,
                                v -> cfg.minimapBgMode = v ? AuroraConfig.HudBackground.SOLID : AuroraConfig.HudBackground.NONE)
                                .resetDefault(() -> defaults.minimapBgMode != AuroraConfig.HudBackground.NONE)
                                .description("Keep a dark backdrop behind markers when terrain is hidden.")
                                .visibleWhen(() -> !cfg.minimapShowTerrain),
                        SliderSetting.of("Terrain Opacity",
                                () -> cfg.minimapTerrainAlpha, v -> cfg.minimapTerrainAlpha = v, 0.0, 1.0, 0.05).resetDefault(() -> defaults.minimapTerrainAlpha).percent()
                                .description("Opacity of the terrain layer behind overlays.")
                                .visibleWhen(() -> cfg.minimapShowTerrain),
                        new ColorSetting("Border Color",
                                () -> cfg.minimapBorderColor, v -> cfg.minimapBorderColor = v).resetDefault(() -> defaults.minimapBorderColor)
                                .description("Color of the minimap frame and compass letters. Reset follows your theme accent."),
                        new ColorSetting("Coordinate Text Color",
                                () -> cfg.minimapCoordColor, v -> cfg.minimapCoordColor = v).resetDefault(() -> defaults.minimapCoordColor)
                                .description("Color of the X/Y/Z coordinates shown below the minimap.")
                                .visibleWhen(() -> cfg.minimapShowCoords || cfg.minimapShowBiome),
                        mappingAction("World Map data", "Shared capture speed, cache and imports.", screen ->
                                com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(), new FeatureDetailScreen(screen, find("world_map")))),
                        new SectionFooterSetting("Both maps share captured terrain and persistent exploration. Capture continues while either map needs it.")
                ),
                List.of("minimap"));

        addWithSettings("scoreboard",
                "Replaces the vanilla scoreboard sidebar with a HUD module you can move, resize and restyle. Shows the same rows, scores and ordering as vanilla. Off in a fresh install, so existing installs keep vanilla's sidebar.",
                () -> cfg.scoreboardEnabled, v -> cfg.scoreboardEnabled = v,
                List.of(
                        new SectionHeaderSetting("Appearance & Layout"),
                        SliderSetting.of("Extra Scale", () -> cfg.scoreboardScale,
                                v -> cfg.scoreboardScale = v, 0.5, 3.0, 0.1).resetDefault(() -> defaults.scoreboardScale)
                                .description("Multiplies the layout size. Reset here changes only the extra scale."),
                        StatusRow.summary("Effective size", () -> HudControls.scoreboardPercent(cfg) + "%",
                                () -> HudControls.scoreboardPercent(cfg)),
                        new SectionFooterSetting("Server colors stay on names and scores. Plain scores appear in red."),
                        new ColorSetting("Text Color", () -> cfg.scoreboardTextColor == null ? 0xFFFFFFFF : cfg.scoreboardTextColor, v -> cfg.scoreboardTextColor = v).resetDefault(() -> cfg.scoreboardTextColor, () -> defaults.scoreboardTextColor, () -> defaults.scoreboardTextColor == null ? 0xFFFFFFFF : defaults.scoreboardTextColor)
                                .description("Base color for titles and names. Server-colored text and red score numbers keep their colors. Reset restores white."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.scoreboardBackground, v -> cfg.scoreboardBackground = v).resetDefault(() -> defaults.scoreboardBackground)
                                .description("Solid adds a colored panel behind the scoreboard. None shows only the text."),
                        new ColorSetting("Background Color",
                                () -> cfg.scoreboardBgColor, v -> cfg.scoreboardBgColor = v).resetDefault(() -> defaults.scoreboardBgColor)
                                .disabled(() -> cfg.scoreboardBackground != AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the scoreboard panel when Background is Solid."),
                        HudControls.layout("scoreboard")
                ),
                List.of("scoreboard"));

        addWithSettings("vanilla_hud",
                "Move, scale or hide vanilla's boss bar, action bar, titles, subtitles, toasts and advancement pop-ups from Aurora's HUD editor. Off in a fresh install so vanilla HUD placement stays unchanged until enabled.",
                () -> cfg.vanillaHudEnabled, v -> cfg.vanillaHudEnabled = v,
                List.of(
                        new SectionHeaderSetting("Boss & Action Bars"),
                        new BooleanSetting("Show Boss Bar",
                                () -> cfg.vanillaHudShowBossBar, v -> cfg.vanillaHudShowBossBar = v)
                                .resetDefault("vanillaHudShowBossBar", () -> defaults.vanillaHudShowBossBar)
                                .description("Show or hide the vanilla boss health bar. When shown, drag and scale it in the HUD editor."),
                        HudControls.layout("vanilla_boss_bar", "Boss Bar"),
                        new BooleanSetting("Show Action Bar",
                                () -> cfg.vanillaHudShowActionBar, v -> cfg.vanillaHudShowActionBar = v)
                                .resetDefault("vanillaHudShowActionBar", () -> defaults.vanillaHudShowActionBar)
                                .description("Show or hide action bar messages (such as hotbar alerts and server status lines)."),
                        HudControls.layout("vanilla_action_bar", "Action Bar"),
                        new SectionHeaderSetting("Titles & Subtitles"),
                        new BooleanSetting("Show Titles",
                                () -> cfg.vanillaHudShowTitles, v -> cfg.vanillaHudShowTitles = v)
                                .resetDefault("vanillaHudShowTitles", () -> defaults.vanillaHudShowTitles)
                                .description("Show or hide center-screen titles independently of subtitles."),
                        HudControls.layout("vanilla_title", "Titles"),
                        new BooleanSetting("Show Subtitles",
                                () -> cfg.vanillaHudShowSubtitles, v -> cfg.vanillaHudShowSubtitles = v)
                                .resetDefault("vanillaHudShowSubtitles", () -> defaults.vanillaHudShowSubtitles)
                                .description("Show or hide center-screen subtitles independently of titles."),
                        HudControls.layout("vanilla_subtitle", "Subtitles"),
                        new SectionHeaderSetting("Toasts & Advancements"),
                        new BooleanSetting("Show Toasts",
                                () -> cfg.vanillaHudShowToasts, v -> cfg.vanillaHudShowToasts = v)
                                .resetDefault("vanillaHudShowToasts", () -> defaults.vanillaHudShowToasts)
                                .description("Show or hide vanilla system, recipe, tutorial and music toasts."),
                        HudControls.layout("vanilla_toasts", "Toasts"),
                        new BooleanSetting("Show Advancements",
                                () -> cfg.vanillaHudShowAdvancements, v -> cfg.vanillaHudShowAdvancements = v)
                                .resetDefault("vanillaHudShowAdvancements", () -> defaults.vanillaHudShowAdvancements)
                                .description("Show or hide advancement pop-up toasts separately from other toasts."),
                        HudControls.layout("vanilla_advancements", "Advancements")
                ),
                List.of("vanillaHud"));

        addWithSettings("container_preview",
                "Preview stored contents in a grid. Your Ender Chest shows the last contents you viewed on this connection.",
                () -> cfg.containerPreviewEnabled, v -> cfg.containerPreviewEnabled = v,
                List.of(
                        new SectionHeaderSetting("Preview"),
                        new BooleanSetting("Shulker Boxes",
                                () -> cfg.containerPreviewShulker,
                                v -> cfg.containerPreviewShulker = v).resetDefault("containerPreviewShulker", () -> defaults.containerPreviewShulker)
                                .description("Shows a 3x9 slot grid preview when hovering over a Shulker Box in any inventory."),
                        new BooleanSetting("Other Containers", () -> cfg.containerPreviewOtherBlocks,
                                v -> cfg.containerPreviewOtherBlocks = v).resetDefault("containerPreviewOtherBlocks", () -> defaults.containerPreviewOtherBlocks)
                                .description("Carried containers show only contents stored on the item. Open other containers to see inside."),
                        new BooleanSetting("Ender Chest",
                                () -> cfg.containerPreviewEnderChest,
                                v -> cfg.containerPreviewEnderChest = v).resetDefault("containerPreviewEnderChest", () -> defaults.containerPreviewEnderChest)
                                .description("Shows your ender chest contents after you've opened it at least once this session."),
                        new StatusRow("Ender Chest", () -> com.aurora.client.hud.preview.EnderChestSnapshot.hasData()
                                ? "Last opened contents available" : "Open your Ender Chest once"),
                        new ItemExampleSetting(ItemExampleSetting.Example.INVENTORY),
                        new BooleanSetting("Show Stack Counts",
                                () -> cfg.containerPreviewShowCounts,
                                v -> cfg.containerPreviewShowCounts = v).resetDefault("containerPreviewShowCounts", () -> defaults.containerPreviewShowCounts)
                                .description("Shows item stack counts on each slot inside the preview tooltip.")
                ));

        addWithSettings("item_physics",
                "Gives dropped items more natural physics — they lie flat where they land instead of hovering and spinning, and tumble realistically while airborne. Purely cosmetic flair that makes loot on the ground look more grounded and tactile.",
                () -> cfg.itemPhysicsEnabled, v -> cfg.itemPhysicsEnabled = v,
                List.of(
                        new ItemExampleSetting(ItemExampleSetting.Example.DROPS),
                        new BooleanSetting("Lie Flat on Ground",
                                () -> cfg.itemPhysicsFlatOnGround,
                                v -> cfg.itemPhysicsFlatOnGround = v).resetDefault("itemPhysicsFlatOnGround", () -> defaults.itemPhysicsFlatOnGround)
                                .description("Items stop bobbing and lie flat once they land on the ground."),
                        SliderSetting.of("Air Tumble Strength",
                                () -> cfg.itemPhysicsTumbleStrength,
                                v -> cfg.itemPhysicsTumbleStrength = v, 0.0, 2.0, 0.1).resetDefault(() -> defaults.itemPhysicsTumbleStrength)
                                .valueFormatter(v -> v == 0 ? "Off" : Math.round(v * 100) + "%")
                                .description("How much dropped items tumble while falling. Set to 0 to disable.")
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
            particleRows.add(new ParticleRowSetting(id.toString(), humanizeParticleId(id.getPath()), defaults));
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
                        new PairSetting(
                                SliderSetting.of("Main hand",
                                () -> (double) cfg.mainHandDefaultScale,
                                v -> cfg.mainHandDefaultScale = (float) v, 0.5, 1.5, 0.05).resetDefault(() -> (double) defaults.mainHandDefaultScale).percent()
                                .description("Fallback scale for any item held in the main hand that doesn't have a specific scale override below."),
                                SliderSetting.of("Off hand",
                                () -> (double) cfg.offHandDefaultScale,
                                v -> cfg.offHandDefaultScale = (float) v, 0.5, 1.5, 0.05).resetDefault(() -> (double) defaults.offHandDefaultScale).percent()
                                .description("Fallback scale for any item held in the off hand that doesn't have a specific scale override below.")),
                        new SectionFooterSetting("Removing an override restores the hand’s default scale and normal position and rotation."),
                        new ItemScaleSetting(defaults)
                ),
                // "itemScale" covers itemScaleEnabled + the itemScales overrides map;
                // the per-hand defaults have their own field names and need their own
                // prefixes (the FeatureMetadata javadoc's reason resetPrefixes exist).
                List.of("itemScale", "mainHandDefaultScale", "offHandDefaultScale"));

        addWithSettings("held_item_seams",
                "Removes the hairline seams that can appear between the faces of your first-person held items — thin texture-bleed lines that show up at certain camera angles, especially with higher-resolution resource packs. A tiny uniform scale-up (a fraction of a pixel by default) overlaps the adjacent cube faces just enough to hide them without visibly changing the item's size.",
                () -> cfg.fixHeldItemSeams, v -> cfg.fixHeldItemSeams = v,
                List.of(
                        new ItemExampleSetting(ItemExampleSetting.Example.SEAM),
                        SliderSetting.ofInt("Fix Strength",
                                () -> (int) Math.round((cfg.heldItemInflation - 1.0) * 1000.0),
                                v -> cfg.heldItemInflation = 1.0 + v / 1000.0, 0, 50).resetDefault(() -> (int) Math.round((defaults.heldItemInflation - 1.0) * 1000.0))
                                .valueFormatter(v -> v == 0 ? "Off" : Math.round(v) + "‰")
                                .description("Start at 1‰ (0.1%). Use the lowest strength that closes the gaps in your held item.")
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
                        new SegmentedSetting<>("Playback Source", PlaybackSource.class,
                                () -> cfg.mediaLocalMusic ? PlaybackSource.LOCAL_FILES : PlaybackSource.DESKTOP,
                                v -> { cfg.mediaLocalMusic = v == PlaybackSource.LOCAL_FILES; AuroraConfig.save(); },
                                v -> v == PlaybackSource.LOCAL_FILES ? "Local files" : "Desktop")
                                .resetDefault(() -> defaults.mediaLocalMusic ? PlaybackSource.LOCAL_FILES : PlaybackSource.DESKTOP)
                                .description("Use the game directory's music folder instead of desktop controls. Press Play to start in filename order. Turn off to stop."),
                        ButtonSetting.semantic("Music Folder", "Open", MediaPlayback::openFolder)
                                .description("Add Ogg Vorbis, WAV or AIFF songs here. Use Artist - Title as the filename to show both names.")
                                .visibleWhen(() -> cfg.mediaLocalMusic),
                        new MediaPreviewSetting(),
                        new SectionFooterSetting("Full title", () -> MediaPlayback.current().title())
                                .visibleWhen(() -> cfg.reducedMotion && MediaPlayback.current().active()),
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
                        new SectionHeaderSetting("Now Playing HUD"),
                        HudControls.layout("now_playing"),
                        new BooleanSetting("Show Now Playing HUD",
                                () -> cfg.mediaNowPlayingHudEnabled, v -> cfg.mediaNowPlayingHudEnabled = v).resetDefault(() -> defaults.mediaNowPlayingHudEnabled)
                                .description("Show local music on any platform or the active Windows media session."),
                        new BooleanSetting("Live Spectrum", () -> cfg.mediaHudSpectrum, v -> cfg.mediaHudSpectrum = v)
                                .resetDefault(() -> defaults.mediaHudSpectrum)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .valueLine(MediaPlayback::spectrumStatus)
                                .description("Show 16 live frequency bands for local music. Windows desktop playback also needs Desktop Audio below."),
                        new SectionFooterSetting("Desktop Audio analyzes all sound on this Windows output, including calls and other apps. Permission stays on this computer. No recording or upload.")
                                .visibleWhen(() -> com.aurora.client.media.SystemMediaBridge.isWindows() && !cfg.mediaLocalMusic
                                        && cfg.mediaNowPlayingHudEnabled && cfg.mediaHudSpectrum),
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
                                .valueFormatter(v -> Math.round(v) + " px")
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Maximum width of the Now Playing HUD in pixels."),
                        new ColorSetting("Text Color",
                                () -> cfg.mediaHudTextColor, v -> cfg.mediaHudTextColor = v).resetDefault(() -> defaults.mediaHudTextColor)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Text color of the track title and artist on the Now Playing HUD."),
                        new EnumSetting<>("Background", FLAT_BACKGROUNDS,
                                () -> cfg.mediaHudBgMode, v -> cfg.mediaHudBgMode = v).resetDefault(() -> defaults.mediaHudBgMode)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled)
                                .description("Backdrop style behind the Now Playing HUD module."),
                        new ColorSetting("Background Color",
                                () -> cfg.mediaHudBgColor, v -> cfg.mediaHudBgColor = v).resetDefault(() -> defaults.mediaHudBgColor)
                                .visibleWhen(() -> cfg.mediaNowPlayingHudEnabled && cfg.mediaHudBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Now Playing HUD panel when Background is Solid."),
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
                                .description("Lowers the selected player volume.")
                ),
                List.of("media"));

        // Memory (ADR 0012): clips from the always-on buffer, full recordings, the library and the viewer.
        addWithSettings("memory",
                "Save recent play, record full sessions, edit clips and export videos. Capture starts on your next join. Watching leaves your world. The free camera shows past play from new angles, so check your server’s rules.",
                () -> cfg.memoryEnabled, v -> cfg.memoryEnabled = v,
                List.of(
                        ButtonSetting.semantic("Memory Library", "Open", () -> {
                                    var mc = net.minecraft.client.Minecraft.getInstance();
                                    com.aurora.client.adapter.NativeUi.setScreen(mc,
                                            new com.aurora.client.memory.MemoryLibraryScreen(com.aurora.client.adapter.NativeUi.screen(mc)));
                                })
                                .description("Watch, edit and export saved clips, browse projects or restore deleted clips even with capture off."),
                        ButtonSetting.semantic("OBS Studio", "Connect", com.aurora.client.memory.MemoryObs::open)
                                .description("Control screen recording and video clips in local OBS Studio. Choose Replay, OBS video or Both for your keys."),
                        ButtonSetting.semantic("Latest Clip", "Watch", () -> {
                                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                                    com.aurora.client.memory.MemoryViewer.watchLatest(mc, com.aurora.client.adapter.NativeUi.screen(mc));
                                })
                                .description("Plays your most recently saved clip or recording. If you are in a world, it asks before leaving it."),
                        ButtonSetting.semantic("Last Pulsar Fight", "Review", () -> {
                                    var client = net.minecraft.client.Minecraft.getInstance();
                                    dev.phenomena.PhenomenaClient.openLatestFight(com.aurora.client.adapter.NativeUi.screen(client));
                                })
                                .description("Open your latest recorded fight. Compare it with the previous fight, jump to attacks or prepare hit highlights when a Memory clip is available."),
                        ButtonSetting.semantic("Memories Folder", "Open", com.aurora.client.memory.StorageManager::open)
                                .description("Open the folder containing clips, recordings and exports."),
                        StatusRow.summary("Recent play", com.aurora.client.memory.MemoryStatus::recent,
                                com.aurora.client.memory.MemoryStatus::revision),
                        StatusRow.summary("Full recording", com.aurora.client.memory.MemoryStatus::recording,
                                com.aurora.client.memory.MemoryStatus::revision),
                        StatusRow.summary("Voice", com.aurora.client.memory.MemoryStatus::voice,
                                com.aurora.client.memory.MemoryStatus::revision),
                        ButtonSetting.semantic("Memory Storage", "Open", com.aurora.client.memory.StorageManager::settings)
                                .description("Check disk usage, pending recordings and the storage budget."),
                        new SectionHeaderSetting("Save recent play"),
                        new KeybindSetting("Save Clip Key",
                                () -> cfg.memoryClipKey, v -> cfg.memoryClipKey = v).resetDefault(() -> defaults.memoryClipKey).keyId("key.aurora.memory_clip")
                                .description("Saves the last Clip Length of play as a clip."),
                        SliderSetting.ofInt(MemorySettings.LENGTH_SECONDS, cfg, defaults)
                                .valueFormatter(v -> com.aurora.client.memory.MemoryNotices.duration(Math.round(v) * 1000L))
                                .description("How much play a clip covers. A clip can start up to 30 seconds earlier, at the last moment Memory can play from."),
                        SliderSetting.ofInt(MemorySettings.BUFFER_MB, cfg, defaults)
                                .valueFormatter(v -> Math.round(v) + " MB")
                                .description("The most RAM the clip buffer may use. Busy servers and long clips use more; when it runs out, the oldest minutes go first."),
                        new KeybindSetting("Marker Key",
                                () -> cfg.memoryMarkerKey, v -> cfg.memoryMarkerKey = v).resetDefault(() -> defaults.memoryMarkerKey).keyId("key.aurora.memory_marker")
                                .description("Works in both. Mark this moment in the full recording and in clips saved afterwards."),
                        new SectionHeaderSetting("Record from now"),
                        new KeybindSetting("Record Key",
                                () -> cfg.memoryRecordKey, v -> cfg.memoryRecordKey = v).resetDefault(() -> defaults.memoryRecordKey).keyId("key.aurora.memory_record")
                                .description("Starts a recording, and stops and saves it. Recordings are written to disk as you play, so they can be any length."),
                        new KeybindSetting("Pause Recording Key",
                                () -> cfg.memoryPauseKey, v -> cfg.memoryPauseKey = v).resetDefault(() -> defaults.memoryPauseKey).keyId("key.aurora.memory_pause")
                                .description("Pauses the recording and resumes it. Playback skips the paused stretch."),
                        new BooleanSetting("Record When Joining",
                                () -> cfg.memoryAutoRecord, v -> cfg.memoryAutoRecord = v).resetDefault(() -> defaults.memoryAutoRecord)
                                .description("Starts a recording every time you join a world or server."),
                        new BooleanSetting("Keep Recording on Server Switch",
                                () -> cfg.memoryContinueAcrossServers, v -> cfg.memoryContinueAcrossServers = v).resetDefault(() -> defaults.memoryContinueAcrossServers)
                                .description("When a server network moves you to another server, the recording carries on as a new part instead of stopping."),
                        new BooleanSetting("Recording Indicator",
                                () -> cfg.memoryRecordingIndicator, v -> cfg.memoryRecordingIndicator = v).resetDefault(() -> defaults.memoryRecordingIndicator)
                                .description("Show a red dot and recorded time. The microphone icon stays visible whenever your mic is open."),
                        new SectionHeaderSetting("Voice & Privacy"),
                        ButtonSetting.semantic("Microphone & Voice Chat", "Set Up", () -> {
                                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                                    com.aurora.client.adapter.NativeUi.setScreen(mc,
                                            new com.aurora.client.memory.MemoryVoiceScreen(com.aurora.client.adapter.NativeUi.screen(mc)));
                                })
                                .description("Choose a device, test its level and adjust sensitivity. Select tracks separately when exporting."),
                        new BooleanSetting("Record Microphone",
                                () -> cfg.memoryMicrophone, v -> cfg.memoryMicrophone = v).resetDefault(() -> defaults.memoryMicrophone)
                                .description("Records your voice into clips and recordings, on its own track. The microphone is open while you play with Memory on. Nothing is sent anywhere."),
                        new BooleanSetting("Record Voice Chat",
                                () -> cfg.memoryVoiceChat, v -> cfg.memoryVoiceChat = v).resetDefault(() -> defaults.memoryVoiceChat)
                                .description("With the Simple Voice Chat mod, records the players you hear and what you say to them, even with Record Microphone off. Tell them you are recording."),
                        new SectionHeaderSetting("Export Defaults"),
                        new SectionFooterSetting("For motion blur in a saved video, open the clip, choose Export and open Encoding. World camera blur is separate."),
                        new EnumSetting<>("Video Format", com.aurora.client.memory.MemoryExportPlan.Format.class,
                                () -> cfg.memoryExportFormat, v -> cfg.memoryExportFormat = v).resetDefault(() -> defaults.memoryExportFormat)
                                .labels(f -> f.label)
                                .description("The export window has these and the rest: codec, encoder, bitrate, motion blur and sound. Videos and GIF use FFmpeg, which Aurora can download for you or find on your computer. GIF makes a small looping clip for sharing (no sound, at most 20 fps and 640 px wide). PNG Frames saves every frame as a picture instead."),
                        new EnumSetting<>("Resolution", com.aurora.client.memory.MemoryExportPlan.Resolution.class,
                                () -> cfg.memoryExportResolution, v -> cfg.memoryExportResolution = v).resetDefault(() -> defaults.memoryExportResolution)
                                .labels(r -> r.label)
                                .description("Size and orientation of exported videos. Window uses the game window's size; presets render at their own size and aspect ratio."),
                        new EnumSetting<>("Frame Rate", com.aurora.client.memory.MemoryExportPlan.FrameRate.class,
                                () -> cfg.memoryExportFrameRate, v -> MemorySettings.frameRate(cfg, v.fps)).resetDefault(() -> defaults.memoryExportFrameRate)
                                .labels(f -> f.label)
                                .visibleWhen(() -> cfg.memoryExportCustomFps == 0)
                                .description("Frames per second of exported videos. Exports are smooth at any of them, however fast your computer draws the game."),
                        new EnumSetting<>("Video Quality", com.aurora.client.memory.MemoryExportPlan.Quality.class,
                                () -> cfg.memoryExportQuality, v -> { cfg.memoryExportQuality = v; cfg.memoryExportBitrate = 0; }).resetDefault(() -> defaults.memoryExportQuality)
                                .labels(q -> q.label)
                                .visibleWhen(() -> cfg.memoryExportFormat.hasQuality() && cfg.memoryExportBitrate == 0)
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
                                .description("Download an LGPL build of FFmpeg into your game folder for video and GIF exports. Shows the source, size and license before downloading."),
                        ButtonSetting.semantic("Remove Downloaded FFmpeg", "Remove",
                                com.aurora.client.memory.MemoryFfmpeg::removeManaged)
                                .visibleWhen(com.aurora.client.memory.MemoryFfmpeg::hasManagedInstall)
                                .description("Deletes the FFmpeg build Aurora downloaded into aurora/ffmpeg. Leaves any FFmpeg installed elsewhere on your computer untouched.")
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
                                () -> cfg.textRendererMode, v -> cfg.textRendererMode = v).resetDefault(() -> defaults.textRendererMode)
                                .labels(AuroraConfig.TextRendererMode::getLabel)
                                .description("Which text uses these options: Off (Minecraft's own text everywhere), Aurora UI Only (text on Aurora's own windows, Pulsar's dashboard included — not the in-game HUD or vanilla screens), or All Text (Aurora windows, the in-game HUD and every vanilla string)."),
                        new EnumSetting<>("Font", AuroraConfig.FontType.choices(),
                                () -> cfg.activeFont == AuroraConfig.FontType.INTER_ITALIC ? AuroraConfig.FontType.INTER : cfg.activeFont,
                                v -> cfg.activeFont = v).resetDefault(() -> defaults.activeFont == AuroraConfig.FontType.INTER_ITALIC ? AuroraConfig.FontType.INTER : defaults.activeFont)
                                .labels(AuroraConfig.FontType::getLabel)
                                .description("Each name previews its font. Use Text Renderer to switch back to Minecraft text."),
                        new EnumSetting<>("Weight", AuroraConfig.TextWeight.class,
                                () -> cfg.textWeight, v -> cfg.textWeight = v).resetDefault(() -> defaults.textWeight)
                                .labels(AuroraConfig.TextWeight::getLabel)
                                .description("Choose a weight from Regular to Bold."),
                        new ToggleGroupSetting("Modifiers", List.of(
                                new ToggleGroupSetting.Toggle("Italic", () -> cfg.textItalic, v -> { cfg.textItalic = v; persistThemeChange(); }),
                                new ToggleGroupSetting.Toggle("Underline", () -> cfg.textUnderline, v -> { cfg.textUnderline = v; persistThemeChange(); })))
                                .description("Apply italic or underline styling to the selected font."),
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
                                v -> cfg.themeEnabled = v).resetDefault("themeEnabled", () -> defaults.themeEnabled)
                                .description("Applies your colors below to every Aurora screen. Off uses the factory palette."),
                        new AccentSetting("Accent Color",
                                () -> cfg.themeOrDefault().accent,
                                v -> {
                                    cfg.themeOrDefault().accent = v;
                                    com.aurora.client.theme.ThemeManager.reload();
                                }).resetDefault(() -> defaults.themeOrDefault().accent)
                                .description("The color used for primary actions, selections, highlights and HUD accents. Click the swatch to open the color picker."),
                        new AccentSetting("Background Color",
                                () -> cfg.themeOrDefault().background,
                                v -> {
                                    cfg.themeOrDefault().background = v;
                                    com.aurora.client.theme.ThemeManager.reload();
                                }).resetDefault(() -> defaults.themeOrDefault().background)
                                .description("The color tint of every Aurora window. Very light colors are deepened so text stays readable. Translucency stays on Background Opacity."),
                        new SectionHeaderSetting("Surfaces"),
                        new ThemeOpacitySetting("Background Opacity",
                                () -> cfg.themeOrDefault().backgroundOpacity,
                                v -> {
                                    cfg.themeOrDefault().backgroundOpacity = v;
                                    com.aurora.client.theme.ThemeManager.reload();
                                }).resetDefault(() -> defaults.themeOrDefault().backgroundOpacity)
                                .description("How dense the tint of Aurora's windows and cards is. Lower values let more of the blurred backdrop through; Blur Radius sets how blurred it is. Drag previews the change live; release saves it."),
                        new ThemeSliderSetting("Blur Radius",
                                () -> cfg.themeOrDefault().blurRadius,
                                v -> {
                                    cfg.themeOrDefault().blurRadius = (int) Math.round(v);
                                    com.aurora.client.theme.ThemeManager.reload();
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
                        new SectionFooterSetting("Vanilla restores standard motion. Classic PvP shortens swings, halves sway and bob, and adds classic blocking and tilt. Immersive smooths swings and adds detailed item use and travel poses."),
                        new SectionHeaderSetting("Hands & Hotbar"),
                        new SegmentedSetting<>("Swing Style", AuroraConfig.SwingStyle.class,
                                () -> cfg.swingStyle, v -> { cfg.swingStyle = v; AuroraConfig.save(); },
                                v -> v == AuroraConfig.SwingStyle.VANILLA ? "Vanilla" : "Classic 1.8")
                                .resetDefault(() -> defaults.swingStyle)
                                .description("Choose the hand arc. Swing Curve controls timing independently."),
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
                        new SectionFooterSetting("Item Change plays when a sword replaces a pickaxe. Slot Change also plays between two identical stacks."),
                        new BooleanSetting("Hotbar Bounce", () -> cfg.hotbarBounceEnabled, v -> cfg.hotbarBounceEnabled = v).resetDefault("hotbarBounceEnabled", () -> defaults.hotbarBounceEnabled)
                                .description("Pulses the hotbar slot when a pickup adds an item or grows its stack."),

                        jump("Shield placement", "overlays", "Custom Shield Position"),

                        new SectionHeaderSetting("Camera"),
                        SliderSetting.of("View Bob Amplitude",
                                () -> cfg.viewBobAmplitude,
                                v -> cfg.viewBobAmplitude = v, 0.0, 2.0, 0.1).resetDefault(() -> defaults.viewBobAmplitude).percent()
                                .description("Scales the camera head-bob strength. 100% is vanilla, 0% cancels the bob, 200% doubles it. Requires vanilla View Bobbing to be on."),
                        new BooleanSetting("Classic Damage Tilt",
                                () -> cfg.damageTiltEnabled, v -> cfg.damageTiltEnabled = v).resetDefault("damageTiltEnabled", () -> defaults.damageTiltEnabled)
                                .description("Rolls the camera in one direction like 1.8. Overrides Minecraft's Damage Tilt slider, even at 0%."),
                        SliderSetting.of("Damage Tilt Strength",
                                () -> cfg.damageTiltStrength,
                                v -> cfg.damageTiltStrength = v, 0.0, 1.0, 0.1).resetDefault(() -> defaults.damageTiltStrength).percent()
                                .description("Sets the camera roll when you take damage. 0% disables the tilt and 100% gives the full 1.8 roll.")
                                .visibleWhen(() -> cfg.damageTiltEnabled),
                        new SectionHeaderSetting("Eating & Item Use"),
                        new SectionFooterSetting("The model shows third person. Try first-person changes in game."),
                        new SectionHeaderSetting("First person"),
                        new SegmentedSetting<>("First-Person Eating", AuroraConfig.EatStyle.class,
                                () -> cfg.animEatStyle, v -> { cfg.animEatStyle = v; AuroraConfig.save(); })
                                .resetDefault(() -> defaults.animEatStyle)
                                .description("How your own food and drinks move in first person. Compact keeps them low and to the side. Detailed gives bites, sips and bowl meals different motions. Use time stays the same."),
                        new BooleanSetting("Brush", () -> cfg.animFirstPersonBrush, v -> cfg.animFirstPersonBrush = v)
                                .resetDefault("animFirstPersonBrush", () -> defaults.animFirstPersonBrush)
                                .description("Change how the brush sweeps in your hand."),
                        new BooleanSetting("Goat horn", () -> cfg.animFirstPersonGoatHorn, v -> cfg.animFirstPersonGoatHorn = v)
                                .resetDefault("animFirstPersonGoatHorn", () -> defaults.animFirstPersonGoatHorn)
                                .description("Change how you raise a horn in first person."),
                        new SectionHeaderSetting("Third person"),
                        new SegmentedSetting<>("Third-Person Eating", ThirdPersonEating.class,
                                () -> !cfg.animConsumePose ? ThirdPersonEating.VANILLA
                                        : cfg.animDetailedConsume ? ThirdPersonEating.DETAILED : ThirdPersonEating.CLASSIC,
                                v -> {
                                    cfg.animConsumePose = v != ThirdPersonEating.VANILLA;
                                    cfg.animDetailedConsume = v == ThirdPersonEating.DETAILED;
                                    AuroraConfig.save();
                                }).resetDefault(() -> ThirdPersonEating.VANILLA)
                                .description("How other players eat and drink, and you in third person. Classic raises food to the mouth. Detailed adds bites, sips and a free hand for bowls.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Brush", () -> cfg.animBrush, v -> cfg.animBrush = v)
                                .resetDefault("animBrush", () -> defaults.animBrush)
                                .description("Sweep the brush with the player's arm.").disabled(() -> externalPoses),
                        new BooleanSetting("Goat horn", () -> cfg.animGoatHorn, v -> cfg.animGoatHorn = v)
                                .resetDefault("animGoatHorn", () -> defaults.animGoatHorn)
                                .description("Lift the horn to the player's mouth.").disabled(() -> externalPoses),

                        new SectionHeaderSetting("Third-person travel"),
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
                        new BooleanSetting("Boat Rowing", () -> cfg.animRowing, v -> cfg.animRowing = v)
                                .resetDefault("animRowing", () -> defaults.animRowing)
                                .description("Follow the stroke of each paddle while steering a boat.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Ladder Climbing", () -> cfg.animLadder, v -> cfg.animLadder = v)
                                .resetDefault("animLadder", () -> defaults.animLadder)
                                .description("Alternate hand and foot placement as you climb up or down a ladder.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Crawling", () -> cfg.animCrawl, v -> cfg.animCrawl = v)
                                .resetDefault("animCrawl", () -> defaults.animCrawl)
                                .description("Crawl on land with alternating arms and legs. Keep the swimming stroke in water.")
                                .disabled(() -> externalPoses),
                        new SectionHeaderSetting("Third-person actions"),
                        new BooleanSetting("Bow & Crossbow", () -> cfg.animArchery, v -> cfg.animArchery = v)
                                .resetDefault("animArchery", () -> defaults.animArchery)
                                .description("Draw a bow toward the cheek and pull a crossbow back as it charges.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Map Reading", () -> cfg.animMapReading, v -> cfg.animMapReading = v)
                                .resetDefault("animMapReading", () -> defaults.animMapReading)
                                .description("Look down at a held map. Use both hands when the other hand is empty.")
                                .disabled(() -> externalPoses),
                        new BooleanSetting("Shield Tracking", () -> cfg.animShieldTracking, v -> cfg.animShieldTracking = v)
                                .resetDefault("animShieldTracking", () -> defaults.animShieldTracking)
                                .description("Turn a raised shield with the player's gaze. The blocking angle stays vanilla.")
                                .disabled(() -> externalPoses),
                        new SectionHeaderSetting("Legacy poses"),
                        new ToggleGroupSetting("Player Models", List.of(
                                new ToggleGroupSetting.Toggle("1.8 Backwards Walk", () -> cfg.animRetroBackwardsWalk, v -> { cfg.animRetroBackwardsWalk = v; AuroraConfig.save(); }),
                                new ToggleGroupSetting.Toggle("1.8 Sneak", () -> cfg.animClassicSneak, v -> { cfg.animClassicSneak = v; AuroraConfig.save(); })))
                                .description("Backwards Walk: players' bodies turn toward the way they walk, backwards too, with the head turning further, as in 1.8. It applies to every player you see, you included. Sneak: your own crouch keeps 1.8's taller silhouette, in third person and in your inventory. Only how models are drawn on your screen changes; hitboxes and movement are vanilla."),

                        new SectionFooterSetting("Inspired by Not Enough Animations.")
                ),
                java.util.List.of(
                        "smoothAnimations", "swingAnimationCurve", "swingStyle", "anim",
                        "viewBobAmplitude",
                        "damageTilt", "hotbarBounce"));

        // ---- Keystrokes Display ----
        addWithSettings("keystrokes",
                "A themed keystroke overlay with matching key surfaces, fine borders and soft press highlights: movement keys, mouse buttons, a CPS counter and jump/sneak inputs shown as one cohesive panel that lights up with a smooth animated accent while pressed. Popular for PvP montages, streaming, and analyzing your inputs. Fully draggable and resizable in the HUD editor.",
                () -> cfg.keystrokesEnabled, v -> cfg.keystrokesEnabled = v,
                List.of(
                        // Two groups (UI polish 2026-11-14): which keys show, then how they look.
                        new SectionHeaderSetting("Keys"),
                        new SectionFooterSetting("Click a key group in the preview to hide it. Use these switches to restore it."),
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
                                .visibleWhen(() -> cfg.keystrokesShowMouse),
                        keystrokesCps(cfg, defaults),
                        new BooleanSetting("Show Spacebar",
                                () -> cfg.keystrokesShowSpacebar,
                                v -> cfg.keystrokesShowSpacebar = v).resetDefault("keystrokesShowSpacebar", () -> defaults.keystrokesShowSpacebar)
                                .description("A wide bar for the jump input."),
                        new BooleanSetting("Show Sneak/Sprint",
                                () -> cfg.keystrokesShowExtra,
                                v -> cfg.keystrokesShowExtra = v).resetDefault("keystrokesShowExtra", () -> defaults.keystrokesShowExtra)
                                .description("Sneak and sprint keys in a split row, following your keybinds."),
                        HudControls.layout("keystrokes"),
                        new SectionHeaderSetting("Extra Keys"),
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
                        new ColorSetting("Accent Color",
                                () -> cfg.keystrokesAccentColor,
                                v -> cfg.keystrokesAccentColor = v).resetDefault(() -> defaults.keystrokesAccentColor)
                                .description("Color a key turns while pressed. Reset follows your theme accent."),
                        new ColorSetting("Text Color", () -> cfg.keystrokesTextColor == null ? com.aurora.client.theme.ThemeManager.color(com.aurora.client.theme.ThemeToken.ON_SURFACE) : cfg.keystrokesTextColor, v -> cfg.keystrokesTextColor = v).resetDefault(() -> cfg.keystrokesTextColor, () -> defaults.keystrokesTextColor, () -> defaults.keystrokesTextColor == null ? defaultTheme.color(com.aurora.client.theme.ThemeToken.ON_SURFACE) : defaults.keystrokesTextColor)
                                .description("Text color for this HUD only. Reset restores its default color."),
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
                                        AuroraClient.captureLayouts(mgr);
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
                        new ColorSetting("Background Color",
                                () -> cfg.keystrokesBgColor, v -> cfg.keystrokesBgColor = v).resetDefault(() -> defaults.keystrokesBgColor)
                                .visibleWhen(() -> cfg.keystrokesBgMode == AuroraConfig.HudBackground.SOLID)
                                .description("Fill color and opacity of the Keystrokes backdrop when Background is Solid.")
                ));

        addWithSettings("chat",
                "Enhances Minecraft's chat locally without sending any messages or packets: compact duplicate lines, local timestamps, online player chat heads, in-chat search (Ctrl+F), click-to-copy, hold-to-peek while moving, longer history, and per-server session history.",
                () -> cfg.chatEnabled, v -> cfg.chatEnabled = v,
                List.of(
                        new SectionHeaderSetting("Formatting"),
                        new PairSetting(
                                new BooleanSetting("Compact Duplicates",
                                        () -> cfg.chatCompactDuplicates,
                                        v -> cfg.chatCompactDuplicates = v).resetDefault("chatCompactDuplicates", () -> defaults.chatCompactDuplicates)
                                        .description("Merges repeated chat messages within the lookback window into a single line with a [xN] counter."),
                                SliderSetting.ofInt("Duplicate Lookback",
                                        () -> cfg.chatCompactWindow,
                                        v -> cfg.chatCompactWindow = v, 1, 50, 5).resetDefault(() -> defaults.chatCompactWindow)
                                        .description("How many recent messages to scan when collapsing repeated lines.")
                                        .disabled(() -> !cfg.chatCompactDuplicates)),
                        new BooleanSetting("Timestamps",
                                () -> cfg.chatTimestampsEnabled,
                                v -> cfg.chatTimestampsEnabled = v).resetDefault("chatTimestampsEnabled", () -> defaults.chatTimestampsEnabled)
                                .description("Prepends your local time to each incoming chat message."),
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
                                .description("Shows the sender's player head inline before messages from players on the server."),
                        new WorldSample(WorldSample.Mode.CHAT),
                        new SectionHeaderSetting("Search, Copy & Peek"),
                        new SectionFooterSetting("Ctrl+F searches chat. Escape closes search. Right-click or Ctrl+click a message to copy. Hold the peek key to read while moving."),
                        new BooleanSetting("In-Chat Search",
                                () -> cfg.chatSearchEnabled,
                                v -> cfg.chatSearchEnabled = v).resetDefault("chatSearchEnabled", () -> defaults.chatSearchEnabled)
                                .description("Adds a live search bar inside chat (Ctrl+F to focus, Escape to clear)."),
                        new BooleanSetting("Click to Copy",
                                () -> cfg.chatCopyEnabled,
                                v -> cfg.chatCopyEnabled = v).resetDefault("chatCopyEnabled", () -> defaults.chatCopyEnabled)
                                .description("Right-click or Ctrl+Left-click any chat message while chat is open to copy its text."),
                        new BooleanSetting("Chat Peek",
                                () -> cfg.chatPeekEnabled,
                                v -> cfg.chatPeekEnabled = v).resetDefault("chatPeekEnabled", () -> defaults.chatPeekEnabled)
                                .description("Hold the Chat Peek key while playing to view full chat without stopping movement."),
                        new KeybindSetting("Chat Peek Key",
                                () -> cfg.chatPeekKey,
                                v -> cfg.chatPeekKey = v).resetDefault(() -> defaults.chatPeekKey).keyId("key.aurora.chat_peek")
                                .description("Hold this key in-world to peek at full chat while keeping movement control. Press ESC or Backspace while rebinding to clear it.")
                                .disabled(() -> !cfg.chatPeekEnabled),
                        new SectionHeaderSetting("History"),
                        SliderSetting.ofInt("Lines in memory",
                                () -> cfg.chatHistoryLimit,
                                v -> cfg.chatHistoryLimit = v, 100, 5000, 250).resetDefault(() -> defaults.chatHistoryLimit)
                                .description("Maximum chat lines kept in memory (vanilla default is 100)."),
                        new BooleanSetting("Save Per-Server History",
                                () -> cfg.chatPerServerHistory,
                                v -> cfg.chatPerServerHistory = v).resetDefault("chatPerServerHistory", () -> defaults.chatPerServerHistory)
                                .description("Saves recent chat lines per server or world locally and restores them when you rejoin."),
                        SliderSetting.ofInt("Lines saved per server or world",
                                () -> cfg.chatPerServerMaxSaved,
                                v -> cfg.chatPerServerMaxSaved = v, 50, 500, 50).resetDefault(() -> defaults.chatPerServerMaxSaved)
                                .description("Maximum chat lines saved on disk for each server or singleplayer world.")
                                .disabled(() -> !cfg.chatPerServerHistory)
                ),
                List.of("chat"));

        FeatureSetting decoupledInputEnabled = new BooleanSetting("Enabled",
                () -> cfg.inputSamplingDecoupled,
                v -> cfg.inputSamplingDecoupled = v).resetDefault("inputSamplingDecoupled", () -> defaults.inputSamplingDecoupled)
                .description("Applies mouse movement at the start of each frame so your aim reacts one step sooner. Bypasses vanilla cinematic-camera smoothing while on.");
        FeatureSetting serverListDragEnabled = new BooleanSetting("Drag to reorder servers",
                () -> cfg.serverListDragReorder,
                v -> cfg.serverListDragReorder = v).resetDefault("serverListDragReorder", () -> defaults.serverListDragReorder)
                .description("Reorder servers in the Multiplayer list by dragging them instead of using the up and down arrows.");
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
                .visibleWhen(() -> cfg.tabListCustomBackground)
                .description("Opacity of the tab-list container and row fills. 0% removes the backing panels completely; 50% matches vanilla.");



        FeatureSetting soundVolumesEnabled = new BooleanSetting("Enabled",
                () -> cfg.soundVolumesEnabled, v -> cfg.soundVolumesEnabled = v).resetDefault("soundVolumesEnabled", () -> defaults.soundVolumesEnabled)
                .description("Lower or mute individual Minecraft sounds (0–100% only; sounds can never be boosted above vanilla).");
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
        var confirmReset = new com.aurora.client.ui.interaction.ArmedAction();
        FeatureSetting clearSoundOverrides = ButtonSetting.semantic("Reset All Sound Overrides", "Reset",
                () -> {
                    if (!confirmReset.press()) return;
                    if (cfg.soundVolumes != null) cfg.soundVolumes.clear();
                    AuroraConfig.save();
                }).destructive()
                .disabled(() -> cfg.soundVolumes == null || cfg.soundVolumes.isEmpty())
                .description("Restores every customized sound back to 100% vanilla volume.");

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
                List.of(tabPing(cfg, defaults),
                        new BooleanSetting("Show \"ms\" Suffix",
                                () -> cfg.tabPingShowMs,
                                v -> cfg.tabPingShowMs = v).resetDefault("tabPingShowMs", () -> defaults.tabPingShowMs)
                                .visibleWhen(() -> cfg.tabPingEnabled)
                                .description("Appends \"ms\" to numeric ping in the tab list (e.g. 42ms)."),
                        new BooleanSetting("Tab Ping Shadow",
                                () -> cfg.tabPingShadow,
                                v -> cfg.tabPingShadow = v).resetDefault("tabPingShadow", () -> defaults.tabPingShadow)
                                .visibleWhen(() -> cfg.tabPingEnabled)
                                .description("Draws a drop shadow behind numeric ping in the tab list so it matches player names."),
                        tabListHighlightSelf, tabListHideHeader, tabListHideFooter,
                        tabListHideHeads, tabListCustomBg, tabListBgOpacity,
                        jump("Streamer Mode", "streamer_mode", "My identity")),
                List.of("tabList", "tabPingEnabled"))
                .noSettingsToggle(true).pageGroup(true);
        boolean modernUi = com.aurora.client.health.MixinHealth.stoodDown("TextEditingMixin");
        String[] practice = {"Try café and 👋🏽"};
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
                                        : "Extend Aurora's Ctrl+Z and Ctrl+Y shortcuts to single-line fields like chat drafts and anvil names. Ctrl+Shift+Z also redoes."),
                        new SectionFooterSetting("Single-line Minecraft fields, including chat. Move by whole characters, then try Ctrl+Z and Ctrl+Y."),
                        new TextSetting("Practice", () -> practice[0], value -> practice[0] = value).description("Practice editing without changing a saved setting.").transientInput()),
                List.of("textEditing"))
                .noSettingsToggle(true).pageGroup(true);
        addWithSettings("sound_volumes",
                "Lower or mute individual Minecraft sounds (0–100% attenuation only).",
                () -> cfg.soundVolumesEnabled, v -> cfg.soundVolumesEnabled = v,
                List.of(soundVolumesEnabled, StatusRow.summary("Customized sounds", () -> Integer.toString(cfg.soundVolumes.size())),
                        openSoundMixer, clearSoundOverrides,
                        new SectionFooterSetting("Press Reset again within three seconds to restore all sounds to 100%.")
                                .visibleWhen(confirmReset::isArmed)),
                List.of("soundVolumes"))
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



    private static FeatureSetting infoOrder(AuroraConfig cfg, AuroraConfig defaults, InfoHud.Group group) {
        var rows = InfoHud.choices(group);
        int original = group.order(defaults);
        return new EnumSetting<>("Move to Top", rows, () -> {
            int order = group.order(cfg);
            for (var row : rows) if (InfoHud.rank(order, row.id) == rows.length - 1) return row;
            return rows[0];
        }, row -> group.order(cfg, InfoHud.first(group.order(cfg), row.id)))
                .resetDefault(() -> group.order(cfg) != original, () -> group.order(cfg, original), "Original order")
                .labels(row -> row.label)
                .description("Pick a reading to move it above the others. Choose in reverse order to arrange the full list.");
    }

    private static FeatureSetting keystrokesCps(AuroraConfig cfg, AuroraConfig defaults) {
        return new BooleanSetting("CPS in Keystrokes",
                () -> cfg.keystrokesShowCps,
                v -> cfg.keystrokesShowCps = v).resetDefault("keystrokesShowCps", () -> defaults.keystrokesShowCps)
                .description("Rolling clicks-per-second readout under the mouse buttons (left / right, 1-second window).");
    }

    private static FeatureSetting nametagPing(AuroraConfig cfg, AuroraConfig defaults) {
        return new BooleanSetting("Ping on Nametags",
                () -> cfg.nametagPingEnabled, v -> cfg.nametagPingEnabled = v)
                .resetDefault("nametagPingEnabled", () -> defaults.nametagPingEnabled)
                .description("Shows each player's ping next to their name.");
    }

    private static FeatureSetting tabPing(AuroraConfig cfg, AuroraConfig defaults) {
        return new BooleanSetting("Ping in Tab List",
                () -> cfg.tabPingEnabled,
                v -> cfg.tabPingEnabled = v).resetDefault("tabPingEnabled", () -> defaults.tabPingEnabled)
                .description("Replaces the signal bars with numeric ping in the tab list.");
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

    /** Discrete edits commit immediately. Drag controls save through their release handlers. */
    private static void persistThemeChange() {
        ProfileManager.getInstance().saveCurrentWithConfig();
    }
}
