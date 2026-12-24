package com.aurora.client.screen;

import com.aurora.client.memory.StorageManager;
import com.aurora.client.diagnostics.FeatureSample;

import com.aurora.client.compat.EphemeraOwnership;
import com.aurora.client.compat.EphemeraBridge;
import com.aurora.client.diagnostics.OptimizationOwners;
import com.aurora.client.diagnostics.HardwareMonitor;
import com.aurora.client.modrinth.PackUpdater;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.setting.*;

import java.util.ArrayList;
import java.util.List;

/**
 * The Settings tab's pages: which entries each sub-tab shows, in order, and the
 * rows that belong to a page rather than to a feature (split out of
 * {@link FeatureRegistry}, 2026-11-23).
 *
 * <p>The sidebar selects one page. The inspector shows each entry as a section
 * with any enable switch in its body. Most entries are Settings-tab catalog
 * features. The rest are {@link FeatureMetadata#pageGroup groups}
 * of rows owned by Performance, or by no feature at all. Eight pages since
 * 2026-12-20: General (search, text editing, sound), Keybinds (Aurora keys and
 * a mirror of every feature key), Appearance, World &amp; HUD (including
 * the tab list), Multiplayer (server list), Performance
 * (switches, then Ephemera), Diagnostics (tests, compatibility, owners,
 * support report) and Tools (screenshots, packs, profile sharing).
 * Every entry's on/off is an Enabled row, never a header switch.
 */
public final class SettingsPages {

    /**
     * One page of the Settings tab, chosen in the sidebar: a
     * label and the entries it shows, in order. An entry is a Settings-tab
     * catalog feature or a {@link FeatureMetadata#pageGroup} of rows that
     * another feature owns.
     */
    public record Page(String label, List<FeatureMetadata> entries) {}

    /** Rows that belong to a feature the registry builds, shown on a page as a group. */
    record FeatureRows(FeatureSetting debugEntryCache, FeatureSetting minimapRefreshCap) {}

    private static final List<Page> PAGES = new ArrayList<>();
    private static boolean ephemeraSettingsAttached = false;

    private SettingsPages() {}

    /** The pages in sub-tab order; adds Ephemera's engine settings to Performance once Ephemera reports them. */
    static List<Page> pages() {
        if (!ephemeraSettingsAttached && com.aurora.client.compat.EphemeraBridge.hasSettings()) {
            attachEphemeraSettings();
        }
        return PAGES;
    }

    static void clear() {
        PAGES.clear();
        ephemeraSettingsAttached = false;
    }

