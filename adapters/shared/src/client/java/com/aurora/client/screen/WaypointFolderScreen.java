package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import com.aurora.client.ui.component.ScrollbarChrome;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.util.SmoothScroll;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Folders use existing waypoint groups. The clipped result list mounts only visible rows. */
final class WaypointFolderScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private final Screen parent;
    private final Consumer<String> choose;
    private final boolean assigning;
    private final TreeMap<String, Integer> counts = new TreeMap<>();
    private List<String> matches;
    private EditBox search;
    private static final int PITCH = UiDensity.LIST_HEIGHT;
    private final SmoothScroll scroll = new SmoothScroll(20).boundedMotion();
    private final List<ButtonWidget> rows = new ArrayList<>();
    private int x, top, bottom, trackX, first = -1;
    private String create;

    WaypointFolderScreen(Screen parent, boolean assigning, Consumer<String> choose) {
        super(Component.literal("Folders"));
        this.parent = parent;
        this.assigning = assigning;
        this.choose = choose;
        var feature = WaypointFeature.get();
        if (feature != null) for (var w : feature.currentWorldWaypoints()) {
            if (!w.group.isEmpty()) counts.merge(w.group, 1, Integer::sum);
        }
        if (!assigning) for (String hidden : AuroraConfig.get().waypointHiddenGroups) {
            if (hidden != null && !hidden.isBlank()) counts.putIfAbsent(hidden, 0);
        }
        matches = List.copyOf(counts.keySet());
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override protected void init() {
        var frame = UiDensity.window(width, height);
        x = frame.x() + UiDensity.TITLE_X;
        int w = frame.width() - 2 * UiDensity.TITLE_X;
        int y = frame.y() + UiDensity.HEADER_TOP, h = UiDensity.HEADER_BUTTON_H;
        int footer = frame.y() + frame.height() - UiDensity.TITLE_X - h;
        if (search == null) {
            search = new EditBox(font, x, y, w, h, Component.literal("Search folders"));
            search.setHint(Component.literal("Search folders"));
            search.setMaxLength(128);
            search.setResponder(value -> {
                String needle = value.strip().toLowerCase(Locale.ROOT);
                matches = counts.keySet().stream().filter(name -> name.toLowerCase(Locale.ROOT).contains(needle)).toList();
                create = assigning && !needle.isEmpty() && matches.stream().noneMatch(name -> name.equalsIgnoreCase(value.strip()))
                        ? value.strip() : null;
                scroll.set(0);
                rebuildWidgets();
            });
        }
        search.setX(x + 72);
        search.setY(y);
        search.setWidth(w - 72);
        addRenderableWidget(search);
        setInitialFocus(search);

        y += h + 8;
        addRenderableWidget(ButtonWidget.semantic(x, y, w, h,
                Component.literal(assigning ? "No folder" : "All folders"),
                assigning ? "Remove the folder assignment." : "Clear the folder filter.", () -> select(""))
                .icon(IconCatalog.glyph("folder_open")));
        y += h + 4;
        top = y;
        bottom = footer - 6;
        trackX = x + w - 3;
        first = -1;
        rows.clear();
        layoutRows();
        addRenderableWidget(ButtonWidget.semantic(x + w - (w - 12) / 3, footer, (w - 12) / 3, h,
                Component.literal("Cancel"), "Return without choosing a folder.", this::onClose));
    }

    private int size() { return matches.size() + (create == null ? 0 : 1); }

    private int maxScroll() { return Math.max(0, size() * PITCH - (bottom - top)); }

    private ScrollbarChrome.Thumb thumb() {
        return ScrollbarChrome.thumb(scroll, top, bottom - top, maxScroll(), 24, MenuScaleContext.activeScale());
    }

    private void layoutRows() {
        int start = (int) scroll.current() / PITCH;
        if (first != start) {
            if (rows.contains(getFocused())) setFocused(null);
            for (var row : rows) removeWidget(row);
            rows.clear();
            first = start;
            int end = Math.min(size(), first + (bottom - top + PITCH - 1) / PITCH + 1);
            for (int i = first; i < end; i++) {
                boolean adding = create != null && i == 0;
                String name = adding ? create : matches.get(i - (create == null ? 0 : 1));
                boolean hidden = AuroraConfig.get().waypointHiddenGroups.contains(name);
                String label = adding ? "Create ‘" + name + "’"
                        : counts.get(name) + " here · " + (hidden ? "Hidden · " : "") + name;
                var row = ButtonWidget.semantic(x, top, trackX - x - 6, PITCH - 4,
                        Component.literal(label), name, () -> select(name))
                        .icon(IconCatalog.glyph(hidden ? "visibility_off" : adding ? "create_new_folder" : "folder"));
                rows.add(addWidget(row));
            }
        }
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            int y = top + (first + i) * PITCH - (int) scroll.current();
            row.setY(y);
            NativeGui.visible(row, y < bottom && y + row.getHeight() > top);
        }
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (my < top || my >= bottom || mx < x || mx > trackX + 6 || scroll.isDragging()) return false;
        if (rows.contains(getFocused())) setFocused(null);
        scroll.wheel(vertical, 30, maxScroll());
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && maxScroll() > 0
                && event.x() >= trackX - 3 && event.x() <= trackX + 6) {
            var thumb = thumb();
            if (event.y() >= thumb.y() && event.y() <= thumb.y() + thumb.height()) {
                scroll.set(scroll.current());
                scroll.beginThumbDrag(event.y() - thumb.y());
                setFocused(null);
                return true;
            }
        }
        if (event.y() >= top && event.y() < bottom) return super.mouseClicked(event, twice);
        // A partially clipped row must never receive a click on the search or footer band.
        for (var row : rows) NativeGui.visible(row, false);
        try { return super.mouseClicked(event, twice); }
        finally { layoutRows(); }
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!scroll.isDragging()) return super.mouseDragged(event, dx, dy);
        scroll.dragThumb(event.y(), top, bottom - top, maxScroll(), 24, true);
        layoutRows();
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (!scroll.isDragging()) return super.mouseReleased(event);
        scroll.endThumbDrag();
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        int index = rows.indexOf(getFocused());
        if (size() > 0 && (key == InputConstants.KEY_DOWN || key == InputConstants.KEY_UP)
                && (index >= 0 || getFocused() == search)) {
            int next = index < 0 ? 0 : first + index + (key == InputConstants.KEY_DOWN ? 1 : -1);
            if (next < 0) { setFocused(search); return true; }
            if (next < size()) {
                scroll.set(Math.max((next + 1) * PITCH - (bottom - top), Math.min(next * PITCH, scroll.current())));
                layoutRows();
                setFocused(rows.get(next - first));
                return true;
            }
        }
        return super.keyPressed(event);
    }

    private void select(String name) {
        scroll.set(scroll.current());
        choose.accept(name);
        onClose();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        var frame = UiDensity.window(width, height);
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, frame.x(), frame.y(), frame.width(), frame.height(), radius,
                MaterialSurface.frameInset(radius), width, height);
        int ink = ThemeManager.color(ThemeToken.ON_SURFACE);
        g.text(font, title, frame.x() + UiDensity.TITLE_X,
                AuroraFontRenderer.textY(font, frame.y() + UiDensity.HEADER_TOP, UiDensity.TOOL), ink, false);
        scroll.reducedMotion(AuroraConfig.get().reducedMotion);
        scroll.advance(maxScroll());
        layoutRows();
        MenuScaleContext.enableScissor(g, x - 3, top, trackX, bottom);
        for (var row : rows) NativeGui.render(row, g, mx, my >= top && my < bottom ? my : -1, delta);
        g.disableScissor();
        if (maxScroll() > 0) {
            ScrollbarChrome.track(g, trackX, top, bottom - top, ThemeToken.ON_OVERLAY);
            ScrollbarChrome.draw(g, trackX, thumb(), scroll.isDragging() || Math.abs(mx - trackX) <= 4, ThemeToken.ON_OVERLAY);
        }
        if (size() == 0) {
            String hint = counts.isEmpty() ? assigning ? "Type a name to create a folder" : "Assign folders in Edit Waypoint" : "No matching folders";
            AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.ellipsize(font, hint,
                    frame.width() - 2 * UiDensity.TITLE_X, 1), frame.x() + frame.width() / 2,
                    frame.y() + frame.height() / 2, ink);
        }
        super.extractRenderState(g, mx, my, delta);
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }
    @Override public boolean isPauseScreen() { return false; }
}
