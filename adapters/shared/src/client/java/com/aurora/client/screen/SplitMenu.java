package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.module.Module;
import com.aurora.client.module.ModuleManager;
import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.screen.setting.SectionHeaderSetting;
import com.aurora.client.search.SearchIndex;
import com.aurora.client.search.SearchMatcher;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.GlassEditBox;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ScrollbarChrome;
import com.aurora.client.ui.component.ToggleSwitch;
import com.aurora.client.ui.component.TooltipPresenter;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.util.AuroraBrand;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.ui.util.SplitLayout;
import com.aurora.client.ui.util.WordWrap;
import com.aurora.client.util.ScrollFade;
import com.aurora.client.util.SmoothScroll;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.aurora.client.ui.util.SplitLayout.ROW;

/** One navigation session. Only the detail host changes when a different feature is inspected. */
final class SplitMenu {
    private static final String ENABLED = "@enabled";
    private static final List<String> FILTERS = List.of("", ENABLED, "@recent", "@modified");

    static void openFilter(String filter) {
        var host = NativeUi.screen(Minecraft.getInstance());
        if (host instanceof FeatureDetailScreen detail) detail.openFilter(filter);
        else new SplitMenu(host).filter(filter);
    }

    private void filter(String filter) {
        page = null;
        first = 0;
        arranging = false;
        selectedHit = null;
        scope = filter;
        query = "";
        focusSearch = true;
        show(detail());
    }

    private static final String[] TABS = {"Features", "Settings", "Profiles"};
    private static final List<FeatureGroup> GROUPS = List.of(FeatureGroup.values());
    private static final String[] PAGE_ICONS = {"tune", "keyboard", "palette", "map", "speed", "monitoring", "extension"};
    private static List<FeatureMetadata> cachedFeatureSource;
    private static Map<String, FeatureMetadata> cachedFeaturesMap;
    private static List<SettingsPages.Page> cachedPagesSource;
    private static Map<String, SettingsPages.Page> cachedDestinationsMap;
    private static List<Module> cachedGroupSource;
    @SuppressWarnings("unchecked")
    private static List<Module>[] cachedByGroup;
    private static final Component COMP_EMPTY = Component.empty();
    private static final Component COMP_SELECTED = Component.literal("Selected");
    private static final Component COMP_ENABLED = Component.literal("Enabled");
    private static final Component COMP_DISABLED = Component.literal("Disabled");
    private static final Component COMP_COLLAPSED = Component.literal("Collapsed");
    private static final Component COMP_EXPANDED = Component.literal("Expanded");
    private static final Component COMP_ON = Component.literal("On");
    private static final Component COMP_OFF = Component.literal("Off");
    private static final Component COMP_ESCAPE = Component.literal("Escape");
    private static final Component COMP_EXPAND_ALL = Component.literal("Expand all");
    private static final Component COMP_COLLAPSE_ALL = Component.literal("Collapse all");
    private static final Component COMP_RESET_ORDER_HINT = Component.literal("Keeps categories and settings");
    private static final Supplier<Component> SUPPLIER_EMPTY = () -> COMP_EMPTY;
    private static final java.util.function.BooleanSupplier ALWAYS_TRUE = () -> true;
    private static final Map<String, Component> CACHED_LITERALS = new HashMap<>();

    private static Component literal(String text) {
        return CACHED_LITERALS.computeIfAbsent(text, Component::literal);
    }

    private record RowFitKey(String label, String detail, int room, long metricsKey) {}
    private record RowFit(List<Component> lines, Component caption) {}
    private static final Map<RowFitKey, RowFit> ROW_FIT_CACHE = new HashMap<>(128);
    private record HeadingFitKey(String label, int room, long metricsKey) {}
    private static final Map<HeadingFitKey, List<Component>> HEADING_FIT_CACHE = new HashMap<>(32);
    private record TabMetricsKey(int tabWidth, long metricsKey) {}
    private record TabMetrics(Component[] compactTabs, int[] tabWidths) {}
    private static final Map<TabMetricsKey, TabMetrics> TAB_METRICS_CACHE = new HashMap<>(8);

    private static void ensureStaticCatalog() {
        boolean catalogChanged = false;
        var modulesList = FeatureRegistry.modules();
        if (cachedFeatureSource != modulesList || cachedFeaturesMap == null) {
            var fm = new HashMap<String, FeatureMetadata>(modulesList.size() * 2);
            for (var feature : modulesList) fm.put(feature.id, feature);
            cachedFeatureSource = modulesList;
            cachedFeaturesMap = fm;
            catalogChanged = true;
        }
        var currentPages = List.copyOf(FeatureRegistry.settingsPages());
        if (cachedPagesSource == null || !cachedPagesSource.equals(currentPages) || cachedDestinationsMap == null) {
            var dm = new HashMap<String, SettingsPages.Page>();
            for (var p : currentPages) for (var entry : p.entries()) dm.put(entry.id, p);
            cachedPagesSource = currentPages;
            cachedDestinationsMap = dm;
            catalogChanged = true;
        }
        if (catalogChanged) InspectorPage.clearCaches();
    }

    @SuppressWarnings("unchecked")
    private static List<Module>[] groupedModules(List<Module> ordered) {
        if (cachedGroupSource == ordered && cachedByGroup != null) return cachedByGroup;
        List<Module>[] buckets = new List[GROUPS.size()];
        for (int i = 0; i < buckets.length; i++) buckets[i] = new ArrayList<>();
        for (Module m : ordered) {
            buckets[FeatureGroup.of(m.id).ordinal()].add(m);
        }
        cachedGroupSource = ordered;
        cachedByGroup = buckets;
        return buckets;
    }

    /** Idle warmup hook: pre-builds catalog maps, FeaturePreferences, preview classes, and common InspectorPages. */
    static void warmCatalog() {
        ensureStaticCatalog();
        groupedModules(ModuleManager.getInstance().getModules());
        for (var feature : cachedFeatureSource) {
            feature.preferences();
        }
        for (String id : new String[]{"zoom", "overlays", "crosshair", "animations", "info_module"}) {
            FeatureMetadata f = cachedFeaturesMap.get(id);
            if (f != null) InspectorPage.cachedForFeature(f);
        }
        for (var p : cachedPagesSource) {
            InspectorPage.cachedForSettings(p);
        }
        // Trigger one-time static initialization of heavy preview/manager classes on an idle frame so
        // switching to Overlays/Info HUD/Animations/Profiles/Waypoints/Packs never incurs a class-init stall.
        InspectorHudPreview.forFeature("overlays");
        try {
            ClassLoader cl = SplitMenu.class.getClassLoader();
            Class.forName(AnimationPreview.class.getName(), true, cl);
            Class.forName(com.aurora.client.config.AnimationPreset.class.getName(), true, cl);
            Class.forName(com.aurora.client.config.InfoHud.class.getName(), true, cl);
            Class.forName(com.aurora.client.diagnostics.HardwareMonitor.class.getName(), true, cl);
        } catch (Throwable ignored) {}
    }

    /** Pages pre-measured during idle title-screen warmup (landing features + all settings pages). */
    static List<InspectorPage> pagesForWarmup() {
        ensureStaticCatalog();
        List<InspectorPage> list = new ArrayList<>(16);
        for (String id : new String[]{"zoom", "overlays", "crosshair", "animations", "info_module"}) {
            FeatureMetadata f = cachedFeaturesMap.get(id);
            if (f != null) list.add(InspectorPage.cachedForFeature(f));
        }
        for (var p : cachedPagesSource) {
            list.add(InspectorPage.cachedForSettings(p));
        }
        return list;
    }

