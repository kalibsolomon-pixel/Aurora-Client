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

import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Folders use existing waypoint groups. Only the current page owns widgets. */
final class WaypointFolderScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private final Screen parent;
    private final Consumer<String> choose;
    private final boolean assigning;
    private final TreeMap<String, Integer> counts = new TreeMap<>();
    private List<String> matches;
    private EditBox search;
    private int page;

    WaypointFolderScreen(Screen parent, boolean assigning, Consumer<String> choose) {
        super(Component.literal("Folders"));
        this.parent = parent;
        this.assigning = assigning;
        this.choose = choose;
        var feature = WaypointFeature.get();
        if (feature != null) for (var w : feature.currentWorldWaypoints()) {
            if (!w.group.isEmpty()) counts.merge(w.group, 1, Integer::sum);
        }
        matches = List.copyOf(counts.keySet());
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override protected void init() {
        var frame = UiDensity.window(width, height);
        int x = frame.x() + UiDensity.TITLE_X, w = frame.width() - 2 * UiDensity.TITLE_X;
        int y = frame.y() + UiDensity.HEADER_TOP, h = UiDensity.HEADER_BUTTON_H;
        int bottom = frame.y() + frame.height() - UiDensity.TITLE_X - h;
        if (search == null) {
            search = new EditBox(font, x, y, w, h, Component.literal("Search folders"));
            search.setHint(Component.literal("Search folders"));
            search.setMaxLength(128);
            search.setResponder(value -> {
                String needle = value.strip().toLowerCase(Locale.ROOT);
                matches = counts.keySet().stream().filter(name -> name.toLowerCase(Locale.ROOT).contains(needle)).toList();
                page = 0;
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
        int rows = Math.max(1, (bottom - y - 4) / (h + 4));
        int last = Math.max(0, (matches.size() - 1) / rows);
        page = Math.min(page, last);
        var hidden = AuroraConfig.get().waypointHiddenGroups;
        for (int i = page * rows; i < Math.min(matches.size(), (page + 1) * rows); i++) {
            String name = matches.get(i);
            String label = counts.get(name) + "  ·  " + name;
            addRenderableWidget(ButtonWidget.semantic(x, y, w, h, Component.literal(label),
                    name, () -> select(name)).icon(IconCatalog.glyph(hidden.contains(name) ? "visibility_off" : "folder")));
            y += h + 4;
        }
        if (last > 0) {
            int cell = (w - 12) / 3;
            addRenderableWidget(ButtonWidget.semantic(x, bottom, cell, h, Component.literal("Previous"),
                    "Previous folders.", () -> { page--; rebuildWidgets(); })).active = page > 0;
            addRenderableWidget(ButtonWidget.semantic(x + cell + 6, bottom, cell, h,
                    Component.literal("Next"), "Next folders.", () -> { page++; rebuildWidgets(); })).active = page < last;
        }
        addRenderableWidget(ButtonWidget.semantic(x + w - (w - 12) / 3, bottom, (w - 12) / 3, h,
                Component.literal("Cancel"), "Return without choosing a folder.", this::onClose));
    }

    private void select(String name) {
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
        if (matches.isEmpty()) {
            String hint = counts.isEmpty() ? "Type a folder name in Edit Waypoint" : "No matching folders";
            AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.ellipsize(font, hint,
                    frame.width() - 2 * UiDensity.TITLE_X, 1), frame.x() + frame.width() / 2,
                    frame.y() + frame.height() / 2, ink);
        }
        super.extractRenderState(g, mx, my, delta);
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }
    @Override public boolean isPauseScreen() { return false; }
}
