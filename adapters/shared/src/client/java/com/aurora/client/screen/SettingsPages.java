package com.aurora.client.screen;

import com.aurora.client.compat.EphemeraOwnership;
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
 * of rows owned by Performance, or by no feature at all. Five pages since
 * 2026-12-06: General (keys, search, sound, server list, Streamer Mode),
 * Appearance, World &amp; HUD, Performance and Tools (screens and support).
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
                .description("Checks Aurora keys and profile hotkeys on all three supported Minecraft versions. Copies any warnings to your clipboard.");
        FeatureSetting searchInstant = new BooleanSetting("Instant Search",
                () -> cfg.searchInstant, v -> { cfg.searchInstant = v; AuroraConfig.save(); }).resetDefault("searchInstant", () -> defaults.searchInstant)
                .description("Focuses the search bar when the Aurora menu opens or you return to the Features tab, so you can type straight away.");
        FeatureSetting searchTolerance = new SegmentedSetting<>("Search Typo Tolerance", SearchTolerance.class,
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
        // General: what you set once and rarely revisit, keys first.
        PAGES.add(new Page("General", List.of(
                group("aurora_keys", "Aurora Keys", hudEditorKey, keyPortability).pageSummary("Keys that open Aurora's own screens."),
                group("search", "Search", searchInstant, searchTolerance).pageSummary("How the search bar finds features and settings."),
                entry("text_editing").pageSummary("Keyboard and mouse editing in single-line fields, including chat."),
                group("startup_chime", "Startup Chime", startupChime, chimeSound, previewChime)
                        .pageSummary("A sound when the main menu is ready."),
                entry("sound_volumes").pageSummary("Lower or mute individual Minecraft sounds."),
                entry("server_list").pageSummary("Reorder servers in the Multiplayer list by dragging."),
                entry("streamer_mode").pageSummary("Hides your name, skin, coordinates and server address on screen."))));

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
                            cfg.textSize = v;
                            AuroraConfig.save();
                            com.aurora.client.ui.util.MenuScaleContext.applyToOpenScreen();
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
        PAGES.add(new Page("Appearance", List.of(
                group("window", "Window", borderless, maximized, windowed).pageSummary("Borderless window sizes for this session."),
                group("menu_scale", "Size", menuSize, textSize)
                        .pageSummary("The scale and text size of Aurora's windows, separate from Minecraft's GUI scale."),
                entry("theme").pageSummary("The accent, window tint and glass of every Aurora screen."),
                entry("text_fonts").pageSummary("The typeface and style of Aurora's text, and where it applies."),
                entry("custom_title").pageSummary("Aurora's own title screen in place of the vanilla one."),
                group("feature_cards", "Feature Order", categories, arrangeCards, resetCardOrder)
                        .pageSummary("The order of features in the sidebar."),
                group("interface_motion", "Motion", reducedMotion, transitionSpeed).pageSummary("Animation and motion preferences for Aurora's menus."))));

        List<FeatureMetadata> worldEntries = new ArrayList<>();
        if (EphemeraOwnership.ownsWorldVisuals()) {
            worldEntries.add(group("world_visuals", "World Visuals", FeatureRegistry.mappingAction("Open Ephemera Settings",
                    "Adjust Gradient Dithering and Smooth Fog in Ephemera's Visuals tab.",
                    com.aurora.client.compat.EphemeraBridge::openConfigScreen)));
        } else {
            worldEntries.add(entry("gradient_dither").pageSummary("Removes color banding from skies, fog and dark scenes."));
            worldEntries.add(entry("smooth_fog").pageSummary("Softens harsh distance fog edges across the horizon."));
        }
        worldEntries.add(entry("tab_list").pageSummary("Clean up and restyle the multiplayer player list."));
        worldEntries.add(entry("nametags").pageSummary("Your own nametag in third person, and nametag styling."));
        PAGES.add(new Page("World & HUD", List.copyOf(worldEntries)));

        PAGES.add(new Page("Performance", List.of(
                entry("decoupled_input").pageSummary("Applies mouse movement at the very start of each frame."),
                group("debug_screen", "Debug Screen", shared.debugEntryCache()).pageSummary("Makes the F3 screen cheaper to draw."),
                group("maps", "Maps", shared.minimapRefreshCap()).pageSummary("Limits how often the minimap redraws its terrain."))));

        FeatureSetting openScreenshots = FeatureRegistry.mappingAction("Open Screenshot Manager",
                "Browse and organize Minecraft screenshots, or save cropped and redacted copies.",
                screen -> com.aurora.client.adapter.NativeUi.setScreen(net.minecraft.client.Minecraft.getInstance(),
                        new ScreenshotManagerScreen(screen)));
        FeatureSetting resourcepackFolders = new BooleanSetting("Resource Pack Folders",
                () -> cfg.resourcepackFoldersEnabled, v -> { cfg.resourcepackFoldersEnabled = v; AuroraConfig.save(); })
                .resetDefault("resourcepackFoldersEnabled", () -> defaults.resourcepackFoldersEnabled)
                .description("Discovers resource packs inside subfolders of resourcepacks/ and opens Aurora's folder-aware manager in Options → Resource Packs.");
        boolean externalReload = com.aurora.client.health.MixinHealth.stoodDown("BackgroundReloadMixin");
        FeatureSetting backgroundReload = new BooleanSetting(externalReload ? "Handled by RRLS" : "Background Reloads",
                () -> cfg.resourcepackBackgroundReload, v -> { cfg.resourcepackBackgroundReload = v; AuroraConfig.save(); })
                .resetDefault("resourcepackBackgroundReload", () -> defaults.resourcepackBackgroundReload)
                .description("Keep playing or using menus while resource packs reload. Startup and error recovery still show the loading screen.")
                .disabled(() -> externalReload || com.aurora.client.health.MixinHealth.failed("BackgroundReloadMixin"));
        FeatureSetting openPackManager = ButtonSetting.semantic("Open Pack Manager…",
                () -> {
                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                    if (mc != null) {
                        com.aurora.client.adapter.NativeUi.setScreen(mc,
                                ResourcePackManagerScreen.open(com.aurora.client.adapter.NativeUi.screen(mc)));
                    }
                })
                .description("Opens Aurora's folder-aware resource pack manager with subfolder navigation, search, and load-order controls.");
        FeatureSetting copyDiagnostics = ButtonSetting.semantic("Copy Diagnostics", "Copy",
                com.aurora.client.diagnostics.DiagnosticsReport::runAndCopy)
                .description("Closes this menu, measures frame times for 5 seconds, then copies a text report to your clipboard: your mod list, any Aurora feature that could not start and why, the renderer, recent Aurora errors and the frame-time result. Nothing is sent anywhere; paste it where you are asking for help. It contains no account, world or server names.");
        FeatureSetting copyDiagnosticsDiff = ButtonSetting.semantic("Copy Diagnostics Diff", "Copy",
                com.aurora.client.diagnostics.DiagnosticsReport::copyLastDiff)
                .description("Compares the two latest completed local diagnostics runs. Copies frame times, UI fills, and any health changes.");
        // Tools: screens Aurora adds, and the diagnostics report.
        PAGES.add(new Page("Tools", List.of(
                group("screenshots", "Screenshots", openScreenshots).pageSummary("Browse, crop and redact screenshots."),
                group("resource_packs", "Resource Packs", resourcepackFolders, backgroundReload, openPackManager)
                        .pageSummary("Organize resource packs into folders, with search and load order."),
                group("support", "Support", copyDiagnostics, copyDiagnosticsDiff)
                        .pageSummary("Collects a diagnostics report to attach to bug reports."))));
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

    private static void attachEphemeraSettings() {
        ephemeraSettingsAttached = true;
        List<FeatureSetting> rows = new ArrayList<>();
        rows.add(ButtonSetting.semantic("Open Ephemera Settings", () ->
                com.aurora.client.compat.EphemeraBridge.openConfigScreen(
                        com.aurora.client.adapter.NativeUi.screen(net.minecraft.client.Minecraft.getInstance())))
                .description(com.aurora.client.compat.EphemeraBridge::statusSummary));
        String currentCategory = null;
        for (com.aurora.client.compat.EphemeraBridge.OptionInfo opt : com.aurora.client.compat.EphemeraBridge.options()) {
            String cat = opt.category();
            if (cat != null && !cat.isEmpty() && !cat.equals(currentCategory)) {
                rows.add(new SectionHeaderSetting(cat));
                currentCategory = cat;
            }
            String key = opt.key();
            String desc = opt.requiresRestart()
                    ? opt.description() + " (Requires restart.)"
                    : opt.description();
            rows.add(new BooleanSetting(opt.label(),
                    () -> com.aurora.client.compat.EphemeraBridge.getBoolean(key),
                    v -> com.aurora.client.compat.EphemeraBridge.setBoolean(key, v))
                    .resetDefault(opt::defaultValue)
                    .description(desc));
        }
        FeatureMetadata ephemeraGroup = group("ephemera_engine", "Ephemera Engine",
                rows.toArray(FeatureSetting[]::new))
                .pageSummary("Hardware-accelerated terrain, culling, and visuals provided by Ephemera.");
        for (int i = 0; i < PAGES.size(); i++) {
            Page page = PAGES.get(i);
            if ("Performance".equals(page.label())) {
                List<FeatureMetadata> entries = new ArrayList<>(page.entries());
                entries.add(ephemeraGroup);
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