    /**
     * Pure-CPU sidebar text warmup: populates tab metrics, category heading fits, and row fits
     * for the resolved split layout under the active compact font metrics (zero widgets or GPU calls).
     */
    static void warmSidebarText(SplitLayout bounds, Font font) {
        if (bounds == null || font == null) return;
        ensureStaticCatalog();
        int width = bounds.sidebar() - 24;
        long mk = AuroraFontRenderer.metricsKey();
        int tabStripW = Math.max(width + 4, 135);
        var tabKey = new TabMetricsKey(tabStripW, mk);
        if (!TAB_METRICS_CACHE.containsKey(tabKey)) {
            if (TAB_METRICS_CACHE.size() > 32) TAB_METRICS_CACHE.clear();
            Component[] comps = new Component[TABS.length];
            int[] widths = new int[TABS.length];
            boolean small = false;
            for (int i = 0; i < TABS.length; i++) {
                int tabW = (i + 1) * tabStripW / TABS.length - i * tabStripW / TABS.length;
                widths[i] = font.width(TABS[i]);
                small |= widths[i] > tabW - 17;
            }
            for (int i = 0; i < TABS.length; i++) {
                int tabW = (i + 1) * tabStripW / TABS.length - i * tabStripW / TABS.length;
                comps[i] = small ? AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeRole(font,
                        TABS[i], tabW - 5, AuroraFontRenderer.Role.CAPTION)) : null;
                if (small) widths[i] = font.width(comps[i]);
            }
            TAB_METRICS_CACHE.put(tabKey, new TabMetrics(comps, widths));
        }
        int headingRoom = width - 36;
        for (var group : GROUPS) {
            var hKey = new HeadingFitKey(group.label, headingRoom, mk);
            if (!HEADING_FIT_CACHE.containsKey(hKey)) {
                if (HEADING_FIT_CACHE.size() > 64) HEADING_FIT_CACHE.clear();
                HEADING_FIT_CACHE.put(hKey, List.of(AuroraFontRenderer.role(
                        AuroraFontRenderer.ellipsizeRole(font, group.label, headingRoom, AuroraFontRenderer.Role.HEADING),
                        AuroraFontRenderer.Role.HEADING)));
            }
        }
        int labelInset = width >= 160 ? 34 : 29;
        int switchInset = width >= 160 ? 16 : 0;
        int featureRoom = Math.max(1, (width - (36 + switchInset)) - labelInset - 6);
        int pageRoom = Math.max(1, width - labelInset - 6);
        for (var m : ModuleManager.getInstance().getModules()) {
            var rKey = new RowFitKey(m.name, null, featureRoom, mk);
            if (!ROW_FIT_CACHE.containsKey(rKey)) {
                if (ROW_FIT_CACHE.size() > 512) ROW_FIT_CACHE.clear();
                List<Component> lines = font.width(m.name) <= featureRoom ? List.of()
                        : WordWrap.lines(m.name, featureRoom, 2, text -> AuroraFontRenderer.captionWidth(font, text))
                                .stream().map(AuroraFontRenderer::caption).toList();
                ROW_FIT_CACHE.put(rKey, new RowFit(lines, null));
            }
        }
        for (var p : cachedPagesSource) {
            String detail = settingsPageContext(p.label());
            var rKey = new RowFitKey(p.label(), detail, pageRoom, mk);
            if (!ROW_FIT_CACHE.containsKey(rKey)) {
                if (ROW_FIT_CACHE.size() > 512) ROW_FIT_CACHE.clear();
                Component cap = AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, detail, pageRoom));
                List<Component> lines = List.of(literal(AuroraFontRenderer.ellipsize(font, p.label(), pageRoom, 0)));
                ROW_FIT_CACHE.put(rKey, new RowFit(lines, cap));
            }
        }
    }

    private static String settingsPageContext(String label) {
        return switch (label) {
            case "General" -> "Search, text, sound";
            case "Keybinds" -> "Shortcuts, conflicts";
            case "Diagnostics" -> "Tests, reports";
            case "Appearance" -> "Theme, text, layout";
            case "World & HUD" -> "Fog, players, HUD";
            case "Performance" -> "Input, rendering";
            case "Tools" -> "Packs, screenshots";
            default -> "";
        };
    }

    private final Map<String, FeatureMetadata> features;
    private final List<SettingsPages.Page> pages = List.copyOf(FeatureRegistry.settingsPages());
    private final Map<String, SettingsPages.Page> destinations;
    // One client-thread snapshot. Never retain a screen, its controls or navigation state.
    private record CatalogSearch(List<Module> modules, List<SettingsPages.Page> pages, SearchIndex<Module> index) {}
    private static CatalogSearch cachedSearch;
    // Saved places belong to this menu and world only. Never keep them in the static catalog.
    private SearchIndex<Module> places;
    private long placesRevision;
    private String placesScope;
    private static List<String> indexedProfiles = List.of();

    static Screen globalSearch(Screen parent) {
        var menu = new SplitMenu(parent);
        menu.focusSearch = true;
        return menu.detail();
    }
    private final Set<String> collapsed = new HashSet<>();
    private String query = "";
    private String scope = "";
    private static final List<String> SCOPES = List.of("All features", "Enabled", "Recently changed", "Changed from defaults");
    private String selected;
    private String selectedHit;
    private SettingsPages.Page lastPage = pages.getFirst();
    private final Map<String, Double> offsets = new HashMap<>();
    private int first;
    private SettingsPages.Page page;
    private boolean opened;
    private boolean arranging;
    private boolean focusSearch;
    private final Screen parent;
    private FeatureDetailScreen keptDetail;

    /** Typing in Item Scale adds an item unless the player is already searching everything. */
    static boolean instantSearch(InspectorPage page, String query, boolean enabled) {
        return enabled && !page.settings && !("item_scale".equals(page.meta.id) && query.isEmpty());
    }

    static boolean overPageArrow(int center, int bottom, double mx, double my) {
        return Math.abs(mx - center) <= 16 && my >= bottom
                && my < bottom + SplitLayout.FOOTER;
    }

    static void pageArrow(GuiGraphicsExtractor g, Font font, int center, int bottom, int mx, int my) {
        int ink = overPageArrow(center, bottom, mx, my) ? MaterialSurface.inspectorInk()
                : MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph("expand_more"), center, bottom + 7, 16, ink);
    }

    SplitMenu(Screen parent) {
        this.parent = parent;
        ensureStaticCatalog();
        this.features = cachedFeaturesMap;
        this.destinations = cachedDestinationsMap;
        selected = features.containsKey("zoom") ? "zoom" : ModuleManager.getInstance().getModules().getFirst().id;
    }

    private SearchIndex<Module> searchIndex() {
        // Reordering replaces the module list. Ephemera can replace a page after startup.
        var modules = ModuleManager.getInstance().getModules();
        var profiles = com.aurora.client.config.profile.ProfileManager.getInstance().listProfileNames();
        if (cachedSearch != null && cachedSearch.modules == modules && cachedSearch.pages.equals(pages)
                && indexedProfiles.equals(profiles))
            return cachedSearch.index;
        var builder = SearchIndex.<Module>builder();
        for (var module : modules) addSearchEntry(builder, module, features.get(module.id), null);
        for (var p : pages) for (var entry : p.entries()) {
            if (SettingsPages.isKeyMirror(entry)) continue;
            addSearchEntry(builder, new Module(entry.id, entry.displayName, entry.description), entry, p);
        }
        for (var p : pages) {
            builder.entry(new Module("page/" + p.label(), p.label(), "Settings")).field("Settings " + p.label(), 3, null);
        }
        manager(builder, "packs", "Resource Pack Manager", "packs");
        manager(builder, "browse", "Modrinth Pack Browser", "download resource packs");
        manager(builder, "waypoints", "Waypoint Manager", "saved places");
        manager(builder, "screenshots", "Screenshot Manager", "screenshots");
        manager(builder, "profiles", "Profile Manager", "profiles");
        manager(builder, "memory", "Memory Library", "recordings clips");
        for (String section : List.of("Overview", "Reach", "Aim", "Jump Resets", "History", "Capture",
                "Combat", "Appearance", "Data", "Controls")) {
            String key = section.equals("Jump Resets") ? "jump" : section.toLowerCase(java.util.Locale.ROOT);
            manager(builder, "pulsar/" + key, "Pulsar · " + section, "Pulsar " + section);
        }
        for (String name : profiles) {
            builder.entry(new Module("profile/" + name, "Profile / " + name, "Profile options"))
                    .field("Profile " + name, 3, null).field(name, 3, null);
        }
        indexedProfiles = List.copyOf(profiles);
        cachedSearch = new CatalogSearch(modules, pages, builder.build());
        return cachedSearch.index;
    }

    private static void manager(SearchIndex.Builder<Module> builder, String id, String name, String alias) {
        builder.entry(new Module("manager/" + id, name, "Open " + name))
                .field(name, 5, null).field("Open " + name, 5, null).field(alias, 3, null);
    }

    /** A page or feature named exactly like the query takes precedence over a section or manager. */
    static List<SearchIndex.Hit<Module>> prioritizeDestination(List<SearchIndex.Hit<Module>> matches, String query) {
        for (int i = 0; i < matches.size(); i++) {
            var m = matches.get(i).value();
            if ((m.id.startsWith("page/") || !m.id.contains("/") && !m.id.startsWith("settings_page."))
                    && SearchMatcher.normalize(m.name).equals(query)) {
                if (i == 0) break;
                var ranked = new ArrayList<>(matches);
                var exact = ranked.remove(i);
                ranked.addFirst(new SearchIndex.Hit<>(m, ranked.getFirst().score(), exact.via()));
                return ranked;
            }
        }
        return matches;
    }

    private List<SearchIndex.Hit<Module>> results() {
        int tolerance = SearchMatcher.configuredTolerance();
        var general = prioritizeDestination(searchIndex().search(query, tolerance), SearchMatcher.normalize(query));
        var feature = WaypointFeature.get();
        if (feature == null || Minecraft.getInstance().level == null) return general;
        String scope = WaypointFeature.scopeKey();
        if (scope == null) return general;
        var points = feature.currentWorldWaypoints();
        if (points.isEmpty()) return general;
        if (places == null || placesRevision != feature.revision() || !scope.equals(placesScope)) {
            var builder = SearchIndex.<Module>builder();
            for (var point : points) {
                if (point == null || point.id == null) continue;
                String dimension = point.dimension.replace("minecraft:", "").replace('_', ' ');
                String detail = point.group.isBlank() ? dimension : point.group + " / " + dimension;
                builder.entry(new Module("waypoint/" + point.id, point.name + " / " + detail, "Edit " + point.name))
                        .field(point.name, 5, null).field("Waypoint " + point.name + " " + detail, 3, null)
                        .field(point.description, 1, null);
            }
            places = builder.build();
            placesRevision = feature.revision();
            placesScope = scope;
        }
        var matches = places.search(query, tolerance);
        if (matches.isEmpty()) return general;
        // Both lists are already ranked. Keep exact names first without sorting all hits again.
        var merged = new ArrayList<SearchIndex.Hit<Module>>(general.size() + matches.size());
        int j = 0;
        for (var hit : general) {
            while (j < matches.size() && matches.get(j).score() > hit.score()) merged.add(matches.get(j++));
            merged.add(hit);
        }
        while (j < matches.size()) merged.add(matches.get(j++));
        return merged;
    }

    /** The row index belongs to the indexed registry, even if the inspector later rearranges it. */
    static final class ControlResult extends Module {
        final String ownerId;
        final int row;

        ControlResult(String ownerId, int row, int part, String label, String trail) {
            super("control/" + ownerId + "/" + row + "." + part, label + " / " + trail, trail);
            this.ownerId = ownerId;
            this.row = row;
        }
    }

    static void addSearchEntry(SearchIndex.Builder<Module> builder, Module module,
                               FeatureMetadata feature, SettingsPages.Page owner) {
        String context = owner == null ? FeatureGroup.of(module.id).label : owner.label();
        var entry = builder.entry(module).field(module.name, 3, null).field(module.description, 1, null)
                .field(context + " " + module.name, 2, null);
        // Index retired names against the current destination, once per index rebuild.
        switch (module.id) {
            case "better_hitreg" -> entry.field("Custom Hitreg", 6, "Predict hit feedback").field("Hitreg Delay", 6, "Feedback delay");
            case "hit_color" -> entry.field("Tint Armor", 5, "Tint Armor on Hit");
            case "glint_color" -> entry.field("Tint Armor", 5, "Tint Armor Glint");
            case "settings_page.quick_start" -> entry.field("Choose Goal", 5, "Choose a Playstyle");
            case "server_list" -> entry.field("Multiplayer Server List", 5, "Drag to reorder servers");
            case "settings_page.support" -> entry.field("Copy Diagnostics", 5, "Copy report")
                    .field("Copy Diagnostics Diff", 5, "Copy changes");
            case "overlays" -> entry.field("Sunset", 5, "Sky Style").field("Sky & Weather", 6, "Sky Style").field("No Fog", 6, "Distance Fog").field("Pack Tweaks", 5, null)
                    .field("Low Fire", 4, "Fire Height").field("Clear Water", 4, "Underwater Clarity")
                    .field("Clear Lava", 4, "Lava Clarity").field("Time Changer", 4, "Time of Day")
                    .field("Custom Skybox", 6, "Sky Style").field("Aurora Sky", 6, "Sky Style")
                    .field("Northern Lights", 6, "Sky Style").field("Aurora Borealis", 6, "Sky Style");
            case "memory" -> entry.field("Export Motion Blur", 5, "Export Defaults");
            case "settings_page.menu_scale" -> entry.field("Menu Size", 5, "Menu Size").field("Text Size", 5, "Text Size");
            case "media_controls" -> entry.field("Local Music", 5, "Playback Source");
            case "visual_effects" -> entry.field("Pack Tweaks", 4, null).field("Saturation", 4, "Color Saturation")
                    .field("Directional Blur", 4, "Blur Type").field("Frame Blend", 4, "Blur Type");
            case "animations" -> entry.field("Hurt Cam", 6, "Damage Tilt Strength")
                    .field("Hurtcam", 6, "Classic Damage Tilt").field("Damage Tilt", 5, "Classic Damage Tilt")
                    .field("Old Animations", 4, null)
                    .field("Eating & Drinking", 4, "First-Person Eating");
            case "info_module" -> entry.field("F3", 6, null).field("Debug Screen", 5, null)
                    .field("Coordinates", 4, "Location").field("FPS", 4, "Frames");
            case "keystrokes" -> entry.field("CPS", 5, "CPS in Keystrokes").field("Clicks Per Second", 4, "CPS in Keystrokes");
            case "cps" -> entry.field("Clicks Per Second", 5, null);
            case "ping" -> entry.field("Latency", 5, null);
            case "nametags", "tab_list" -> entry.field("Ping", 4, "Ping").field("Latency", 4, "Ping");
            case "particles" -> entry.field("Totem of Undying", 6, "Totem of Undying").field("Totem Size", 5, "Totem of Undying").field("Totem Particles", 5, "Totem of Undying");
        }
        if (feature == null) return;
        entry.field(feature.pageSummary, 1, null);
        String section = "";
        for (int i = 0; i < feature.settings.size(); i++) {
            var row = feature.settings.get(i);
            if (row instanceof SectionHeaderSetting) {
                section = row.label;
                if (section.equals("Sky & Weather")) continue;
            }
            if (row instanceof com.aurora.client.screen.setting.SectionFooterSetting) continue;
            int partIndex = 0;
            for (var part : row.rowParts()) {
                String label = part.label;
                if (label == null || label.isBlank() || label.equals(module.name)) continue;
                String trail = owner == null ? module.name : context + " / " + module.name;
                if (!section.isEmpty() && !section.equals(label) && !section.equals(module.name))
                    trail += " / " + section;
                Module control = new ControlResult(module.id, i, partIndex++, label, trail);
                builder.entry(control).field(label, 3, label).field(module.name + " " + label, 2, label)
                        .field(trail + " " + label, 1, label);
            }
        }
    }

    private InspectorPage pageForCurrent() {
        if (page != null) {
            return InspectorPage.cachedForSettings(page);
        }
        return InspectorPage.cachedForFeature(features.get(selected));
    }

    Sidebar forFeature(FeatureMetadata feature) {
        page = destinations.get(feature.id);
        selected = feature.id.startsWith("particle.") ? "particles" : feature.id;
        if (!features.containsKey(selected)) selected = "zoom";
        InspectorPage content = page == null
                ? InspectorPage.cachedForFeature(feature)
                : InspectorPage.cachedForSettings(page);
        return new Sidebar(content);
    }

    Sidebar profileSidebar() { return new Sidebar(null); }

    Screen settings(String name) {
        page = pages.stream().filter(p -> name.equals(p.label())).findFirst().orElseThrow();
        return detail();
    }

    static Screen sharing(Screen profiles) {
        return profileTool(profiles, "Profiles");
    }

    static Screen profileTool(Screen profiles, String section) {
        var menu = new SplitMenu(profiles);
        menu.page = menu.destinations.get("settings_page.profile_sharing");
        var screen = menu.detail();
        screen.revealMatch(null, section);
        return screen;
    }

    Screen settings(int index) {
        page = pages.get(index);
        return detail();
    }

    FeatureDetailScreen detail() {
        return new FeatureDetailScreen(parent, new Sidebar(pageForCurrent()));
    }

    private static void show(Screen screen) {
        NativeUi.setScreen(Minecraft.getInstance(), screen);
    }

    private static final class Row {
        final String label;
        final String glyph;
        final Module module;
        final boolean hasToggle;
        private final Supplier<SemanticActionControl> openFactory;
        private final Supplier<SemanticActionControl> toggleFactory;
        SemanticActionControl open;
        SemanticActionControl toggle;
        private ToggleSwitch slider;

        Row(String label, String glyph, Module module,
            Supplier<SemanticActionControl> openFactory,
            Supplier<SemanticActionControl> toggleFactory) {
            this.label = label;
            this.glyph = glyph;
            this.module = module;
            this.hasToggle = toggleFactory != null;
            this.openFactory = openFactory;
            this.toggleFactory = toggleFactory;
        }

        void ensureControls(Consumer<AbstractWidget> register) {
            if (open == null && openFactory != null) {
                open = openFactory.get();
                if (register != null) register.accept(open);
            }
            if (toggle == null && toggleFactory != null) {
                toggle = toggleFactory.get();
                if (register != null) register.accept(toggle);
            }
        }

        ToggleSwitch slider() {
            if (slider == null && module != null && hasToggle) {
                Module m = module;
                slider = new ToggleSwitch(m::isEnabled, m::setEnabled).capsule();
            }
            return slider;
        }

        void available(boolean value) {
            if (open != null) open.setAvailable(value);
            if (toggle != null) toggle.setAvailable(value);
        }
    }

    final class Sidebar {
        InspectorPage content;
        /** Only the first pane opens the window, even when navigating between different screen classes. */
        final boolean opensWindow;
        private FeatureDetailScreen hostScreen;
        private final List<Row> rows = new ArrayList<>();
        private final List<SemanticActionControl> tabs = new ArrayList<>();
        private final Map<String, Row> byId = new HashMap<>();
        private final Map<Row, Component> captions = new java.util.IdentityHashMap<>();
        private SemanticActionControl order, hud, mainSwitch, clear, categories, enabled;
        private boolean refreshFilter;
        private Consumer<AbstractWidget> registerRow;
        private String mode;
        final SearchSuggestions suggestions = new SearchSuggestions();
        private boolean filteredList;
        private boolean pageList() { return content.settings; }
        boolean isArranging() { return arranging || search == null; }

        void openFilter(String filter) { SplitMenu.this.filter(filter); }

        void rememberScroll(double offset) { offsets.put(content.meta.id, offset); }
        double savedScroll() { return offsets.getOrDefault(content.meta.id, 0.0); }
        private int held = -1, original = -1;
        private long lastStep;
        private final boolean profiles;
        private int tabIndex() { return profiles ? 2 : content.settings ? 1 : 0; }

        void arrange() {
            arranging = !arranging;
            first = 0;
            query = "";
            page = null;
            if (!features.containsKey(selected)) selected = "zoom";
            show(detail());
        }

        void initProfiles(SplitLayout bounds, Font font, Consumer<AbstractWidget> register) {
            init(null, bounds, font, register);
        }
        private ToggleSwitch mainTrack;
        private EditBox search;
        private SplitLayout layout;
        private int x, y, width, top, count, viewportHeight;
        private Font font;
        private final SmoothScroll scroll = new SmoothScroll(20).boundedMotion();
        private SplitLayout.Sidebar list;
        private int offset, visibleStart, visibleEnd;
        private final Map<Row, List<Component>> fitted = new java.util.IdentityHashMap<>();
        private long fitMetricsKey = Long.MIN_VALUE;
        private Component auroraTitle;
        private Component arrangeHint1, arrangeHint2, escClearHint;
        private final Component[] compactTabs = new Component[TABS.length];
        private final int[] tabWidths = new int[TABS.length];

        private void refreshStaticLabels() {
            auroraTitle = AuroraFontRenderer.role("Aurora", AuroraFontRenderer.Role.TITLE);
            arrangeHint1 = AuroraFontRenderer.caption("Drag to reorder");
            arrangeHint2 = AuroraFontRenderer.caption("Ctrl + Up / Down");
            escClearHint = AuroraFontRenderer.caption("Filter → All features");
        }

        /** Refreshes the sidebar list in place after switching between Features and Settings tabs. */
        void refreshListForTab(Consumer<AbstractWidget> register) {
            suggestions.close();
            first = 0;
            scroll.set(0);
            filter(register, true);
        }

        void swapContent(InspectorPage next, Consumer<AbstractWidget> add, Consumer<AbstractWidget> remove) {
            if (page != null) lastPage = page;
            this.content = next;
            if (mainSwitch != null) {
                remove.accept(mainSwitch);
                mainSwitch = null;
                mainTrack = null;
            }
            if (!next.settings) {
                var feature = next.meta;
                if (!feature.noSettingsToggle) {
                    mainSwitch = action("Toggle " + feature.displayName, () -> feature.isEnabled() ? COMP_ENABLED : COMP_DISABLED, () -> {
                        feature.setEnabled(!feature.isEnabled());
                        refreshFilter = filteredList;
                        AuroraConfig.save();
                    });
                    mainSwitch.setTabOrderGroup(1900);
                    mainSwitch.setAvailable(true);
                    add.accept(mainSwitch);
                    mainTrack = new ToggleSwitch(feature::isEnabled, feature::setEnabled).capsule();
                }
            }
        }

        private FeatureDetailScreen navigateInPlaceOrDetail() {
            InspectorPage next = pageForCurrent();
            if (hostScreen != null && !profiles && !arranging && content != null
                    && content.settings == next.settings
                    && NativeUi.screen(Minecraft.getInstance()) == hostScreen) {
                hostScreen.switchPage(next);
                hostScreen.navigatedInPlace();
                return hostScreen;
            }
            return detail();
        }

        private void measureTabs() {
            int tabStripW = Math.max(width + 4, 135);
            long mk = AuroraFontRenderer.metricsKey();
            var key = new TabMetricsKey(tabStripW, mk);
            TabMetrics cached = TAB_METRICS_CACHE.get(key);
            if (cached == null) {
                if (TAB_METRICS_CACHE.size() > 32) TAB_METRICS_CACHE.clear();
                Component[] comps = new Component[TABS.length];
                int[] widths = new int[TABS.length];
                boolean small = false;
                for (int i = 0; i < tabs.size(); i++) {
                    widths[i] = font.width(TABS[i]);
                    small |= widths[i] > tabs.get(i).getWidth() - 17;
                }
                for (int i = 0; i < tabs.size(); i++) {
                    comps[i] = small ? AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeRole(font,
                            TABS[i], tabs.get(i).getWidth() - 5, AuroraFontRenderer.Role.CAPTION)) : null;
                    if (small) widths[i] = font.width(comps[i]);
                }
                cached = new TabMetrics(comps, widths);
                TAB_METRICS_CACHE.put(key, cached);
            }
            System.arraycopy(cached.compactTabs, 0, compactTabs, 0, TABS.length);
            System.arraycopy(cached.tabWidths, 0, tabWidths, 0, TABS.length);
        }

        private record RowMetrics(int iconCenter, int iconSize, int labelInset, int switchInset) {}
        private static final RowMetrics COMPACT = new RowMetrics(16, 16, 29, 0);
        private static final RowMetrics REGULAR = new RowMetrics(19, 18, 34, 16);
        private RowMetrics metrics;

        private String contextFor(Row row) {
            if (pageList() && row.open.getHeight() < 33) return null;
            return pageList() ? settingsPageContext(row.label) : null;
        }

        // Keep short names in the body font. Measure longer ones once per font and layout.
        private void drawName(GuiGraphicsExtractor g, Row row, int color, int top, int height) {
            int left = x + metrics.labelInset;
            List<Component> lines = fitted.get(row);
            if (lines == null) {
                int room = Math.max(1, row.open.getWidth() - metrics.labelInset - (arranging ? 28 : 6));
                String detail = contextFor(row);
                String name = row.label;
                long mk = AuroraFontRenderer.metricsKey();
                var key = new RowFitKey(name, detail, room, mk);
                RowFit cached = ROW_FIT_CACHE.get(key);
                if (cached == null) {
                    if (ROW_FIT_CACHE.size() > 512) ROW_FIT_CACHE.clear();
                    Component cap = null;
                    List<Component> fittedLines;
                    if (detail != null) {
                        cap = AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, detail, room));
                        fittedLines = List.of(literal(AuroraFontRenderer.ellipsize(font, name, room, 0)));
                    } else fittedLines = font.width(name) <= room ? List.of()
                            : WordWrap.lines(name, room, 2, text -> AuroraFontRenderer.captionWidth(font, text))
                                    .stream().map(AuroraFontRenderer::caption).toList();
                    cached = new RowFit(fittedLines, cap);
                    ROW_FIT_CACHE.put(key, cached);
                }
                lines = cached.lines;
                if (cached.caption != null) captions.put(row, cached.caption);
                fitted.put(row, lines);
            }
            Component caption = captions.get(row);
            if (caption != null) {
                int pitch = Math.min(height / (lines.size() + 1), AuroraFontRenderer.captionPitch(font) + 1);
                int band = height - lines.size() * pitch;
                int ty = AuroraFontRenderer.captionTextY(font, top, band);
                for (int i = 0; i < lines.size(); i++)
                    g.text(font, lines.get(i), left, pageList() ? AuroraFontRenderer.textY(font, top, band) : ty + i * pitch, color, false);
                g.text(font, caption, left, ty + lines.size() * pitch, color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
            } else if (lines.isEmpty()) {
                g.text(font, row.label, left, AuroraFontRenderer.textY(font, top, height), color, false);
            } else {
                int pitch = Math.min(height / 2, AuroraFontRenderer.captionPitch(font));
                int ty = AuroraFontRenderer.captionTextY(font, top, height - (lines.size() - 1) * pitch);
                for (int i = 0; i < lines.size(); i++)
                    g.text(font, lines.get(i), left, ty + i * pitch, color, false);
            }
        }

        Sidebar(InspectorPage content) {
            opensWindow = !opened;
            opened = true;
            if (page != null) lastPage = page;
            this.content = content;
            profiles = content == null;
        }

        private SemanticActionControl action(String label, Supplier<Component> state, Runnable run) {
            return new SemanticActionControl(SemanticAction.button(literal(label), SUPPLIER_EMPTY,
                    state, ALWAYS_TRUE, run), MinecraftSemanticFeedback.INSTANCE,
                    null, SemanticActionControl.PointerRouting.WIDGET);
        }

        void init(FeatureDetailScreen host, SplitLayout bounds, Font font, Consumer<AbstractWidget> register) {
            suggestions.close();
            hostScreen = host;
            layout = bounds;
            registerRow = register;
            this.font = font;
            scroll.resetClock();
            fitted.clear();
            captions.clear();
            x = bounds.frame().x() + 12;
            y = bounds.frame().y();
            width = bounds.sidebar() - 24;
            metrics = width >= 160 ? REGULAR : COMPACT;
            top = y + (profiles ? 78 : arranging ? 126 : 96);
            viewportHeight = bounds.sidebarHeight(top);
            endDrag();
            rows.clear();
            tabs.clear();
            byId.clear();
            order = action(arranging ? "Finish arranging" : "Arrange features", SUPPLIER_EMPTY, this::arrange);
            order.setTabOrderGroup(100);
            order.setAvailable(true);
            order.setBounds(x + width - 20, y + 9, 22, 22);
            register.accept(order);
            hud = action(Minecraft.getInstance().level == null ? "Join a world first" : "HUD Editor",
                    SUPPLIER_EMPTY, () -> { if (Minecraft.getInstance().level != null) show(new HudEditorScreen()); });
            hud.setTabOrderGroup(101);
            hud.setBounds(x + width - 44, y + 9, 22, 22);
            hud.setAvailable(true);
            register.accept(hud);
            for (int i = 0; i < TABS.length; i++) {
                int tab = i;
                var control = action(TABS[i], () -> tab == tabIndex() ? COMP_SELECTED : COMP_EMPTY, () -> {
                    if (tab == tabIndex()) {
                        if (search != null && !query.isEmpty()) search.setValue("");
                        return;
                    }
                    if (!query.isEmpty()) {
                        if (search != null) search.setValue("");
                        else query = "";
                        selectedHit = null;
                        first = 0;
                    }
                    boolean wasArranging = arranging;
                    arranging = false;
                    if (tab == 2) {
                        keptDetail = wasArranging ? null : host;
                        show(new ProfileManagerScreen(host, profileSidebar()));
                    } else {
                        page = tab == 0 ? null : lastPage;
                        focusSearch = tab == 0 && AuroraConfig.get().searchInstant;
                        if (hostScreen != null && !profiles && search != null
                                && NativeUi.screen(Minecraft.getInstance()) == hostScreen) {
                            hostScreen.switchTab(pageForCurrent(), focusSearch);
                            focusSearch = false;
                        } else if (profiles && keptDetail != null && !keptDetail.isClosing()) {
                            keptDetail.prepareReturn(pageForCurrent(), focusSearch);
                            focusSearch = false;
                            show(keptDetail);
                        } else {
                            show(detail());
                        }
                    }
                });
                control.setTabOrderGroup(200 + i);
                control.setAvailable(true);
                // Center the strip over the entire pane. Give edge tabs room for their longer names.
                int tabWidth = Math.max(width + 4, 135);
                int left = i * tabWidth / TABS.length;
                control.setBounds(x + (width - tabWidth) / 2 + left, y + 36, (i + 1) * tabWidth / TABS.length - left, 24);
                tabs.add(control);
                register.accept(control);
            }
            fitMetricsKey = AuroraFontRenderer.metricsKey();
            refreshStaticLabels();
            measureTabs();
            if (profiles) return;
            if (!content.settings) {
                var feature = content.meta;
                if (!feature.noSettingsToggle) {
                    mainSwitch = action("Toggle " + feature.displayName, () -> feature.isEnabled() ? COMP_ENABLED : COMP_DISABLED, () -> {
                        feature.setEnabled(!feature.isEnabled());
                        refreshFilter = filteredList;
                        AuroraConfig.save();
                    });
                    mainSwitch.setTabOrderGroup(1900);
                    mainSwitch.setAvailable(true);
                    register.accept(mainSwitch);
                    mainTrack = new ToggleSwitch(feature::isEnabled, feature::setEnabled).capsule();
                }
                if (arranging) {
                    search = null;
                    categories = action("Show categories after arranging", () -> AuroraConfig.get().moduleCategories ? COMP_ON : COMP_OFF, () -> {
                        AuroraConfig.get().moduleCategories = !AuroraConfig.get().moduleCategories;
                        AuroraConfig.save();
                    });
                    categories.setTabOrderGroup(301);
                    categories.setAvailable(true);
                    categories.setBounds(x, y + 95, width / 2, 22);
                    register.accept(categories);
                    clear = action("Reset order only", () -> COMP_RESET_ORDER_HINT, () -> {
                        ModuleManager.getInstance().resetOrder();
                        first = 0;
                        filter(registerRow);
                    });
                    clear.setTabOrderGroup(302);
                    clear.setAvailable(true);
                    clear.setBounds(x + width / 2, y + 95, width - width / 2, 22);
                    register.accept(clear);
                    filter(register);
                    return;
                }
            }
            search = new EditBox(font, x, y + 67, width, 22, Component.literal("Search features and settings"));
            search.setMaxLength(64);
            search.setBordered(false);
            search.setHint(Component.literal("Search all"));
            if (!query.isEmpty()) search.setWidth(width - 25);
            search.setValue(query);
            search.setResponder(text -> {
                if (!content.settings) for (int i = 1; i < FILTERS.size(); i++) {
                    String token = FILTERS.get(i);
                    if (text.equals(token) || text.startsWith(token + " ")) {
                        selectScope(token);
                        search.setValue(text.substring(token.length()).stripLeading());
                        return;
                    }
                }
                query = text;
                selectedHit = null;
                updateSearchButtons();
                suggest();
            });
            search.setTabOrderGroup(300);
            register.accept(search);
            clear = action("Clear search", () -> COMP_ESCAPE, () -> {
                search.setValue("");
                host.setFocused(search);
            });
            clear.setTabOrderGroup(301);
            clear.setBounds(x + width - 22, y + 67, 22, 22);
            register.accept(clear);
            categories = action("Feature categories", () -> allCollapsed() ? COMP_EXPAND_ALL : COMP_COLLAPSE_ALL, () -> {
                if (allCollapsed()) collapsed.clear();
                else for (var group : GROUPS) collapsed.add(group.label);
                first = 0;
                filter(register);
                if (!allCollapsed()) revealSelection();
            });
            categories.setTabOrderGroup(303);
            categories.setBounds(x + width - 22, y + 67, 22, 22);
            register.accept(categories);
            enabled = action("Filter features", () -> literal(SCOPES.get(FILTERS.indexOf(scope))), () -> {
                List<SearchSuggestions.Choice> choices = new ArrayList<>();
                for (int i = 0; i < FILTERS.size(); i++) {
                    String token = FILTERS.get(i);
                    choices.add(new SearchSuggestions.Choice(SCOPES.get(i), "", token,
                            IconCatalog.glyph(scope.equals(token) ? "check" : "filter_alt"), () -> selectScope(token)));
                }
                suggestions.show(enabled, layout, font, choices);
            });
            enabled.setTabOrderGroup(302);
            register.accept(enabled);
            filter(register, true);
            if (!query.isBlank() && selectedHit != null) {
                host.setFocused(search);
                suggest();
                suggestions.restore(returnIndex, returnOffset);
            }
            if (focusSearch) host.setFocused(search);
            else focusInstantSearch(host);
            focusSearch = false;
        }

        /** With Instant Search on, typing right after opening a feature searches. */
        void focusInstantSearch(FeatureDetailScreen host) {
            if (search != null && instantSearch(content, query, AuroraConfig.get().searchInstant)) host.setFocused(search);
        }

        private void selectScope(String token) {
            selectedHit = null;
            if (token.equals("@recent") || token.equals("@modified")) hostScreen.recordEdits();
            scope = token;
            first = 0;
            filter(registerRow);
            hostScreen.setFocused(search);
        }

        private int returnIndex;
        private double returnOffset;

        private void suggest() {
            suggestions.close();
            if (SearchMatcher.normalize(query).isEmpty()) return;
            List<SearchSuggestions.Choice> choices = new ArrayList<>();
            for (var result : results()) {
                var m = result.value();
                String id = m.id;
                String name = m.name, trail = "", kind, icon;
                if (m instanceof ControlResult hit) {
                    name = result.via() == null ? m.name : result.via();
                    var owner = features.get(hit.ownerId);
                    if (owner == null && destinations.containsKey(hit.ownerId))
                        owner = destinations.get(hit.ownerId).entries().stream()
                                .filter(f -> f.id.equals(hit.ownerId)).findFirst().orElse(null);
                    trail = (features.containsKey(hit.ownerId) ? FeatureGroup.of(hit.ownerId).label + " / " : "") + hit.description;
                    var row = owner == null ? null : owner.settings.get(hit.row);
                    kind = row instanceof com.aurora.client.screen.setting.KeybindSetting ? "Key"
                            : row instanceof com.aurora.client.screen.setting.ButtonSetting ? "Open" : "Setting";
                    icon = features.containsKey(hit.ownerId) ? FeatureIcons.get(hit.ownerId) : IconCatalog.glyph("settings");
                } else if (id.startsWith("manager/") || id.startsWith("profile/") || id.startsWith("waypoint/")) {
                    kind = id.startsWith("manager/") ? "Open" : id.startsWith("profile/") ? "Profile" : "Waypoint";
                    icon = IconCatalog.glyph(id.startsWith("waypoint/") ? "location_on" : "folder_open");
                    int split = name.indexOf(" / ");
                    if (split >= 0 && id.startsWith("waypoint/")) {
                        trail = name.substring(split + 3);
                        name = name.substring(0, split);
                    }
                } else if (id.startsWith("page/") || destinations.containsKey(id)) {
                    kind = "Settings";
                    icon = IconCatalog.glyph("settings");
                    if (destinations.containsKey(id)) trail = destinations.get(id).label();
                } else {
                    kind = m.isEnabled() ? "On" : "Off";
                    icon = FeatureIcons.get(id);
                    trail = FeatureGroup.of(id).label;
                    if (result.via() != null) trail += " / " + result.via();
                }
                choices.add(new SearchSuggestions.Choice(name, trail, kind, icon, () -> {
                    returnIndex = suggestions.selection();
                    returnOffset = suggestions.offset();
                    selectedHit = id;
                    inspect(m, result.via(), true);
                }));
            }
            suggestions.show(search, layout, font, choices);
        }

        private void refreshHint() {
            String hint = filteredList ? SCOPES.get(FILTERS.indexOf(mode)) : "Search all   Ctrl+K";
            int room = search.getWidth() - 32;
            if (font.width(hint) > room) hint = font.width("Search all") <= room ? "Search all" : "Search";
            search.setHint(Component.literal(hint));
        }

        private boolean allCollapsed() { return collapsed.size() == GROUPS.size(); }

        private void revealSelection() {
            if (pageList() || selectedHit != null && !query.isEmpty()) return;
            int index = rows.indexOf(byId.get(selected));
            if (index >= 0 && (index < first || index >= visibleEnd)) {
                first = Math.max(0, index - count / 2);
                position();
            }
        }

        private void addPages(Consumer<AbstractWidget> register) {
            for (int i = 0; i < pages.size(); i++) {
                var p = pages.get(i);
                String glyph = PAGE_ICONS[i];
                rows.add(byId.computeIfAbsent("pageRow/" + p.label(), key -> new Row(
                        p.label(), IconCatalog.glyph(glyph), null,
                        () -> action(p.label(), () -> p == page ? COMP_SELECTED : COMP_EMPTY, () -> {
                            if (p != page) {
                                page = p;
                                var target = navigateInPlaceOrDetail();
                                if (target != hostScreen) show(target);
                            }
                        }), null)));
            }
        }

        private void updateSearchButtons() {
            if (search != null) {
                clear.setAvailable(!query.isEmpty());
                categories.setAvailable(!filteredList && query.isEmpty() && !content.settings && AuroraConfig.get().moduleCategories);
                enabled.setAvailable(!content.settings);
                int room = width - (categories.isAvailable() || clear.isAvailable() ? 25 : 0);
                enabled.setBounds(x + room - 22, y + 67, 22, 22);
                if (enabled.isAvailable()) room -= 24;
                if (search.getWidth() != room) {
                    search.setWidth(room);
                    if (!query.isEmpty()) search.moveCursorToEnd(false);
                }
                refreshHint();
            }
        }

        private long filteredRevision;

        private void filter(Consumer<AbstractWidget> register) {
            filter(register, false);
        }

        private void filter(Consumer<AbstractWidget> register, boolean reveal) {
            var active = AuroraConfig.get();
            filteredRevision = active.checkpointRevision(active.activeProfile);
            for (Row row : rows) row.available(false);
            rows.clear();
            visibleStart = visibleEnd = 0;
            endDrag();
            mode = arranging || content.settings ? "" : scope;
            filteredList = !mode.isEmpty();
            if (pageList()) count = pages.size();
            else {
                boolean headingsOnly = !arranging && !filteredList && AuroraConfig.get().moduleCategories && allCollapsed();
                count = SplitLayout.sidebarRows(viewportHeight, headingsOnly ? GROUPS.size() : 0);
            }
            updateSearchButtons();
            if (pageList()) {
                addPages(register);
            } else if (filteredList) {
                var cfg = AuroraConfig.get();
                var modules = ModuleManager.getInstance().getModules();
                if (mode.equals("@recent")) {
                    var indexed = new HashMap<String, Module>();
                    for (var module : modules) indexed.put(module.id, module);
                    for (String id : cfg.recentFeatureIds) {
                        var module = indexed.remove(id);
                        if (module != null) add(module, register);
                    }
                } else {
                    for (var module : modules) {
                        var meta = features.get(module.id);
                        if (mode.equals(ENABLED) ? module.isEnabled() : meta != null && meta.modified())
                            add(module, register);
                    }
                }
            } else {
                var manager = ModuleManager.getInstance();
                var ordered = manager.getModules();
                if (arranging || !AuroraConfig.get().moduleCategories) {
                    for (Module m : ordered) add(m, register);
                } else {
                    List<Module>[] byGroup = groupedModules(ordered);
                    for (int gi = 0; gi < GROUPS.size(); gi++) {
                        var group = GROUPS.get(gi);
                        String name = group.label;
                        rows.add(byId.computeIfAbsent("group/" + name, key -> new Row(
                                name, "", null,
                                () -> action(name, () -> collapsed.contains(name) ? COMP_COLLAPSED : COMP_EXPANDED, () -> {
                                    boolean opening = !collapsed.add(name);
                                    if (opening) collapsed.remove(name);
                                    filter(register);
                                    if (opening) {
                                        first = rows.indexOf(byId.get(key));
                                        position();
                                    }
                                }), null)));
                        if (collapsed.contains(name)) continue;
                        for (Module m : byGroup[gi]) {
                            add(m, register);
                        }
                    }
                }
            }
            int pitch = ROW;
            int span = rows.size() < count ? Math.min(viewportHeight, count * pitch) : viewportHeight;
            list = new SplitLayout.Sidebar(rows.size(), count, span);
            if (reveal && !pageList() && (selectedHit == null || query.isEmpty())) {
                int index = rows.indexOf(byId.get(selected));
                if (index >= 0 && (index < first || index >= first + count)) {
                    first = Math.max(0, index - count / 2);
                }
            }
            position();
        }

        private void add(Module m, Consumer<AbstractWidget> register) {
            rows.add(byId.computeIfAbsent(m.id, id -> {
                Supplier<SemanticActionControl> openFactory = () -> action(m.name,
                        () -> id.equals(selected) ? COMP_SELECTED : COMP_EMPTY,
                        () -> { if (!arranging) inspect(m); });
                if (arranging || destinations.containsKey(id))
                    return new Row(m.name, arranging ? FeatureIcons.get(id) : IconCatalog.glyph("settings"), m, openFactory, null);
                Runnable change = m::toggle;
                Supplier<SemanticActionControl> toggleFactory = () -> action("Toggle " + m.name,
                        () -> m.isEnabled() ? COMP_ENABLED : COMP_DISABLED,
                        () -> {
                            change.run();
                            refreshFilter = filteredList;
                        });
                return new Row(m.name, FeatureIcons.get(id), m, openFactory, toggleFactory);
            }));
        }

        private void inspect(Module module) {
            inspect(module, null, false);
        }

        private void inspect(Module module, String match, boolean fromSearch) {
            String id = module.id;
            Screen origin = NativeUi.screen(Minecraft.getInstance());
            if (id.startsWith("manager/")) {
                if (id.startsWith("manager/pulsar/")) {
                    show(dev.phenomena.gui.screens.PhenomenaScreen.destination(origin, id.substring("manager/pulsar/".length())));
                    return;
                }
                show(switch (id.substring(8)) {
                    case "packs" -> ResourcePackManagerScreen.open(origin);
                    case "browse" -> new ResourcePackBrowserScreen(origin);
                    case "waypoints" -> new WaypointManagerScreen(origin);
                    case "screenshots" -> new ScreenshotManagerScreen(origin);
                    case "profiles" -> new ProfileManagerScreen(origin);
                    case "memory" -> new com.aurora.client.memory.MemoryLibraryScreen(origin);
                    default -> throw new IllegalArgumentException(id);
                });
                return;
            }
            if (id.startsWith("waypoint/")) {
                var feature = WaypointFeature.get();
                if (feature == null || !java.util.Objects.equals(placesScope, WaypointFeature.scopeKey())) return;
                String key = id.substring(9);
                for (var point : feature.currentWorldWaypoints()) {
                    if (point != null && key.equals(point.id)) {
                        show(new WaypointEditScreen(origin, point, false));
                        break;
                    }
                }
                return;
            }
            if (id.startsWith("profile/")) {
                show(new ProfileOptionsScreen(NativeUi.screen(Minecraft.getInstance()), id.substring(8)));
                return;
            }
            String target = module instanceof ControlResult hit ? hit.ownerId : id;
            if ("pulsar".equals(target)) {
                var dashboard = new dev.phenomena.gui.screens.PhenomenaScreen(origin);
                show(dashboard.showSetting(match));
                return;
            }
            if (!fromSearch) {
                page = destinations.get(target);
                if (page == null) {
                    selected = target;
                    collapsed.remove(FeatureGroup.of(target).label);
                }
                var screen = navigateInPlaceOrDetail();
                if (screen != hostScreen) show(screen);
                return;
            }
            // A jump gets its own parent so Back can restore the entire search session.
            var child = new SplitMenu(origin);
            child.scope = scope;
            if (id.startsWith("page/")) {
                show(child.settings(id.substring(5)));
                return;
            }
            var destination = destinations.get(target);
            var feature = destination == null ? features.get(target) : destination.entries().stream()
                    .filter(entry -> entry.id.equals(target)).findFirst().orElseThrow();
            if (feature == null) return;
            var screen = new FeatureDetailScreen(origin, child.forFeature(feature));
            if (module instanceof ControlResult hit) screen.reveal(feature.settings.get(hit.row));
            else if ("server_list".equals(target)) screen.revealMatch("Drag to reorder servers", "Multiplayer lists");
            else if ("settings_page.menu_scale".equals(target) && match == null) screen.reveal(feature.settings.getFirst());
            else screen.revealMatch(match, destination == null ? null : feature.displayName);
            show(screen);
            if ("particles".equals(target) && "Totem of Undying".equals(match)) {
                var list = (com.aurora.client.screen.setting.ParticleConfigSetting) feature.settings.getFirst();
                list.showTotem();
                screen.reveal(list);
            }
        }

        private int start() { return pageList() ? 0 : first; }

        private boolean opensGroup(int index) {
            if (pageList() || index < 0 || index + 1 >= rows.size()) return false;
            var row = rows.get(index);
            return row.module == null && rows.get(index + 1).module != null && !collapsed.contains(row.label);
        }

        // Direct navigation and list changes cancel any outstanding wheel motion.
        private void position() {
            if (!pageList()) first = Math.clamp(first, 0, Math.max(0, rows.size() - count));
            scroll.set(list.edge(start()));
            placeRows();
        }

        private int rowTop(int index) { return top + list.edge(index) - offset; }

        private void placeRows() {
            offset = (int) scroll.current();
            int begin = list.rowAt(offset);
            int end = Math.min(rows.size(), list.rowAt(offset + viewportHeight - 1) + 1);
            for (int i = visibleStart; i < visibleEnd; i++)
                if (i < begin || i >= end) rows.get(i).available(false);
            visibleStart = begin;
            visibleEnd = end;
            if (!pageList()) first = begin;
            for (int i = begin; i < end; i++) {
                Row row = rows.get(i);
                row.ensureControls(registerRow);
                // Keep deterministic Tab traversal order regardless of lazy row materialization order.
                if (row.open != null) row.open.setTabOrderGroup(1000 + i * 2);
                if (row.toggle != null) row.toggle.setTabOrderGroup(1000 + i * 2 + 1);
                // Only the painted portion can receive input, including during a glide.
                int ry = Math.max(top, rowTop(i));
                int h = Math.min(top + viewportHeight, rowTop(i + 1)) - ry;
                row.available(true);
                int toggleWidth = row.toggle == null ? 0 : 36 + metrics.switchInset;
                row.open.setBounds(x, ry, width - toggleWidth, h);
                if (row.toggle != null) row.toggle.setBounds(x + width - toggleWidth, ry, toggleWidth, h);
            }
        }

        boolean navigate(FeatureDetailScreen host, net.minecraft.client.input.KeyEvent event) {
            int key = event.key();
            if (suggestions.key(key)) return true;
            if ((key == InputConstants.KEY_F || key == InputConstants.KEY_K) && event.hasControlDownWithQuirk()
                    && !com.aurora.client.screen.setting.FeatureSetting.hasActiveCapture()) {
                if (search == null) {
                    arranging = false;
                    page = null;
                    focusSearch = true;
                    if (!features.containsKey(selected)) selected = "zoom";
                    show(detail());
                } else {
                    com.aurora.client.screen.setting.FeatureSetting.clearFocus();
                    host.setFocused(search);
                    search.moveCursorToEnd(false);
                    search.setHighlightPos(0);
                    suggest();
                }
                return true;
            }
            if (key == InputConstants.KEY_ESCAPE && !query.isEmpty() && search != null) {
                search.setValue("");
                host.setFocused(search);
                return true;
            }
            if (arranging && key == InputConstants.KEY_ESCAPE) {
                if (held >= 0) {
                    move(held, original);
                    held = original = -1;
                } else arrange();
                return true;
            }
            var current = host.getFocused();
            if (search != null && current == search) {
                if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                    if (!query.isBlank()) { suggest(); return true; }
                    for (var row : rows) if (row.module != null) {
                        inspect(row.module);
                        break;
                    }
                    return true;
                }
            }
            if (current == search && key == InputConstants.KEY_DOWN && !query.isBlank()) {
                suggest();
                return true;
            }
            int step = switch (key) {
                case InputConstants.KEY_DOWN -> 1;
                case InputConstants.KEY_UP -> -1;
                case InputConstants.KEY_PAGEDOWN -> count;
                case InputConstants.KEY_PAGEUP -> -count;
                default -> 0;
            };
            if (step == 0 || rows.isEmpty() || current == null) return false;
            int index = -1;
            if (current != search) {
                for (int i = 0; i < rows.size(); i++) {
                    if (rows.get(i).open == current || rows.get(i).toggle == current) { index = i; break; }
                }
                if (index == -1) return false;
            }
            if (search != null && index == 0 && step == -1) {
                host.setFocused(search);
                return true;
            }
            int next = Math.clamp(index + step, 0, rows.size() - 1);
            if (index == next || index < 0 && step < 0) return false;
            if (arranging && (event.hasControlDownWithQuirk() || event.hasShiftDown())) move(index, next);
            int reveal = count > 1 && opensGroup(next) ? next + 1 : next;
            if (!pageList()) first = Math.clamp(first, Math.max(0, reveal - count + 1), next);
            position();
            var target = rows.get(next);
            boolean toggle = index >= 0 && rows.get(index).toggle == current && target.toggle != null;
            host.setFocused(toggle ? target.toggle : target.open);
            return true;
        }

        boolean pageDown(double mx, double my) {
            if (pageList() || offset >= list.maxScroll()
                    || !overPageArrow(x + width / 2, top + viewportHeight, mx, my)) return false;
            scroll.wheel(-1, list.edge(Math.max(1, count - 1)), list.maxScroll());
            return true;
        }

        private void move(int from, int to) {
            if (from == to) return;
            if (held < 0) ModuleManager.getInstance().move(from, to, true);
            for (int i = visibleStart; i < visibleEnd; i++) rows.get(i).available(false);
            rows.add(to, rows.remove(from));
            placeRows();
        }

        boolean beginDrag(double mx, double my) {
            if (arranging && mx >= x && mx < x + width) {
                for (int i = start(); i < visibleEnd; i++) {
                    if (rows.get(i).open.isMouseOver(mx, my)) {
                        scroll.set(offset);
                        held = original = i;
                        return true;
                    }
                }
            }
            if (rows.size() <= count || mx < x + width || mx >= layout.detail().x()
                    || my < top || my >= top + viewportHeight) return false;
            double height = scroll.thumbHeight(viewportHeight, list.maxScroll(), 14);
            double grab = my - scroll.thumbY(top, viewportHeight, list.maxScroll(), 14);
            scroll.beginThumbDrag(grab >= 0 && grab < height ? grab : height / 2);
            return drag(my);
        }

        boolean drag(double my) {
            if (held >= 0) {
                long now = System.nanoTime();
                if ((my < top || my >= top + viewportHeight) && now - lastStep > 100_000_000L) {
                    first += my < top ? -1 : 1;
                    lastStep = now;
                    position();
                }
                int to = start();
                while (to + 1 < visibleEnd && my >= rows.get(to + 1).open.getY()) to++;
                move(held, to);
                held = to;
                return true;
            }
            if (!scroll.isDragging()) return false;
            scroll.dragThumb(my, top, viewportHeight, list.maxScroll(), 14, true);
            placeRows();
            return true;
        }

        void endDrag() {
            if (held >= 0 && held != original) ModuleManager.getInstance().move(original, held, true);
            scroll.endThumbDrag();
            held = original = -1;
        }

        boolean scroll(double mx, double dy) {
            if (mx < layout.frame().x() || mx >= layout.detail().x()) return false;
            if (!pageList() && dy != 0 && held < 0 && !scroll.isDragging())
                scroll.wheel(dy, list.step(), list.maxScroll());
            return true;
        }

        private void arrangeAction(GuiGraphicsExtractor g, SemanticActionControl control, String text, int mx, int my) {
            boolean hot = control.isFocused() || control.isMouseOver(mx, my);
            int ink = hot ? MaterialSurface.inspectorInk() : color(ThemeToken.ON_BACKGROUND);
            AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.caption(
                    AuroraFontRenderer.ellipsizeCaption(font, text, control.getWidth() - 4)),
                    control.getX() + control.getWidth() / 2f, AuroraFontRenderer.captionTextY(font, control.getY(), 22), ink);
            if (hot) TooltipPresenter.offer(control, control.getMessage().getString(), control.getX(),
                    control.getY(), control.getWidth(), 22);
        }

        void focusMaster() {
            if (mainSwitch != null) hostScreen.setFocused(mainSwitch);
        }

        void paintTitleSwitch(GuiGraphicsExtractor g, int left, int center, int mx, int my) {
            if (mainSwitch == null) return;
            mainSwitch.setBounds(left, center - 11, 32, 22);
            mainTrack.focusedVisual(mainSwitch.isFocused()).renderOverlay(g, left + 2, center - 7, 28, 14, mx, my);
        }

        boolean searching() { return search != null && search.isFocused(); }

        void glass(GuiGraphicsExtractor g) {
            if (search instanceof GlassEditBox box) box.aurora$renderGlassPass(g);
        }

        private int color(ThemeToken token) { return MaterialSurface.color(token); }

        private void icon(GuiGraphicsExtractor g, String name, SemanticActionControl button, int mx, int my) {
            if (!button.isAvailable()) return;
            MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph(name), button.getX() + 11, button.getY() + 11,
                    16, color(button == enabled && filteredList || button.isFocused() || button.isMouseOver(mx, my) ? ThemeToken.ACCENT : ThemeToken.ON_BACKGROUND_SECONDARY));
            if (button.isFocused()) TooltipPresenter.offerFocused(button, button.getMessage().getString(),
                    button.getX(), button.getY(), 22, 22);
            if (button.isMouseOver(mx, my)) TooltipPresenter.offer(button,
                    button == categories ? (allCollapsed() ? "Expand all categories" : "Collapse all categories")
                            : button.getMessage().getString(),
                    button.getX(), button.getY(), 22, 22);
        }

        void paint(GuiGraphicsExtractor g, int mx, int my, float delta) {
            long metricsKey = AuroraFontRenderer.metricsKey();
            if (fitMetricsKey != metricsKey || auroraTitle == null) {
                fitMetricsKey = metricsKey;
                fitted.clear();
                captions.clear();
                refreshStaticLabels();
                measureTabs();
                if (search != null) refreshHint();
            }
            if (filteredList && mode.equals("@modified")) {
                var cfg = AuroraConfig.get();
                refreshFilter |= filteredRevision != cfg.checkpointRevision(cfg.activeProfile);
            }
            if (refreshFilter) {
                refreshFilter = false;
                if (filteredList) filter(registerRow);
            }
            int fg = color(ThemeToken.ON_BACKGROUND), muted = color(ThemeToken.ON_BACKGROUND_SECONDARY);
            int accent = MaterialSurface.inspectorInk();
            int edge = layout.detail().x();
            g.fill(edge - 1, y + 7, edge, y + layout.frame().height() - 7, color(ThemeToken.MATERIAL_BORDER_STRONG));
            AuroraBrand.draw(g, x + 2, y + 8, 24);
            g.text(font, auroraTitle, x + 30,
                    AuroraFontRenderer.roleTextY(font, y + 8, 24, AuroraFontRenderer.Role.TITLE), fg, false);
            icon(g, arranging ? "check" : "reorder", order, mx, my);
            icon(g, "edit", hud, mx, my);
            // All three labels use the same type size. Preserve a gutter even at Largest.
            for (int i = 0; i < tabs.size(); i++) {
                var tab = tabs.get(i);
                int cx = tab.getX() + tab.getWidth() / 2;
                boolean active = i == tabIndex();
                int ink = active || tab.isFocused() || tab.isMouseOver(mx, my) ? accent : muted;
                int half = tabWidths[i] / 2;
                if (compactTabs[i] != null) {
                    var text = compactTabs[i];
                    AuroraFontRenderer.drawCentered(g, font, text, cx, AuroraFontRenderer.captionTextY(font, y + 36, 24), ink);
                } else {
                    AuroraFontRenderer.drawCentered(g, font, TABS[i], cx, AuroraFontRenderer.textY(font, y + 36, 24), ink);
                }
                if (active) g.fill(cx - half, y + 58, cx + half, y + 60, accent);
            }
            if (profiles) return;
            if (arranging) {
                g.text(font, arrangeHint1, x + 6, y + 69, accent, false);
                g.text(font, arrangeHint2, x + 6, y + 82, muted, false);
                arrangeAction(g, categories, AuroraConfig.get().moduleCategories ? "✓ Groups" : "Groups", mx, my);
                arrangeAction(g, clear, "Reset order", mx, my);
            }
            if (search != null) {
                NativeGui.render(search, g, mx, my, delta);
                icon(g, "close", clear, mx, my);
                icon(g, "filter_alt", enabled, mx, my);
                if (filteredList) g.fill(enabled.getX() + 6, enabled.getBottom() - 2,
                        enabled.getX() + 16, enabled.getBottom(), accent);
                icon(g, allCollapsed() ? "unfold_more" : "unfold_less", categories, mx, my);
            }
            if (rows.isEmpty()) {
                g.text(font, mode.equals(ENABLED) ? "None enabled" : mode.equals("@recent") ? "No recent changes" : "No changes", x + 6, top + 6, fg, false);
                g.text(font, escClearHint, x + 6, top + 22, muted, false);
            }
            scroll.reducedMotion(AuroraConfig.get().reducedMotion).advance(list.maxScroll());
            if (offset != (int) scroll.current()) placeRows();
            MenuScaleContext.enableScissor(g, x, top, x + width, top + viewportHeight);
            boolean divide = false;
            String selectedGroupLabel = pageList() ? "" : FeatureGroup.of(selected).label;
            int dividerColor = color(ThemeToken.MATERIAL_BORDER);
            long headingMetricsKey = AuroraFontRenderer.metricsKey();
            for (int i = visibleStart; i < visibleEnd; i++) {
                Row row = rows.get(i);
                int ry = rowTop(i), h = rowTop(i + 1) - ry;
                boolean focused = row.open.isFocused() || row.open.isMouseOver(mx, my);
                if (!pageList() && row.module == null) {
                    divide = false;
                    int headingY = ry + (i > 0 && opensGroup(i) ? 4 : 0);
                    boolean currentGroup = selectedGroupLabel.equals(row.label);
                    int tint = focused || currentGroup ? accent : muted;
                    var heading = fitted.computeIfAbsent(row, key -> {
                        var hKey = new HeadingFitKey(key.label, width - 36, headingMetricsKey);
                        var cached = HEADING_FIT_CACHE.get(hKey);
                        if (cached == null) {
                            if (HEADING_FIT_CACHE.size() > 64) HEADING_FIT_CACHE.clear();
                            cached = List.of(AuroraFontRenderer.role(
                                    AuroraFontRenderer.ellipsizeRole(font, key.label, width - 36, AuroraFontRenderer.Role.HEADING),
                                    AuroraFontRenderer.Role.HEADING));
                            HEADING_FIT_CACHE.put(hKey, cached);
                        }
                        return cached;
                    }).getFirst();
                    g.text(font, heading, x + 6,
                            AuroraFontRenderer.roleTextY(font, headingY, h, AuroraFontRenderer.Role.HEADING), tint, false);
                    String icon = collapsed.contains(row.label) ? "expand_more" : "expand_less";
                    MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph(icon), x + width - 20 - metrics.switchInset, headingY + h / 2, 16, tint);
                    continue;
                }
                boolean active = arranging ? i == held : pageList() ? pages.get(i) == page
                        : selected.equals(row.module.id);
                boolean plain = row.toggle != null && !active && !row.open.isFocused();
                if (divide && plain)
                    g.fill(x + metrics.labelInset, ry, x + width - metrics.switchInset - 6, ry + 1, dividerColor);
                divide = plain;
                if (active || row.open.isFocused())
                    MaterialSurface.cached(g, x, ry + 1, width, h - 2, 8,
                            active ? MaterialSurface.inspectorSelection() : 0,
                            row.open.isFocused() ? accent : MaterialSurface.inspectorSelectionBorder(), 0, false);
                if (active) MaterialSurface.cached(g, x + 3, ry + 7, 2, h - 14, 1, accent, 0, 0, false);
                float centerY = ry + h / 2f;
                MaterialIconRenderer.drawIcon(g, font, row.glyph, x + metrics.iconCenter, centerY, metrics.iconSize,
                        active || focused ? accent : muted);
                drawName(g, row, active || focused ? accent : fg, ry, h);
                if (arranging) MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph("drag_indicator"),
                        x + width - 14, centerY, 16, active ? accent : muted);
                if (row.toggle != null) {
                    row.slider().focusedVisual(row.toggle.isFocused()).renderOverlay(g, row.toggle.getX() + 2, centerY - 7, 28, 14, mx, my);
                }
                if (filteredList && row.open.isMouseOver(mx, my))
                    TooltipPresenter.offer(row, row.module.name, x, ry, row.open.getWidth(), h);
                if (!arranging && row.open.isFocused() && row.module != null)
                    TooltipPresenter.offerFocused(row, row.module.hoverText(), x, ry, row.open.getWidth(), h);
            }
            if (list.maxScroll() > 0) {
                int surface = color(ThemeToken.WINDOW_FILL);
                ScrollFade.drawTop(g, x, width, top, 8, offset, surface);
                ScrollFade.drawBottom(g, x, width, top + viewportHeight, 8, list.maxScroll() - offset, surface);
            }
            g.disableScissor();
            if (list.maxScroll() > 0) {
                if (offset < list.maxScroll())
                    pageArrow(g, font, x + width / 2, top + viewportHeight, mx, my);
                ScrollbarChrome.track(g, edge - 7, top, viewportHeight, ThemeToken.ON_BACKGROUND);
                var thumb = ScrollbarChrome.thumb(scroll, top, viewportHeight, list.maxScroll(), 14, MenuScaleContext.activeScale());
                ScrollbarChrome.draw(g, edge - 7, thumb, scroll.isDragging(), ThemeToken.ON_BACKGROUND);
            }
        }
    }
}