    /** Builds the pages once, after the registry has registered every Settings-tab feature. */
    static void build(FeatureRows shared, AuroraConfig defaults) {
        AuroraConfig cfg = AuroraConfig.get();

        FeatureSetting hudEditorKey = new KeybindSetting("HUD Editor Key",
                () -> cfg.hudEditorKey, v -> cfg.hudEditorKey = v).resetDefault(() -> defaults.hudEditorKey).keyId("key.aurora.hud_editor")
                .description("Opens the HUD editor in game, where you move and resize HUD modules; its Aurora Settings button leads here. Also listed in Minecraft's Controls. Press ESC or Backspace while rebinding to clear it.");
        FeatureSetting keyPortability = ButtonSetting.semantic("Key Portability", "Check",
                com.aurora.client.util.KeybindPortabilityReport::checkAndCopy)
                .description("Checks Aurora keys and profile hotkeys on every Minecraft version Aurora supports. Copies any warnings to your clipboard.");
        FeatureSetting searchInstant = new BooleanSetting("Instant Search",
                () -> cfg.searchInstant, v -> { cfg.searchInstant = v; AuroraConfig.save(); }).resetDefault("searchInstant", () -> defaults.searchInstant)
                .description("Focuses the search bar when the Aurora menu opens or you return to the Features tab, so you can type straight away.");
        FeatureSetting searchTolerance = new SegmentedSetting<>("Typo Tolerance", SearchTolerance.class,
                () -> SearchTolerance.of(cfg.searchTypoTolerance), v -> { cfg.searchTypoTolerance = v.ordinal(); AuroraConfig.save(); },
                SearchTolerance::label).resetDefault(() -> SearchTolerance.of(defaults.searchTypoTolerance))
                .description("Exact turns off typo matching. Longer words allow up to one typo at 4 letters, two at 7 and three at 10, up to your chosen limit.");
        FeatureSetting startupChime = new BooleanSetting("Play Startup Chime",
                () -> cfg.startupChime, v -> cfg.startupChime = v)
                .resetDefault("startupChime", () -> defaults.startupChime)
                .description("Play a sound once when the main menu is ready. Joining a world directly skips the chime.");
        FeatureSetting chimeSound = new EnumSetting<>("Chime Sound", AuroraConfig.ArmorAlertSoundChoice.class,
                () -> cfg.startupChimeSound, v -> cfg.startupChimeSound = v)
                .resetDefault(() -> defaults.startupChimeSound)
                .description("Choose the startup sound independently of your armor and potion alerts.");
        FeatureSetting previewChime = ButtonSetting.semantic("Test Chime", "Preview",
                () -> com.aurora.client.hud.AlertManager.playSound(cfg.startupChimeSound))
                .description("Hear the selected chime now, even if the startup chime is off.");
        // General: how Aurora's menus take input, then sound.
        PAGES.add(new Page("General", List.of(
                group("quick_start", "Quick Start",
                        new EnumSetting<>("Choose a Playstyle", ProfileTools.Goal.class,
                                () -> ProfileTools.goal, ProfileTools::choose)
                                .labels(goal -> goal.title).valueDescriptions(goal -> goal.outcome),
                        new SectionFooterSetting("Setup preview", () -> ProfileTools.goal.outcome),
                        ButtonSetting.semantic("Create inactive profile", "Create", ProfileTools::setup)
                                .description("Create a new profile. Your active profile stays unchanged."),
                        new SectionFooterSetting("Next step", () -> ProfileTools.guidance),
                        ButtonSetting.semantic("Switch now", "Switch", ProfileTools::switchNow)
                                .description("Start using the profile you just created.")
                                .visibleWhen(() -> ProfileTools.created != null),
                        ButtonSetting.semantic("Keep current settings", "Done", () -> {
                            var screen = com.aurora.client.adapter.NativeUi.screen(net.minecraft.client.Minecraft.getInstance());
                            if (screen != null) screen.onClose();
                        }).description("Leave Quick Start without switching profiles."),
                        new SectionFooterSetting("Check server rules before enabling player information or extra visibility. Check names, chat and voices before sharing recordings."),
                        FeatureRegistry.jump("Server rules · Player Health", "player_health", "Show Players"),
                        FeatureRegistry.jump("Share Aurora Logo", "nametags", "Share Aurora Logo"),
                        FeatureRegistry.jump("Streamer Mode", "streamer_mode", "My identity"),
                        FeatureRegistry.pageLink("Compatibility", "Diagnostics", "Compatibility"))
                        .pageSummary("Optional setup. Use the Features tab anytime to customize Aurora."),
                group("search", "Search", searchInstant, searchTolerance,
                        new SectionFooterSetting("Example query", () -> switch (cfg.searchTypoTolerance) {
                            case 0 -> "Exact · crosshair";
                            case 1 -> "One edit · crosshar finds Crosshair";
                            case 2 -> "Two edits · crosshirr finds Crosshair";
                            default -> "Three edits · coordinaxxx finds Coordinates";
                        })).pageSummary("How the search bar finds features and settings."),
                entry("text_editing").pageSummary("Keyboard and mouse editing in single-line fields, including chat."),
                entry("sound_volumes").pageSummary("Lower or mute individual Minecraft sounds."),
                group("startup_chime", "Startup Chime", startupChime, chimeSound, previewChime,
                        FeatureRegistry.jump("Gameplay alert sounds", "alerts", "Sound"))
                        .pageSummary("A sound when the main menu is ready."))));

        // Group shortcuts by use. Feature rows are mirrors (KeybindSetting#mirror) of the rows on
        // each feature's page, which stay in place: same binding, conflicts and reset.
        List<FeatureMetadata> keyEntries = new ArrayList<>();
        keyEntries.add(group("aurora_keys", "Aurora Keys", hudEditorKey, keyPortability).pageSummary("Keys that open Aurora's own screens."));
        keyEntries.addAll(featureKeys());
        PAGES.add(new Page("Keybinds", List.copyOf(keyEntries)));

        // Menu size and Text size (ADR 0011): machine settings kept out of profiles and defaults JSON.
        // Menu size holds a pending slider index during drag and commits on release so the window
        // never resizes under the cursor.
        int[] pendingMenuSizeIndex = { -1 };
        FeatureSetting menuSize = SliderSetting.ofInt("Menu Size",
                        () -> pendingMenuSizeIndex[0] >= 0 ? pendingMenuSizeIndex[0] : menuScaleToIndex(cfg.menuScale),
                        v -> pendingMenuSizeIndex[0] = v,
                        0, 19)
                .valueFormatter(v -> com.aurora.client.ui.util.MenuScale.formatConfigured(indexToMenuScale((int) Math.round(v))))
                .onCommit(() -> {
                    int idx = pendingMenuSizeIndex[0];
                    pendingMenuSizeIndex[0] = -1;
                    if (idx >= 0) {
                        cfg.menuScale = indexToMenuScale(idx);
                        com.aurora.client.ui.util.MenuScaleContext.applyToOpenScreen();
                    }
                })
                .resetDefault(() -> (double) menuScaleToIndex(defaults.menuScale))
                .description("Scales Aurora's windows independently of Minecraft's GUI scale (Auto, or 1.5× to 6× in quarter steps). Applies when you release the slider. The HUD and vanilla screens keep Minecraft's GUI scale. Saved per computer, not in profiles.");
        java.util.function.BooleanSupplier textSizeDisabled = () -> cfg.textRendererMode == AuroraConfig.TextRendererMode.OFF
                || cfg.activeFont == null || cfg.activeFont == AuroraConfig.FontType.SANSSERIF;
        FeatureSetting textSize = new SegmentedSetting<>("Text Size", AuroraConfig.TextSize.class,
                        () -> cfg.textSize == null ? AuroraConfig.TextSize.DEFAULT : cfg.textSize,
                        v -> {
                            // The inspector invalidates text metrics and reflows in place.
                            cfg.textSize = v;
                            AuroraConfig.save();
                        },
                        AuroraConfig.TextSize::getLabel)
                .resetDefault(() -> defaults.textSize)
                .disabled(textSizeDisabled)
                .description(() -> textSizeDisabled.getAsBoolean()
                        ? "Text Size applies to Aurora's bundled fonts. Choose a bundled font under Text & Fonts to change it."
                        : "Changes the size of text in Aurora's windows (Default, Large, Largest). Saved per computer, not in profiles.");

        FeatureSetting reducedMotion = new BooleanSetting("Reduced Motion",
                () -> cfg.reducedMotion, value -> { cfg.reducedMotion = value; AuroraConfig.save(); })
                .resetDefault("reducedMotion", () -> defaults.reducedMotion)
                .description("Skip overlay fades and make keyboard focus scrolling instant.");
        FeatureSetting transitionSpeed = new EnumSetting<>("Transition Speed", AuroraConfig.TransitionSpeed.class,
                () -> cfg.transitionSpeed, v -> cfg.transitionSpeed = v).resetDefault(() -> defaults.transitionSpeed)
                .disabled(() -> cfg.reducedMotion)
                .description("Set the pace of windows, page slides and control transitions. Reduced Motion takes priority.");
        FeatureSetting categories = new BooleanSetting("Feature Categories",
                () -> cfg.moduleCategories, value -> cfg.moduleCategories = value)
                .resetDefault(() -> defaults.moduleCategories)
                .description("Group features by category. Turn off to use one list in your saved order.");
        FeatureSetting arrangeCards = FeatureRegistry.mappingAction("Arrange Features",
                "Drag or use Ctrl and the arrow keys. Moving a feature switches to one list across profiles.",
                screen -> {
                    if (screen instanceof FeatureDetailScreen inspector) inspector.arrangeFeatures();
                });
        FeatureSetting resetCardOrder = ButtonSetting.semantic("Reset Feature Order", "Reset",
                () -> com.aurora.client.module.ModuleManager.getInstance().resetOrder())
                .description("Restore the default order while keeping your choice of categories.")
                .disabled(() -> !com.aurora.client.module.ModuleManager.getInstance().hasCustomOrder());
        java.util.function.BooleanSupplier nativeFullscreen =
                () -> net.minecraft.client.Minecraft.getInstance().options.fullscreen().get();
        FeatureSetting borderless = ButtonSetting.semantic("Borderless Fullscreen", "Apply", () -> WindowModes.borderless(false))
                .description("Fill this monitor without changing its video mode. Choose Windowed first if Minecraft is in native fullscreen.")
                .disabled(nativeFullscreen);
        FeatureSetting maximized = ButtonSetting.semantic("Borderless Maximized", "Apply", () -> WindowModes.borderless(true))
                .description("Fill the usable desktop on this monitor, leaving room for the taskbar. Choose Windowed first if in fullscreen.")
                .disabled(nativeFullscreen);
        FeatureSetting windowed = ButtonSetting.semantic("Windowed", "Restore", WindowModes::windowed)
                .description("Leave fullscreen or restore the size and position from before the first borderless change.");
        // Appearance: Theme and Size open the page beside the preview (InspectorPage),
        // then how Aurora's menus read and move, then the game window, which is a
        // one-off action rather than a look.
        PAGES.add(new Page("Appearance", List.of(
                entry("theme").pageSummary("The accent, window tint and glass of every Aurora screen."),
                group("menu_scale", "Size", menuSize, textSize)
                        .pageSummary("The scale and text size of Aurora's windows, separate from Minecraft's GUI scale."),
                entry("text_fonts").pageSummary("The typeface and style of Aurora's text, and where it applies."),
                group("interface_motion", "Motion", reducedMotion, transitionSpeed).pageSummary("Animation and motion preferences for Aurora's menus."),
                group("feature_cards", "Feature Order", categories, arrangeCards, resetCardOrder)
                        .pageSummary("How features are grouped and ordered in the sidebar."),
                entry("custom_title").pageSummary("Aurora's own title screen in place of the vanilla one."),
                group("window", "Game Window", borderless, maximized, windowed)
                        .pageSummary("Switch Minecraft's window between borderless and windowed for this session."))));

        // World & HUD: the world first, then how the HUD editor behaves while you
        // place modules, then the tab list.
        List<FeatureMetadata> worldEntries = new ArrayList<>();
        worldEntries.add(group("sky", "Sky & Weather",
                FeatureRegistry.jump("Sky & Weather", "overlays", "Sky Style"))
                .pageSummary("Overlays controls the skybox, local weather and celestial bodies."));
        if (EphemeraOwnership.ownsWorldVisuals()) {
            worldEntries.add(group("world_visuals", "World Visuals", FeatureRegistry.mappingAction("Open Ephemera Settings",
                    "Adjust Gradient Dithering and Smooth Fog in Ephemera's Visuals tab.",
                    com.aurora.client.compat.EphemeraBridge::openConfigScreen))
                    .pageSummary("Ephemera handles sky banding and fog while it is installed."));
        } else {
            worldEntries.add(entry("gradient_dither").pageSummary("Removes color banding from skies, fog and dark scenes."));
            worldEntries.add(entry("smooth_fog").pageSummary("Softens harsh distance fog edges across the horizon."));
        }
        worldEntries.add(group("hud_alignment", "HUD Editor",
                new BooleanSetting("Alignment Guides", () -> cfg.hudEditorAlignmentGuides,
                        v -> cfg.hudEditorAlignmentGuides = v).resetDefault(() -> false)
                        .description("Show matching screen and module edges and centers as you drag."),
                new BooleanSetting("Snapping", () -> cfg.hudEditorSnapping,
                        v -> cfg.hudEditorSnapping = v).resetDefault(() -> false)
                        .description("Align nearby edges and centers when moving a module. Hold Shift for free placement."))
                .pageSummary("Help lining up HUD modules while you move them. Open the editor with the HUD Editor Key."));
        worldEntries.add(entry("tab_list").pageSummary("Clean up and restyle the multiplayer player list."));
        worldEntries.add(entry("server_list").pageSummary("Drag to reorder servers or use the arrows in Multiplayer."));
        PAGES.add(new Page("World & HUD", List.copyOf(worldEntries)));

        // Performance: the switches a player changes. Ephemera's engine groups
        // follow once it reports them (attachEphemeraSettings).
        PAGES.add(new Page("Performance", List.of(
                entry("decoupled_input").pageSummary("Applies mouse movement at the very start of each frame."),
                group("debug_screen", "Debug Screen (F3)", MixinHealth.stoodDown("DebugScreenEntryCacheMixin")
                        ? new StatusRow("F3 updates", () -> "Managed by Ephemera") : shared.debugEntryCache()).pageSummary("Makes the F3 screen cheaper to draw."),
                group("maps", "Minimap", shared.minimapRefreshCap(),
                        new SectionFooterSetting("Lower redraw rates save work but update terrain less often."),
                        FeatureRegistry.jump("Minimap", "minimap", "Terrain & Colors"))
                        .pageSummary("Limits how often the minimap redraws its terrain."),
                group("engine_status", "Engine",
                        new StatusRow("Source", () -> EphemeraBridge.isLoaded() ? "Ephemera" : "Aurora and Minecraft"),
                        StatusRow.summary("Renderer", com.aurora.client.adapter.NativeUi::gpuBackend),
                        new SectionFooterSetting("Engine options marked restart apply next launch. Enable terrain before its dependent options. Mesh shaders require Vulkan."),
                        FeatureRegistry.pageLink("Diagnostics", "Diagnostics", "Compatibility")))));

        FeatureSetting copyDiagnostics = ButtonSetting.semantic("Copy report", "Copy",
                com.aurora.client.diagnostics.DiagnosticsReport::runAndCopy)
                .description("Closes this menu, measures frame times for 5 seconds, then copies a text report to your clipboard: your mod list, both engines' settings and health, any Aurora feature that could not start and why, the renderer, recent Aurora errors and the frame-time result. Nothing is sent anywhere; paste it where you are asking for help. It contains no account, world or server names.");
        FeatureSetting copyDiagnosticsDiff = ButtonSetting.semantic("Copy changes", "Copy",
                com.aurora.client.diagnostics.DiagnosticsReport::copyLastDiff)
                .description("Compares the two latest completed local diagnostics runs. Copies frame times, UI fills, and any health changes.");
        // Diagnostics: the gameplay test as one flow (goal, live readings, test,
        // results, advice, trial, history), then reference lists of who handles
        // what, then the one report to attach to bug reports.
        PAGES.add(new Page("Diagnostics", List.of(
                group("hardware", "Hardware Intelligence",
                        new SectionFooterSetting("Choose a goal and play for 10 seconds. Review the result, try one change and repeat the route. Then keep or undo it."),
                        new EnumSetting<>("Performance Target", AuroraConfig.PerformanceTarget.class,
                                () -> cfg.perfTarget, v -> cfg.perfTarget = v)
                                .resetDefault(() -> defaults.perfTarget)
                                .description("Compare gameplay against an FPS goal. This leaves the game's frame limit unchanged."),
                        SliderSetting.ofInt("Custom FPS", () -> cfg.perfCustomFps, v -> cfg.perfCustomFps = v, 30, 1000)
                                .resetDefault(() -> defaults.perfCustomFps)
                                .description("Choose the frame rate you want to sustain.")
                                .visibleWhen(() -> cfg.perfTarget == AuroraConfig.PerformanceTarget.CUSTOM),
                        new StatusRow("FPS goal", HardwareMonitor::targetResult),
                        StatusRow.summary("CPU (game process)", HardwareMonitor::liveCpu),
                        StatusRow.summary("GPU frame time", HardwareMonitor::liveGpu),
                        StatusRow.summary("Java heap", HardwareMonitor::memory),
                        ButtonSetting.semantic("10-Second Gameplay Test", "Measure", HardwareMonitor::measure)
                                .description("Closes this menu. Play for ten seconds, then return here to see your results."),
                        new StatusRow("Last test", HardwareMonitor::result))
                        .pageSummary("Measure ten seconds of play against your FPS goal."),
                group("test_results", "Test Results",
                        new StatusRow("Likely limit", () -> HardwareMonitor.advice().cause()),
                        new SectionFooterSetting("Recommendation", () -> HardwareMonitor.advice().suggestion()),
                        new StatusRow("Confidence", HardwareMonitor::confidence),
                        new StatusRow("Expected in similar play", () -> HardwareMonitor.advice().forecast()),
                        new SectionFooterSetting("Confidence depends on similar conditions. Compare repeated runs on the same route."),
                        StatusRow.summary("Average / low / p95", () -> HardwareMonitor.entry(false), HardwareMonitor::summaryRevision),
                        new StatusRow("50 ms or longer", HardwareMonitor::spikes),
                        StatusRow.summary("Test settings", () -> HardwareMonitor.entry(true), HardwareMonitor::summaryRevision),
                        new SectionFooterSetting("Average is typical FPS. Low describes slow frames. 95% of frames finish within the p95 time. Frames over 50 ms may feel like stutters."))
                        .pageSummary("Review frame times and see what may be limiting performance."),
                group("trial", "Trial Settings",
                        StatusRow.summary("Trial status", HardwareMonitor::trialState, HardwareMonitor::summaryRevision),
                        new SectionFooterSetting("Repeat the route at the same resolution. Changing worlds will undo an active trial."),
                        StatusRow.summary("Next step", HardwareMonitor::nextStep, HardwareMonitor::summaryRevision),
                        StatusRow.summary("Trial change", HardwareMonitor::preview, HardwareMonitor::summaryRevision),
                        ButtonSetting.semantic("Try One Setting", "Apply", HardwareMonitor::tryChange)
                                .disabled(() -> !HardwareMonitor.canTry())
                                .description("Apply the displayed setting, then repeat the same route and measure again."),
                        ButtonSetting.semantic("Repeat Gameplay Test", "Retest", HardwareMonitor::measure)
                                .disabled(() -> !HardwareMonitor.hasTrial())
                                .description("Follow the same route for ten seconds. Keep the same resolution and other settings. Changing worlds undoes the trial."),
                        StatusRow.summary("Change from baseline", HardwareMonitor::trialDelta, HardwareMonitor::summaryRevision),
                        ButtonSetting.semantic("Keep Trial Setting", "Keep", HardwareMonitor::keep)
                                .disabled(() -> !HardwareMonitor.canKeep())
                                .description("Accept the current trial and discard the undo value."),
                        ButtonSetting.semantic("Undo Trial Setting", "Revert", HardwareMonitor::revert)
                                .disabled(() -> !HardwareMonitor.hasTrial())
                                .description("Restore the setting from before this trial unless you already changed it."),
                        ButtonSetting.semantic("Browse Local Tests", "Next", HardwareMonitor::cycle)
                                .description("Cycle through the last ten successful gameplay tests. Compare the newest against the selected earlier run."),
                        StatusRow.summary("Latest vs earlier", HardwareMonitor::comparison, HardwareMonitor::summaryRevision))
                        .pageSummary("Try one suggested change at a time and compare it with earlier tests."),
                testHistory(),
                group("feature_cost", "Feature Tick Costs",
                        new SectionFooterSetting("Measure 200 ticks. CPU time includes idle calls, in microseconds per tick or render call. Glass and GPU work are excluded."),
                        ButtonSetting.semantic("Measure Feature Ticks", "Start", FeatureSample::start)
                                .description("Close the menu and play for 200 client ticks. Compare the three slowest Aurora tick handlers in microseconds per tick. CPU averages include idle callbacks. Menu covers manager lists and feature details. Glass and GPU work are excluded."),
                        new StatusRow("Top three (µs/tick)", FeatureSample::result),
                        new StatusRow("HUD / world / menu (µs/call)", FeatureSample::rendering))
                        .pageSummary("Measure Aurora tick handlers while playing."),
                group("recovery_center", "Fix a problem",
                        ButtonSetting.semantic("Check Features and Keys", "Check", ProfileTools::inspect)
                                .description("Find unavailable or quarantined features and profile hotkeys with conflicts."),
                        new StatusRow("Affected features", () -> ProfileTools.issues),
                        new StatusRow("Profile hotkeys", () -> ProfileTools.conflicts),
                        ButtonSetting.semantic("Browse Profile Backups", "Next", ProfileTools::browse)
                                .description("Check the last readable launch backup for each profile, including inactive profiles."),
                        new StatusRow("Launch backup", () -> ProfileTools.recovery),
                        ButtonSetting.semantic("Restore backup as new profile", "Restore", ProfileTools::restore)
                                .disabled(() -> !ProfileTools.hasBackup())
                                .description("Keep your current profile and create a new profile from the selected backup."))
                        .pageSummary("Check conflicts and recover settings from local backups."),
                compatibility(), optimizationOwners(cfg),
                group("support", "Get support",
                        new SectionFooterSetting("Copy report measures five seconds of gameplay and puts mods, settings, renderer, errors and frame times on your clipboard. Copy changes compares the last two completed runs. Nothing is uploaded."),
                        copyDiagnostics, copyDiagnosticsDiff)
                        .pageSummary("Collects a diagnostics report to attach to bug reports."))));

        FeatureSetting openScreenshots = FeatureRegistry.mappingAction("Open Screenshot Manager",
                "Browse and organize Minecraft screenshots, or save cropped and redacted copies.",
                screen -> com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(),
                        new ScreenshotManagerScreen(screen)));
        FeatureSetting resourcepackFolders = new BooleanSetting("Resource Pack Folders",
                () -> cfg.resourcepackFoldersEnabled, v -> { cfg.resourcepackFoldersEnabled = v; AuroraConfig.save(); })
                .resetDefault("resourcepackFoldersEnabled", () -> defaults.resourcepackFoldersEnabled)
                .description("Discovers resource packs inside subfolders of resourcepacks/ and opens Aurora's folder-aware manager in Options → Resource Packs.");
        boolean externalReload = MixinHealth.stoodDown("BackgroundReloadMixin");
        String reloadLabel = externalReload ? "Background Reloads (RRLS)"
                : MixinHealth.failed("BackgroundReloadMixin") ? "Background Reloads (failed to load)" : "Background Reloads";
        FeatureSetting backgroundReload = new BooleanSetting(reloadLabel,
                () -> cfg.resourcepackBackgroundReload, v -> { cfg.resourcepackBackgroundReload = v; AuroraConfig.save(); })
                .resetDefault("resourcepackBackgroundReload", () -> defaults.resourcepackBackgroundReload)
                .description("Keep playing or using menus while resource packs reload. Startup and error recovery still show the loading screen.")
                .disabled(() -> externalReload || MixinHealth.failed("BackgroundReloadMixin"));
        FeatureSetting openPackManager = ButtonSetting.semantic("Open Pack Manager…",
                () -> {
                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                    if (mc != null) {
                        com.aurora.client.adapter.NativeUi.setScreen(mc,
                                ResourcePackManagerScreen.open(com.aurora.client.adapter.NativeUi.screen(mc)));
                    }
                })
                .description("Opens Aurora's folder-aware resource pack manager with subfolder navigation, search, and load-order controls.");
        // Tools: screens Aurora adds, packs, then profile sharing.
        PAGES.add(new Page("Tools", List.of(
                group("screenshots", "Screenshots", openScreenshots).pageSummary("Browse, crop and redact screenshots."),
                // The manager first, then reload behavior, then Modrinth updates
                // with their privacy note directly above the switch it explains.
                group("resource_packs", "Resource Packs", openPackManager, resourcepackFolders, backgroundReload,
                        new BooleanSetting("Restore Packs on Failure", () -> cfg.resourcepackRestore, v -> cfg.resourcepackRestore = v)
                                .resetDefault("resourcepackRestore", () -> defaults.resourcepackRestore)
                                .description("After a failed reload, try the last working pack order once.")
                                .disabled(() -> MixinHealth.failed("PackRecoveryMixin")),
                        new SectionFooterSetting("Manual and automatic checks send installed ZIP hashes to Modrinth to identify matching versions."),
                        new BooleanSetting("Automatic Pack Updates", () -> cfg.resourcepackAutoUpdate, v -> cfg.resourcepackAutoUpdate = v)
                                .resetDefault("resourcepackAutoUpdate", () -> false)
                                .description("Check at startup for newer compatible releases of installed Modrinth packs.")
                                .disabled(() -> MixinHealth.failed("PackRecoveryMixin")),
                        ButtonSetting.semantic("Update Packs Now", "Update", () -> PackUpdater.check(false))
                                .description("Check installed ZIPs on Modrinth and install newer compatible releases once.")
                                .disabled(() -> MixinHealth.failed("PackRecoveryMixin")),
                        new StatusRow("Pack updates", PackUpdater::status))
                        .pageSummary("Open the pack manager, and choose how packs reload, recover and update."),
                group("memory_storage", "Memory Storage",
                        new StatusRow("Disk usage", StorageManager::summary),
                        new StatusRow("Clips / pending / exports / trash", StorageManager::breakdown),
                        ButtonSetting.semantic("Check Storage", "Scan", StorageManager::scan)
                                .description("Count clips, unfinished recordings, exports and trash on disk."),
                        new StatusRow("Start budget", StorageManager::budget),
                        ButtonSetting.semantic("Storage Budget", "Next", StorageManager::cycle)
                                .description("Block new saves, recordings and exports at this usage. Existing recordings may finish. Keep at least 256 MiB free to start."),
                        ButtonSetting.semantic("Memory Library Trash", "Browse", StorageManager::openTrash)
                                .description("Search deleted clips and restore them. Choose a different name only if it is already in use."),
                        ButtonSetting.semantic("Open Memory Folder", "Open", StorageManager::open)
                                .description("Review exports and the .trash folder. Trashed clips occupy space until manually removed."),
                        new StatusRow("Storage advice", StorageManager::status))
                        .pageSummary("Check disk space, manage the storage budget and recover clips."),
                group("profile_sharing", "Profiles",
                        ButtonSetting.semantic("Assign Current Server", "Assign", ProfileTools::bindServer)
                                .description("Use this profile's HUD and recording choices on future joins. Packs follow Separate Packs. Edit existing assignments in Profiles."),
                        new StatusRow("Assignment", () -> ProfileTools.rule),
                        new StatusRow("Included", ProfileSharing::scope),
                        ButtonSetting.semantic("Sharing Scope", "Next", ProfileSharing::scopeNext)
                                .description("Choose all portable settings, HUD layouts, appearance or gameplay. Both Copy and Import use this choice."),
                        ButtonSetting.semantic("Export Active Profile", "Copy", ProfileSharing::copy)
                                .description("Share appearance, HUD positions and feature settings without locations, controls, pack names or server addresses."),
                        ButtonSetting.semantic("Import from Clipboard", "Preview", ProfileSharing::paste)
                                .description("Check clipboard settings before saving an inactive copy."),
                        new StatusRow("Import changes", ProfileSharing::difference),
                        ButtonSetting.semantic("Review Changes", "Next", ProfileSharing::nextDifference)
                                .disabled(() -> !ProfileSharing.canBrowseImport())
                                .description("Browse each change from your current profile."),
                        ButtonSetting.semantic("Create Imported Profile", "Save copy", ProfileSharing::confirm)
                                .disabled(() -> !ProfileSharing.canConfirm())
                                .description("Save the reviewed settings as a separate profile without switching."),
                        new StatusRow("Sharing", () -> ProfileSharing.status))
                        .pageSummary("Copy a profile or import one from the clipboard."),
                group("profile_compare", "Compare Profiles",
                        ButtonSetting.semantic("Preview Another Profile", "Next", ProfileSharing::preview)
                                .description("Compare with the active profile before switching. The preview shows up to six changed settings."),
                        new StatusRow("Differences", () -> ProfileSharing.changes),
                        new StatusRow("Packs and keys", () -> ProfileSharing.warnings),
                        new StatusRow("Selected difference", ProfileSharing::item),
                        ButtonSetting.semantic("Browse Differences", "Next", ProfileSharing::nextItem)
                                .disabled(() -> !ProfileSharing.hasItem())
                                .description("Browse each setting, pack list or group of controls that differs from the active profile."),
                        ButtonSetting.semantic("Include Difference", "Toggle", ProfileSharing::pick)
                                .disabled(() -> !ProfileSharing.hasItem())
                                .description("Include or exclude this change in a combined copy. Canvas dimensions and pixels always travel together."),
                        ButtonSetting.semantic("Save Combined Profile", "Save copy", ProfileSharing::combine)
                                .disabled(() -> !ProfileSharing.hasSelection())
                                .description("Copy your active profile with only the changes selected from the preview."),
                        new StatusRow("Across profiles", () -> "Performance, menu size, search and sharing preferences"),
                        ButtonSetting.semantic("Use Previewed Profile", "Switch", ProfileSharing::activate)
                                .disabled(() -> !ProfileSharing.canSwitch())
                                .description("Switch to the profile you just reviewed. Missing packs leave the current selection in place."))
                        .pageSummary("Check differences, unavailable packs and shared bindings."),
                group("profile_history", "Local Profile History",
                        ButtonSetting.semantic("Browse Saved Versions", "Next", ProfileSharing::browse)
                                .description("Show earlier versions of the active profile. Aurora keeps up to eight snapshots per profile and 32 total. Current settings are skipped."),
                        new StatusRow("Saved version", () -> ProfileSharing.history),
                        ButtonSetting.semantic("Use Saved Version", "Switch", ProfileSharing::undo)
                                .disabled(() -> !ProfileSharing.canRestore())
                                .description("Undo edits by switching to a recovered copy. Keep the original profile for switching back."),
                        ButtonSetting.semantic("Restore as New Profile", "Restore", ProfileSharing::restore)
                                .disabled(() -> !ProfileSharing.canRestore())
                                .description("Create a separate copy with the saved layout, settings, controls and packs. Your active profile stays unchanged."))
                        .pageSummary("Restore a previous version without overwriting your settings."))));
    }

    /** Id prefix of the Keybinds page's per-feature groups, whose rows mirror rows indexed under their feature. */
    static final String FEATURE_KEYS_PREFIX = "settings_page.keys.";

    /** Whether an entry is a Keybinds-page mirror group; search skips its rows so each key is found once, on its feature. */
    static boolean isKeyMirror(FeatureMetadata entry) {
        return entry.id.startsWith(FEATURE_KEYS_PREFIX);
    }

    /** Use the same bindings on both screens. Standalone labels include enough context to tell keys apart. */
    private static List<FeatureMetadata> featureKeys() {
        var groups = new java.util.LinkedHashMap<String, List<FeatureSetting>>();
        for (String title : List.of("Movement & Chat", "Combat", "Maps", "Media Controls", "Memory"))
            groups.put(title, new ArrayList<>());
        for (var feature : FeatureRegistry.all()) {
            for (var row : feature.settings) {
                if (!(row instanceof KeybindSetting key)) continue;
                String title = switch (feature.id) {
                    case "pulsar", "hitbox", "totem_pop" -> "Combat";
                    case "waypoints", "world_map", "minimap" -> "Maps";
                    case "media_controls" -> "Media Controls";
                    case "memory" -> "Memory";
                    default -> "Movement & Chat";
                };
                String label = switch (feature.id) {
                    case "pulsar" -> "Pulsar Dashboard";
                    case "zoom", "free_look" -> feature.displayName + " (Hold)";
                    case "hitbox", "minimap" -> "Toggle " + feature.displayName;
                    case "world_map" -> "Open World Map";
                    case "waypoints" -> row.label.equals("Drop Key") ? "Drop Waypoint" : "Open Waypoint Manager";
                    case "totem_pop" -> "Reset Totem Counter";
                    default -> row.label.endsWith(" Key") ? row.label.substring(0, row.label.length() - 4) : row.label;
                };
                groups.get(title).add(key.mirror(label));
            }
        }
        List<FeatureMetadata> out = new ArrayList<>();
        groups.forEach((title, keys) -> {
            if (!keys.isEmpty()) out.add(group("keys." + title, title, keys.toArray(FeatureSetting[]::new))
                    .pageSummary("These shortcuts can also be changed on each feature's page."));
        });
        return out;
    }

    /** A registered Settings-tab feature, by id. */
    private static FeatureMetadata entry(String id) {
        return FeatureRegistry.settings().stream().filter(meta -> meta.id.equals(id)).findFirst().orElseThrow();
    }

    /**
     * A page entry that groups rows owned by other features under one
     * header. It has no switch of its own and no detail screen; its id is
     * namespaced so it can never collide with a catalog feature id.
     */
    private static FeatureMetadata group(String id, String name, FeatureSetting... rows) {
        return new FeatureMetadata("settings_page." + id, name, "", () -> true, v -> {}, List.of(rows))
                .noSettingsToggle(true)
                .pageGroup(true);
    }

    private static FeatureMetadata testHistory() {
        List<FeatureSetting> rows = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            int index = i;
            rows.add(ButtonSetting.semantic("Test " + (i + 1), "Compare", () -> HardwareMonitor.select(index))
                    .description("Compare this run with your latest gameplay test.")
                    .visibleWhen(() -> HardwareMonitor.hasRun(index)));
            rows.add(StatusRow.summary("Result", () -> HardwareMonitor.run(index, false), HardwareMonitor::summaryRevision)
                    .visibleWhen(() -> HardwareMonitor.hasRun(index)));
            rows.add(StatusRow.summary("Settings", () -> HardwareMonitor.run(index, true), HardwareMonitor::summaryRevision)
                    .visibleWhen(() -> HardwareMonitor.hasRun(index)));
        }
        rows.add(new StatusRow("Latest vs earlier", HardwareMonitor::comparison));
        return group("test_history", "Local tests", rows.toArray(FeatureSetting[]::new))
                .pageSummary("Up to ten successful runs, newest first.");
    }

    private static FeatureMetadata compatibility() {
        List<FeatureSetting> rows = new ArrayList<>();
        rows.add(new StatusRow("Ephemera", () -> !EphemeraBridge.isLoaded() ? "Not installed"
                : EphemeraBridge.hasSettings() ? "Connected" : "Settings unavailable"));
        rows.add(StatusRow.summary("Renderer", () -> EphemeraBridge.hasSettings()
                ? EphemeraBridge.statusSummary() : com.aurora.client.adapter.NativeUi.gpuBackend()));
        var overlaps = OptimizationOwners.overlaps(MixinHealth.standDowns());
        if (overlaps.isEmpty()) rows.add(new StatusRow("Other overlapping mods", () -> "None detected"));
        for (var match : overlaps) rows.add(new StatusRow(match.area(), () -> match.mod() + " handles this. Aurora skips its own changes."));
        if (EphemeraBridge.isLoaded() && MixinHealth.stoodDown("BackgroundReloadMixin")
                && net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("minecraft")
                        .map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals("26.3")).orElse(false)) {
            rows.add(new StatusRow("RRLS and Ephemera", () -> "May disable GUI caching"));
            rows.add(new StatusRow("Alternative", () -> "Use Background Reloads without RRLS"));
        }
        // The report button lives once, under Support (it ran the same report as Copy Diagnostics).
        return group("compatibility", "Compatibility", rows.toArray(FeatureSetting[]::new))
                .pageSummary("See which installed mods handle overlapping features.");
    }

    private static FeatureMetadata optimizationOwners(AuroraConfig cfg) {
        List<FeatureSetting> rows = new ArrayList<>();
        String[] filter = {""};
        rows.add(new TextSetting("Find an optimization", () -> filter[0],
                value -> filter[0] = value.toLowerCase(java.util.Locale.ROOT))
                .description("Filter by optimization name.").transientInput());
        for (var entry : OptimizationOwners.ALL) {
            String search = entry.label().toLowerCase(java.util.Locale.ROOT);
            rows.add(new StatusRow(entry.label(), new java.util.function.Supplier<>() {
                long generation = -1;
                String owner;
                public String get() {
                    if (generation != MixinHealth.generation()) {
                        generation = MixinHealth.generation();
                        owner = OptimizationOwners.owner(entry.gate());
                    }
                    return !"Aurora".equals(owner) ? owner
                            : entry.enabled().test(cfg) ? "Aurora" : "Aurora (off)";
                }
            }).visibleWhen(() -> filter[0].isEmpty() || search.contains(filter[0])));
        }
        return group("optimization_owners", "Optimization Owners", rows.toArray(FeatureSetting[]::new))
                .pageSummary("The mod responsible for each optimization. Other mods keep their own switches.");
    }

    private static void attachEphemeraSettings() {
        ephemeraSettingsAttached = true;
        List<FeatureMetadata> groups = new ArrayList<>();
        groups.add(group("ephemera_engine", "Ephemera Engine",
                StatusRow.summary("Engine health", EphemeraBridge::healthSummary),
                ButtonSetting.semantic("Open Ephemera Settings", () -> EphemeraBridge.openConfigScreen(
                        com.aurora.client.adapter.NativeUi.screen(net.minecraft.client.Minecraft.getInstance())))
                        .description(EphemeraBridge::statusSummary))
                .pageSummary("Ephemera's health, with its rendering settings below."));
        var categories = new java.util.LinkedHashMap<String, List<FeatureSetting>>();
        for (var opt : EphemeraBridge.options()) {
            String category = opt.category().isBlank() ? "General" : opt.category();
            var rows = categories.computeIfAbsent(category, ignored -> new ArrayList<>());
            String key = opt.key();
            boolean vulkanOnly = key.equals("terrainVulkanMeshShaders") && !EphemeraBridge.backend().equals("VULKAN");
            boolean terrain = key.startsWith("terrain") && !key.equals("terrainEngineEnabled");
            java.util.function.BooleanSupplier needsTerrain = () -> terrain && !EphemeraBridge.getBoolean("terrainEngineEnabled");
            String label = opt.label() + (opt.requiresRestart() ? " (restart)" : "");
            rows.add(new BooleanSetting(label, () -> EphemeraBridge.getBoolean(key),
                    value -> EphemeraBridge.setBoolean(key, value))
                    .resetDefault(opt::defaultValue)
                    .description(() -> vulkanOnly ? "Requires Vulkan." : needsTerrain.getAsBoolean()
                            ? "Enable the terrain engine first." : opt.description())
                    .disabled(() -> vulkanOnly || needsTerrain.getAsBoolean()));
            if (vulkanOnly) rows.add(new StatusRow("Mesh shaders", () -> "Requires Vulkan"));
            if (key.equals("terrainEngineEnabled"))
                rows.add(new StatusRow("Terrain options", () -> "Enable the terrain engine first")
                        .visibleWhen(needsTerrain));
        }
        categories.forEach((category, rows) -> groups.add(group("ephemera_" + category.toLowerCase(java.util.Locale.ROOT),
                "Ephemera \u00b7 " + category, rows.toArray(FeatureSetting[]::new))));
        for (int i = 0; i < PAGES.size(); i++) {
            Page page = PAGES.get(i);
            if ("Performance".equals(page.label())) {
                List<FeatureMetadata> entries = new ArrayList<>(page.entries());
                entries.addAll(groups);
                PAGES.set(i, new Page(page.label(), List.copyOf(entries)));
                return;
            }
        }
    }

    /** Menu Size slider index (0 = Auto, 1..19 = 1.5x..6.0x in 0.25x steps). */
    private static int menuScaleToIndex(float configured) {
        float clean = com.aurora.client.ui.util.MenuScale.sanitize(configured);
        if (clean <= 0f) return 0;
        return Math.max(1, Math.min(19, Math.round((clean - 1.25f) * 4f)));
    }

    private static float indexToMenuScale(int index) {
        if (index <= 0) return com.aurora.client.ui.util.MenuScale.AUTO;
        return Math.min(com.aurora.client.ui.util.MenuScale.MAX, 1.25f + index * 0.25f);
    }

    /** Search Typo Tolerance's segments; the ordinal is the stored value (0–3). */
    private enum SearchTolerance {
        EXACT("Exact"), ONE("1"), TWO("2"), THREE("3");

        private final String label;

        SearchTolerance(String label) { this.label = label; }

        String label() { return label; }

        static SearchTolerance of(int value) {
            return values()[Math.max(0, Math.min(values().length - 1, value))];
        }
    }
}
