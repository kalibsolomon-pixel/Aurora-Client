package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.module.Module;
import com.aurora.client.module.ModuleManager;
import com.mojang.blaze3d.platform.InputConstants;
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
    private static final String[] TABS = {"Features", "Settings", "Profiles"};
    private static final String[] PAGE_ICONS = {"tune", "palette", "map", "speed", "extension"};
    private final Map<String, FeatureMetadata> features = new HashMap<>();
    private final List<SettingsPages.Page> pages = List.copyOf(FeatureRegistry.settingsPages());
    private final Map<String, SettingsPages.Page> destinations = new HashMap<>();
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
    private String selected;
    private int first;
    private SettingsPages.Page page;
    private boolean opened;
    private boolean arranging;
    private boolean focusSearch;
    private final Screen parent;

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
        for (var feature : FeatureRegistry.modules()) features.put(feature.id, feature);
        for (var p : pages) for (var entry : p.entries()) destinations.put(entry.id, p);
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
        for (var module : modules) addSearchEntry(builder, module, features.get(module.id));
        for (var p : pages) for (var entry : p.entries()) {
            addSearchEntry(builder, new Module(entry.id, entry.displayName, entry.description), entry);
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

    private List<SearchIndex.Hit<Module>> results() {
        int tolerance = SearchMatcher.configuredTolerance();
        var general = searchIndex().search(query, tolerance);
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

    private static void addSearchEntry(SearchIndex.Builder<Module> builder, Module module, FeatureMetadata feature) {
        List<String> labels = new ArrayList<>();
        if (feature != null) for (var row : feature.settings) {
            for (var part : row.rowParts()) labels.add(part.label);
        }
        builder.feature(module, module.name, module.description, List.of());
        int index = 0;
        for (String label : new java.util.LinkedHashSet<>(labels)) {
            if (label == null || label.isBlank() || label.equals(module.name)) continue;
            Module control = new Module("control/" + module.id + "/" + index++, label + " / " + module.name, module.name);
            builder.entry(control).field(label, 3, label).field(module.name + " " + label, 2, label);
        }
    }

    Sidebar forFeature(FeatureMetadata feature) {
        page = destinations.get(feature.id);
        selected = feature.id.startsWith("particle.") ? "particles" : feature.id;
        if (!features.containsKey(selected)) selected = "zoom";
        return new Sidebar(page == null ? new InspectorPage(feature) : new InspectorPage(page));
    }

    Sidebar profileSidebar() { return new Sidebar(null); }

    Screen settings(int index) {
        page = pages.get(index);
        return detail();
    }

    FeatureDetailScreen detail() {
        var content = page == null ? new InspectorPage(features.get(selected)) : new InspectorPage(page);
        return new FeatureDetailScreen(parent, new Sidebar(content));
    }

    private static void show(Screen screen) {
        NativeUi.setScreen(Minecraft.getInstance(), screen);
    }

    // Group by use when requested. New modules appear in More.
    private static String group(String id) {
        return switch (id) {
            case "zoom", "crosshair", "full_bright", "free_look", "block_overlay", "no_fog" -> "Visuals";
            case "pack_tweaks", "glint_color", "hit_color", "hitbox", "particles", "item_scale",
                    "item_physics", "held_item_seams", "animations" -> "Rendering";
            case "keystrokes", "armor_hud", "minimap", "cps", "inventory_hud", "scoreboard", "vanilla_hud",
                    "ping", "tab_ping", "totem_pop", "info_module", "player_health", "saturation_bar",
                    "potion_hud", "reach_display", "alerts" -> "HUD";
            default -> "More";
        };
    }

    private record Row(String label, String glyph, Module module, SemanticActionControl open,
                       SemanticActionControl toggle, ToggleSwitch slider) {
        void available(boolean value) {
            open.setAvailable(value);
            if (toggle != null) toggle.setAvailable(value);
        }
    }

    final class Sidebar {
        final InspectorPage content;
        /** Only the first pane opens the window, even when navigating between different screen classes. */
        final boolean opensWindow;
        private final List<Row> rows = new ArrayList<>();
        private final List<SemanticActionControl> tabs = new ArrayList<>();
        private final Map<String, Row> byId = new HashMap<>();
        private final Map<String, String> via = new HashMap<>();
        private SemanticActionControl order, hud, mainSwitch;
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
        private double thumbOffset = -1;
        private final Map<Row, List<Component>> fitted = new java.util.IdentityHashMap<>();
        private int fitStyle;
        private final Component[] compactTabs = new Component[TABS.length];
        private final int[] tabWidths = new int[TABS.length];

        private void measureTabs() {
            boolean small = false;
            for (int i = 0; i < tabs.size(); i++) {
                tabWidths[i] = font.width(TABS[i]);
                small |= tabWidths[i] > tabs.get(i).getWidth() - 17;
            }
            for (int i = 0; i < tabs.size(); i++) {
                compactTabs[i] = small ? AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeRole(font,
                        TABS[i], tabs.get(i).getWidth() - 5, AuroraFontRenderer.Role.CAPTION)) : null;
                if (small) tabWidths[i] = font.width(compactTabs[i]);
            }
        }

        // Keep short names in the body font. Measure longer ones once per font and layout.
        private void drawName(GuiGraphicsExtractor g, Row row, int color) {
            int left = x + 25, top = row.open.getY(), height = row.open.getHeight();
            List<Component> lines = fitted.get(row);
            if (lines == null) {
                int room = Math.max(1, row.open.getWidth() - (arranging ? 50 : 31));
                lines = font.width(row.label) <= room ? List.of()
                        : WordWrap.lines(row.label, room, 2, text -> AuroraFontRenderer.captionWidth(font, text))
                                .stream().map(AuroraFontRenderer::caption).toList();
                fitted.put(row, lines);
            }
            if (lines.isEmpty()) {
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
            this.content = content;
            profiles = content == null;
        }

        private SemanticActionControl action(String label, Supplier<String> state, Runnable run) {
            return new SemanticActionControl(SemanticAction.button(Component.literal(label), Component::empty,
                    () -> Component.literal(state.get()), () -> true, run), MinecraftSemanticFeedback.INSTANCE,
                    null, SemanticActionControl.PointerRouting.WIDGET);
        }

        void init(FeatureDetailScreen host, SplitLayout bounds, Font font, Consumer<AbstractWidget> register) {
            layout = bounds;
            this.font = font;
            thumbOffset = -1;
            fitted.clear();
            x = bounds.frame().x() + 12;
            y = bounds.frame().y();
            width = bounds.sidebar() - 24;
            top = y + (profiles || content.settings ? 78 : 100);
            viewportHeight = bounds.sidebarHeight(top);
            count = SplitLayout.sidebarRows(viewportHeight);
            endDrag();
            rows.clear();
            tabs.clear();
            byId.clear();
            order = action(arranging ? "Finish arranging" : "Arrange features", () -> "", this::arrange);
            order.setAvailable(true);
            order.setBounds(x + width - 20, y + 9, 22, 22);
            register.accept(order);
            hud = action("HUD Editor", () -> "", () -> show(new HudEditorScreen()));
            hud.setBounds(x + width - 44, y + 9, 22, 22);
            hud.setAvailable(Minecraft.getInstance().level != null);
            register.accept(hud);
            for (int i = 0; i < TABS.length; i++) {
                int tab = i;
                var control = action(TABS[i], () -> tab == tabIndex() ? "Selected" : "", () -> {
                    if (tab == tabIndex()) return;
                    arranging = false;
                    if (tab == 2) show(new ProfileManagerScreen(host, profileSidebar()));
                    else {
                        page = tab == 0 ? null : pages.get(1);
                        focusSearch = tab == 0 && AuroraConfig.get().searchInstant;
                        show(detail());
                    }
                });
                control.setAvailable(true);
                // Center the strip over the entire pane. Give edge tabs room for their longer names.
                int tabWidth = width + 4;
                int left = i * tabWidth / TABS.length;
                control.setBounds(x - 1 + left, y + 36, (i + 1) * tabWidth / TABS.length - left, 24);
                tabs.add(control);
                register.accept(control);
            }
            fitStyle = AuroraFontRenderer.styleKey();
            measureTabs();
            if (profiles) return;
            if (content.settings) {
                for (int i = 0; i < pages.size(); i++) {
                    var p = pages.get(i);
                    var open = action(p.label(), () -> p == page ? "Selected" : "", () -> {
                        if (p != page) { page = p; show(detail()); }
                    });
                    rows.add(new Row(p.label(), IconCatalog.glyph(PAGE_ICONS[i]), null, open, null, null));
                    register.accept(open);
                }
            } else {
                var feature = content.meta;
                if (!feature.noSettingsToggle) {
                    mainSwitch = action("Toggle " + feature.displayName, () -> feature.isEnabled() ? "Enabled" : "Disabled", () -> {
                        feature.setEnabled(!feature.isEnabled());
                        AuroraConfig.save();
                    });
                    mainSwitch.setAvailable(true);
                    register.accept(mainSwitch);
                    mainTrack = new ToggleSwitch(feature::isEnabled, feature::setEnabled).capsule();
                }
                if (arranging) {
                    filter(register);
                    return;
                }
                search = new EditBox(font, x, y + 67, width, 21, Component.literal("Search features and settings"));
                search.setHint(Component.literal("Search all   Ctrl+K"));
                search.setMaxLength(64);
                search.setBordered(false);
                search.setValue(query);
                search.setResponder(text -> { query = text; first = 0; filter(register); });
                register.accept(search);
                filter(register);
                // A shortcut or a resize can put the current feature beyond the visible page.
                if (query.isEmpty()) {
                    int index = rows.indexOf(byId.get(selected));
                    if (index >= 0 && (index < first || index >= visibleEnd())) {
                        first = Math.max(0, index - count / 2);
                    }
                }
                // Direct entry into the item editor routes typing to its pinned field via resumeSearch.
                // Ctrl+F, a live sidebar query and an explicit return to Features still win.
                boolean localSearch = "item_scale".equals(content.meta.id) && query.isEmpty();
                if (focusSearch || (AuroraConfig.get().searchInstant && !localSearch)) host.setFocused(search);
                focusSearch = false;
            }
            position();
        }

        private void filter(Consumer<AbstractWidget> register) {
            for (Row row : rows) row.available(false);
            rows.clear();
            endDrag();
            via.clear();
            if (SearchMatcher.normalize(query).isEmpty()) {
                var manager = ModuleManager.getInstance();
                var ordered = manager.getModules();
                if (arranging || !AuroraConfig.get().moduleCategories) {
                    for (Module m : ordered) add(m, register);
                } else {
                    for (String name : List.of("Visuals", "HUD", "Rendering", "More")) {
                        rows.add(byId.computeIfAbsent("group/" + name, key -> {
                            var open = action(name, () -> collapsed.contains(name) ? "Collapsed" : "Expanded", () -> {
                                if (!collapsed.add(name)) collapsed.remove(name);
                                filter(register);
                            });
                            register.accept(open);
                            return new Row(name, "", null, open, null, null);
                        }));
                        if (collapsed.contains(name)) continue;
                        for (Module m : ordered) {
                            if (group(m.id).equals(name)) add(m, register);
                        }
                    }
                }
            } else {
                for (var hit : results()) {
                    add(hit.value(), register);
                    if (hit.via() != null) via.put(hit.value().id, hit.via());
                }
            }
            position();
        }

        private void add(Module m, Consumer<AbstractWidget> register) {
            rows.add(byId.computeIfAbsent(m.id, id -> {
                var open = action(m.name, () -> selected.equals(id) ? "Selected" : "", () -> { if (!arranging) inspect(m); });
                register.accept(open);
                if (id.startsWith("manager/") || id.startsWith("waypoint/"))
                    return new Row(m.name, IconCatalog.glyph(id.startsWith("waypoint/") ? "location_on" : "folder_open"),
                            m, open, null, null);
                if (id.startsWith("control/") || id.startsWith("profile/") || id.startsWith("page/"))
                    return new Row(m.name, IconCatalog.glyph(id.startsWith("profile/") ? "person" : "settings"), m, open, null, null);
                if (arranging || destinations.containsKey(id))
                    return new Row(m.name, arranging ? FeatureIcons.get(id) : IconCatalog.glyph("settings"), m, open, null, null);
                var toggle = action("Toggle " + m.name, () -> m.isEnabled() ? "Enabled" : "Disabled", m::toggle);
                register.accept(toggle);
                return new Row(m.name, FeatureIcons.get(id), m, open, toggle,
                        new ToggleSwitch(m::isEnabled, m::setEnabled).capsule());
            }));
        }

        private void inspect(Module module) {
            String id = module.id;
            Screen origin = NativeUi.screen(Minecraft.getInstance());
            if (id.startsWith("manager/")) {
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
            if (id.startsWith("page/")) {
                for (var p : pages) if (p.label().equals(id.substring(5))) {
                    page = p;
                    show(detail());
                    return;
                }
                return;
            }
            boolean control = id.startsWith("control/");
            String target = control ? id.substring(8, id.lastIndexOf('/')) : id;
            if ("pulsar".equals(target)) {
                var dashboard = new dev.phenomena.gui.screens.PhenomenaScreen(NativeUi.screen(Minecraft.getInstance()));
                show(dashboard.showSetting(via.get(id)));
                return;
            }
            page = destinations.get(target);
            if (page == null) selected = target;
            var screen = detail();
            screen.revealMatch(via.get(id), page == null ? null : control ? module.description : module.name);
            show(screen);
        }

        private int start() { return content.settings ? 0 : first; }

        private boolean opensGroup(int index) {
            if (content.settings || index < 0 || index + 1 >= rows.size()) return false;
            var row = rows.get(index);
            return row.module == null && rows.get(index + 1).module != null && !collapsed.contains(row.label);
        }

        private int visibleEnd() {
            int end = Math.min(rows.size(), start() + count);
            return count > 1 && opensGroup(end - 1) ? end - 1 : end;
        }

        private void position() {
            if (!content.settings) first = Math.clamp(first, 0, Math.max(0, rows.size() - count));
            int end = visibleEnd();
            // A short result list stays compact. A full page shares the available height,
            // including the slot saved for an expanded heading that moves to the next page.
            int slots = rows.size() < count ? count : end - start();
            int span = rows.size() < count ? Math.min(viewportHeight, slots * ROW) : viewportHeight;
            for (int i = 0; i < rows.size(); i++) {
                Row row = rows.get(i);
                int slot = i - start();
                row.available(slot >= 0 && i < end);
                int ry = top + SplitLayout.rowEdge(slot, slots, span);
                int h = top + SplitLayout.rowEdge(slot + 1, slots, span) - ry;
                row.open.setBounds(x, ry, width - (row.toggle == null ? 0 : 36), h);
                if (row.toggle != null) row.toggle.setBounds(x + width - 36, ry, 36, h);
            }
        }

        boolean navigate(FeatureDetailScreen host, net.minecraft.client.input.KeyEvent event) {
            int key = event.key();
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
            if (content.settings) return false;
            var current = host.getFocused();
            if (search != null && current == search) {
                if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                    for (var row : rows) if (row.module != null) {
                        inspect(row.module);
                        break;
                    }
                    return true;
                }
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
            first = Math.clamp(first, Math.max(0, reveal - count + 1), next);
            position();
            var target = rows.get(next);
            boolean toggle = index >= 0 && rows.get(index).toggle == current && target.toggle != null;
            host.setFocused(toggle ? target.toggle : target.open);
            return true;
        }

        private int thumbHeight() { return Math.max(14, viewportHeight * count / rows.size()); }

        private int thumbY() {
            return top + (viewportHeight - thumbHeight()) * start() / (rows.size() - count);
        }

        boolean pageDown(double mx, double my) {
            if (content.settings || visibleEnd() >= rows.size()
                    || !overPageArrow(x + width / 2, top + viewportHeight, mx, my)) return false;
            first = Math.max(first + 1, visibleEnd() - 1);
            position();
            return true;
        }

        private void move(int from, int to) {
            if (from == to) return;
            if (held < 0) ModuleManager.getInstance().move(from, to, true);
            rows.add(to, rows.remove(from));
            position();
        }

        boolean beginDrag(double mx, double my) {
            if (arranging && mx >= x && mx < x + width) {
                for (int i = start(); i < visibleEnd(); i++) {
                    if (rows.get(i).open.isMouseOver(mx, my)) {
                        held = original = i;
                        return true;
                    }
                }
            }
            if (rows.size() <= count || mx < x + width || mx >= layout.detail().x()
                    || my < top || my >= top + viewportHeight) return false;
            double offset = my - thumbY();
            thumbOffset = offset >= 0 && offset < thumbHeight() ? offset : thumbHeight() / 2.0;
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
                while (to + 1 < visibleEnd() && my >= rows.get(to + 1).open.getY()) to++;
                move(held, to);
                held = to;
                return true;
            }
            if (thumbOffset < 0) return false;
            double progress = (my - top - thumbOffset) / (viewportHeight - thumbHeight());
            first = (int) Math.round(Math.clamp(progress, 0, 1) * (rows.size() - count));
            position();
            return true;
        }

        void endDrag() {
            if (held >= 0 && held != original) ModuleManager.getInstance().move(original, held, true);
            thumbOffset = -1;
            held = original = -1;
        }

        boolean scroll(double mx, double dy) {
            if (mx < layout.frame().x() || mx >= layout.detail().x()) return false;
            if (!content.settings && dy != 0) {
                first -= (int) Math.copySign(Math.ceil(Math.abs(dy) * 2), dy);
                position();
            }
            return true;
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
                    13, color(button.isFocused() || button.isMouseOver(mx, my) ? ThemeToken.ACCENT : ThemeToken.ON_BACKGROUND_SECONDARY));
            if (button.isMouseOver(mx, my)) TooltipPresenter.offer(button, button.getMessage().getString(),
                    button.getX(), button.getY(), 22, 22);
        }

        void paint(GuiGraphicsExtractor g, int mx, int my, float delta) {
            int style = AuroraFontRenderer.styleKey();
            if (fitStyle != style) {
                fitStyle = style;
                fitted.clear();
                measureTabs();
            }
            int fg = color(ThemeToken.ON_BACKGROUND), muted = color(ThemeToken.ON_BACKGROUND_SECONDARY);
            int accent = MaterialSurface.inspectorInk();
            int edge = layout.detail().x();
            g.fill(edge - 1, y + 7, edge, y + layout.frame().height() - 7, color(ThemeToken.MATERIAL_BORDER_STRONG));
            AuroraBrand.draw(g, x + 2, y + 8, 24);
            g.text(font, AuroraFontRenderer.role("Aurora", AuroraFontRenderer.Role.TITLE), x + 30,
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
                g.text(font, AuroraFontRenderer.caption("Drag to reorder"), x + 6, y + 69, accent, false);
                g.text(font, AuroraFontRenderer.caption("Ctrl + Up / Down"), x + 6, y + 82, muted, false);
            }
            if (search != null) NativeGui.render(search, g, mx, my, delta);
            if (rows.isEmpty()) g.text(font, "No matches", x + 8, top + 6, muted, false);
            for (int i = start(), end = visibleEnd(); i < end; i++) {
                Row row = rows.get(i);
                int ry = row.open.getY(), h = row.open.getHeight();
                boolean focused = row.open.isFocused() || row.open.isMouseOver(mx, my);
                if (!content.settings && row.module == null) {
                    // Bind following headings to their first feature without changing row hit targets.
                    int headingY = ry + (i > start() && opensGroup(i) ? 4 : 0);
                    int tint = focused ? accent : color(ThemeToken.ON_BACKGROUND_SECONDARY);
                    g.text(font, AuroraFontRenderer.role(row.label, AuroraFontRenderer.Role.HEADING), x + 6,
                            AuroraFontRenderer.roleTextY(font, headingY, h, AuroraFontRenderer.Role.HEADING), tint, false);
                    String icon = collapsed.contains(row.label) ? "expand_more" : "expand_less";
                    MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph(icon), x + width - 20, headingY + h / 2, 12, tint);
                    continue;
                }
                boolean active = arranging ? i == held : content.settings ? pages.get(i) == page : selected.equals(row.module.id);
                if (active || row.open.isFocused())
                    MaterialSurface.cached(g, x, ry + 1, width, h - 2, 8,
                            active ? MaterialSurface.inspectorSelection() : 0,
                            row.open.isFocused() ? accent : MaterialSurface.inspectorSelectionBorder(), 0, false);
                if (active) MaterialSurface.cached(g, x + 3, ry + 7, 2, h - 14, 1, accent, 0, 0, false);
                float centerY = ry + h / 2f;
                MaterialIconRenderer.drawIcon(g, font, row.glyph, x + 14, centerY, 13,
                        active || focused ? accent : muted);
                drawName(g, row, active || focused ? accent : muted);
                if (arranging) MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph("drag_indicator"),
                        x + width - 14, centerY, 13, active ? accent : muted);
                if (row.toggle != null) {
                    row.slider.focusedVisual(row.toggle.isFocused()).renderOverlay(g, x + width - 34, centerY - 7, 28, 14, mx, my);
                }
                if (!arranging && row.open.isFocused() && row.module != null)
                    TooltipPresenter.offerFocused(row, row.module.hoverText(), x, ry, row.open.getWidth(), h);
            }
            if (rows.size() > count) {
                if (!content.settings && visibleEnd() < rows.size())
                    pageArrow(g, font, x + width / 2, top + viewportHeight, mx, my);
                ScrollbarChrome.track(g, edge - 7, top, viewportHeight, ThemeToken.ON_BACKGROUND);
                var thumb = ScrollbarChrome.thumb(top, viewportHeight, thumbHeight(),
                        (double) start() / (rows.size() - count), MenuScaleContext.activeScale());
                ScrollbarChrome.draw(g, edge - 7, thumb, thumbOffset >= 0, ThemeToken.ON_BACKGROUND);
            }
        }
    }
}
