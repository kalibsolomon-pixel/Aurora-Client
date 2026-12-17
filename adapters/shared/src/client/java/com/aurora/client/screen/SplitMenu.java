package com.aurora.client.screen;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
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
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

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
    private static final Identifier MARK = Identifier.fromNamespaceAndPath("aurora", "textures/ui/aurora_mark.png");
    private static final String[] TABS = {"Features", "Settings", "Profiles"};
    private static final String[] PAGE_ICONS = {"tune", "palette", "map", "speed", "extension"};
    private final Map<String, FeatureMetadata> features = new HashMap<>();
    private final List<SettingsPages.Page> pages = FeatureRegistry.settingsPages();
    private final Map<String, SettingsPages.Page> destinations = new HashMap<>();
    private final SearchIndex<Module> index;
    private final Set<String> collapsed = new HashSet<>();
    private String query = "";
    private String selected;
    private int first;
    private SettingsPages.Page page;
    private boolean opened;

    static boolean overPageArrow(int center, int bottom, double mx, double my) {
        return Math.abs(mx - center) <= 16 && my >= bottom
                && my < bottom + SplitLayout.FOOTER;
    }

    static void pageArrow(GuiGraphicsExtractor g, Font font, int center, int bottom, int mx, int my) {
        int ink = overPageArrow(center, bottom, mx, my) ? MaterialSurface.inspectorInk()
                : MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph("expand_more"), center, bottom + 7, 16, ink);
    }

    static Screen open() {
        var space = MenuScaleContext.resolveCurrent();
        if (!SplitLayout.fits(space.auroraWidth(), space.auroraHeight())) return new AuroraScreen();
        var menu = new SplitMenu();
        return menu.detail();
    }

    private SplitMenu() {
        for (var feature : FeatureRegistry.modules()) features.put(feature.id, feature);
        var modules = ModuleManager.getInstance().getModules();
        var builder = SearchIndex.<Module>builder();
        for (var module : modules) AuroraScreen.addSearchEntry(builder, module, features.get(module.id));
        for (var p : pages) for (var entry : p.entries()) {
            destinations.put(entry.id, p);
            AuroraScreen.addSearchEntry(builder, new Module(entry.id, entry.displayName, entry.description), entry);
        }
        index = builder.build();
        selected = features.containsKey("zoom") ? "zoom" : modules.getFirst().id;
    }

    private FeatureDetailScreen detail() {
        var content = page == null ? new InspectorPage(features.get(selected)) : new InspectorPage(page);
        var screen = new FeatureDetailScreen(content.meta, new Sidebar(content), !opened);
        opened = true;
        return screen;
    }

    private static void show(Screen screen) {
        NativeUi.setScreen(Minecraft.getInstance(), screen);
    }

    // Keep the custom card order flat. Without one, group by use and include new modules in More.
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
        private final List<Row> rows = new ArrayList<>();
        private final List<SemanticActionControl> tabs = new ArrayList<>();
        private final Map<String, Row> byId = new HashMap<>();
        private final Map<String, String> via = new HashMap<>();
        private SemanticActionControl grid, hud, mainSwitch;
        private ToggleSwitch mainTrack;
        private EditBox search;
        private SplitLayout layout;
        private int x, y, width, top, count, viewportHeight;
        private Font font;
        private double thumbOffset = -1;
        private final Map<String, List<Component>> fitted = new HashMap<>();
        private int fitStyle;
        private final Component[] compactTabs = new Component[TABS.length];

        private void measureTabs() {
            boolean small = false;
            for (int i = 0; i < tabs.size(); i++)
                small |= font.width(TABS[i]) > tabs.get(i).getWidth() - 17;
            for (int i = 0; i < tabs.size(); i++) {
                compactTabs[i] = small ? AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeRole(font,
                        TABS[i], tabs.get(i).getWidth() - 5, AuroraFontRenderer.Role.CAPTION)) : null;
            }
        }

        // Keep short names in the body font. Measure longer ones once per font and layout.
        private void drawName(GuiGraphicsExtractor g, Row row, int color) {
            int left = x + 25, top = row.open.getY(), height = row.open.getHeight();
            List<Component> lines = fitted.get(row.label);
            if (lines == null) {
                int room = row.open.getWidth() - 27;
                lines = font.width(row.label) <= room ? List.of()
                        : WordWrap.lines(row.label, room, 2, text -> AuroraFontRenderer.captionWidth(font, text))
                                .stream().map(AuroraFontRenderer::caption).toList();
                fitted.put(row.label, lines);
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

        Sidebar(InspectorPage content) { this.content = content; }

        private SemanticActionControl action(String label, Supplier<String> state, Runnable run) {
            return new SemanticActionControl(SemanticAction.button(Component.literal(label), Component::empty,
                    () -> Component.literal(state.get()), () -> true, run), MinecraftSemanticFeedback.INSTANCE,
                    null, SemanticActionControl.PointerRouting.WIDGET);
        }

        private static final int TAB_HEIGHT = 22;

        // Keep the list stationary when extra credit or health lines change the detail header.
        void alignHeader(int bodyTop) {
            int bottom = Math.clamp(bodyTop - layout.groupGap(), y + 53, y + 58);
            for (var tab : tabs) tab.setBounds(tab.getX(), bottom - TAB_HEIGHT, tab.getWidth(), TAB_HEIGHT);
            if (search != null) search.setY(bottom + layout.groupGap());
        }

        void init(FeatureDetailScreen host, SplitLayout bounds, Font font, Consumer<AbstractWidget> register) {
            layout = bounds;
            this.font = font;
            thumbOffset = -1;
            fitted.clear();
            x = bounds.frame().x() + 12;
            y = bounds.frame().y();
            width = bounds.sidebar() - 24;
            top = y + (content.settings ? 66 : 100);
            viewportHeight = bounds.sidebarHeight(top);
            count = SplitLayout.sidebarRows(viewportHeight);
            rows.clear();
            tabs.clear();
            byId.clear();
            grid = action("Feature grid and list", () -> "", () -> show(new AuroraScreen()));
            grid.setAvailable(true);
            grid.setBounds(x + width - 20, y + 9, 22, 22);
            register.accept(grid);
            hud = action("HUD Editor", () -> "", () -> show(new HudEditorScreen()));
            hud.setBounds(x + width - 44, y + 9, 22, 22);
            hud.setAvailable(Minecraft.getInstance().level != null);
            register.accept(hud);
            for (int i = 0; i < TABS.length; i++) {
                int tab = i;
                var control = action(TABS[i], () -> tab == (content.settings ? 1 : 0) ? "Selected" : "", () -> {
                    if (tab == 2) show(new ProfileManagerScreen(host));
                    else if (content.settings != (tab == 1)) {
                        page = tab == 0 ? null : pages.get(1);
                        show(detail());
                    }
                });
                control.setAvailable(true);
                // Center the strip over the entire pane. Give edge tabs room for their longer names.
                int tabWidth = width + 4;
                int left = i * tabWidth / TABS.length;
                control.setBounds(x - 1 + left, y + 32, (i + 1) * tabWidth / TABS.length - left, TAB_HEIGHT);
                tabs.add(control);
                register.accept(control);
            }
            measureTabs();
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
                mainSwitch = action("Toggle " + feature.displayName, () -> feature.isEnabled() ? "Enabled" : "Disabled", () -> {
                    feature.setEnabled(!feature.isEnabled());
                    AuroraConfig.save();
                });
                mainSwitch.setAvailable(true);
                register.accept(mainSwitch);
                mainTrack = new ToggleSwitch(feature::isEnabled, feature::setEnabled).capsule();
                search = new EditBox(font, x, y + 67, width, 21, Component.literal("Search features and settings"));
                search.setHint(Component.literal("Search features"));
                search.setMaxLength(64);
                search.setBordered(false);
                search.setValue(query);
                search.setResponder(text -> { query = text; first = 0; filter(register); });
                register.accept(search);
                filter(register);
                if (AuroraConfig.get().searchInstant) host.setFocused(search);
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
                if (manager.hasCustomOrder()) {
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
                for (var hit : index.search(query, SearchMatcher.configuredTolerance())) {
                    add(hit.value(), register);
                    if (hit.via() != null) via.put(hit.value().id, hit.via());
                }
            }
            position();
        }

        private void add(Module m, Consumer<AbstractWidget> register) {
            rows.add(byId.computeIfAbsent(m.id, id -> {
                var open = action(m.name, () -> selected.equals(id) ? "Selected" : "", () -> inspect(m));
                register.accept(open);
                if (destinations.containsKey(id))
                    return new Row(m.name, IconCatalog.glyph("settings"), m, open, null, null);
                var toggle = action("Toggle " + m.name, () -> m.isEnabled() ? "Enabled" : "Disabled", m::toggle);
                register.accept(toggle);
                return new Row(m.name, FeatureIcons.get(id), m, open, toggle,
                        new ToggleSwitch(m::isEnabled, m::setEnabled).capsule());
            }));
        }

        private void inspect(Module module) {
            String id = module.id;
            if ("pulsar".equals(id)) {
                show(FeatureDetailScreen.destination(NativeUi.screen(Minecraft.getInstance()), features.get(id)));
                return;
            }
            page = destinations.get(id);
            if (page == null) selected = id;
            var screen = detail();
            screen.revealMatch(via.get(id), page == null ? null : module.name);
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

        boolean navigate(FeatureDetailScreen host, int key) {
            if (content.settings) return false;
            var current = host.getFocused();
            if (current == search) {
                if (key == InputConstants.KEY_ESCAPE && !query.isEmpty()) {
                    search.setValue("");
                    return true;
                }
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
            if (index == 0 && step == -1) {
                host.setFocused(search);
                return true;
            }
            int next = Math.clamp(index + step, 0, rows.size() - 1);
            if (index == next || index < 0 && step < 0) return false;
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

        boolean beginDrag(double mx, double my) {
            if (rows.size() <= count || mx < x + width || mx >= layout.detail().x()
                    || my < top || my >= top + viewportHeight) return false;
            double offset = my - thumbY();
            thumbOffset = offset >= 0 && offset < thumbHeight() ? offset : thumbHeight() / 2.0;
            return drag(my);
        }

        boolean drag(double my) {
            if (thumbOffset < 0) return false;
            double progress = (my - top - thumbOffset) / (viewportHeight - thumbHeight());
            first = (int) Math.round(Math.clamp(progress, 0, 1) * (rows.size() - count));
            position();
            return true;
        }

        void endDrag() { thumbOffset = -1; }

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
            g.blit(RenderPipelines.GUI_TEXTURED, MARK, x + 2, y + 8, 0, 0, 24, 24, 256, 256, 256, 256, -1);
            g.text(font, AuroraFontRenderer.role("Aurora", AuroraFontRenderer.Role.TITLE), x + 30,
                    AuroraFontRenderer.roleTextY(font, y + 8, 24, AuroraFontRenderer.Role.TITLE), fg, false);
            icon(g, "grid_view", grid, mx, my);
            icon(g, "edit", hud, mx, my);
            // All three labels use the same type size. Preserve a gutter even at Largest.
            for (int i = 0; i < tabs.size(); i++) {
                var tab = tabs.get(i);
                int cx = tab.getX() + tab.getWidth() / 2;
                boolean active = i == (content.settings ? 1 : 0);
                int ink = active || tab.isFocused() || tab.isMouseOver(mx, my) ? accent : muted;
                int half;
                if (compactTabs[i] != null) {
                    var text = compactTabs[i];
                    AuroraFontRenderer.drawCentered(g, font, text, cx, AuroraFontRenderer.captionTextY(font, tab.getY(), TAB_HEIGHT), ink);
                    half = font.width(text) / 2;
                } else {
                    AuroraFontRenderer.drawCentered(g, font, TABS[i], cx, AuroraFontRenderer.textY(font, tab.getY(), TAB_HEIGHT), ink);
                    half = font.width(TABS[i]) / 2;
                }
                if (active) g.fill(cx - half, tab.getBottom() - 2, cx + half, tab.getBottom(), accent);
            }
            if (search != null) search.extractRenderState(g, mx, my, delta);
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
                boolean active = content.settings ? pages.get(i) == page : selected.equals(row.module.id);
                if (active || row.open.isFocused())
                    MaterialSurface.cached(g, x, ry + 1, width, h - 2, 8,
                            active ? MaterialSurface.inspectorSelection() : 0,
                            row.open.isFocused() ? accent : MaterialSurface.inspectorSelectionBorder(), 0, false);
                if (active) MaterialSurface.cached(g, x + 3, ry + 7, 2, h - 14, 1, accent, 0, 0, false);
                MaterialIconRenderer.drawIcon(g, font, row.glyph, x + 14, ry + h / 2, 13,
                        active || focused ? accent : muted);
                drawName(g, row, active || focused ? accent : muted);
                if (row.toggle != null) {
                    row.slider.focusedVisual(row.toggle.isFocused()).renderOverlay(g, x + width - 34, ry + (h - 14) / 2, 28, 14, mx, my);
                }
                if (row.open.isMouseOver(mx, my) && row.module != null)
                    TooltipPresenter.offer(row, row.module.hoverText(), x, ry, row.open.getWidth(), h);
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
