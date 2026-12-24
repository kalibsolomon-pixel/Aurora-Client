package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.worldmap.WaypointFolders;
import com.aurora.client.worldmap.WaypointForm;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.function.Consumer;

/** Scope is an explicit choice. A second action confirms the affected count before changing anything. */
final class WaypointRenameScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private final Screen parent;
    private final Consumer<String> renamed;
    private final String scope = WaypointFeature.scopeKey();
    private final String from;
    private final WaypointFolders.Counts counts;
    private Boolean allWorlds;
    private String problem;
    private EditBox name;
    private ButtonWidget confirm;

    WaypointRenameScreen(Screen parent, String from, Consumer<String> renamed) {
        super(Component.literal("Rename folder"));
        this.parent = parent;
        this.from = from;
        this.renamed = renamed;
        counts = WaypointFolders.count(AuroraConfig.get(), scope, from);
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override protected void init() {
        var frame = UiDensity.window(width, height);
        int x = frame.x() + UiDensity.TITLE_X, w = frame.width() - 2 * UiDensity.TITLE_X;
        int y = frame.y() + UiDensity.HEADER + 8, h = UiDensity.HEADER_BUTTON_H;
        if (name == null) {
            name = new EditBox(font, x, y, w, h, Component.literal("New folder name"));
            name.setMaxLength(WaypointForm.NAME_LIMIT);
            name.setHint(Component.literal("New folder name"));
            name.setResponder(value -> update());
        }
        name.setX(x);
        name.setY(y);
        name.setWidth(w);
        addRenderableWidget(name);
        setInitialFocus(name);
        y += h + 8;
        int half = (w - 6) / 2;
        addRenderableWidget(ButtonWidget.semantic(x, y, half, h,
                Component.literal("This world · " + counts.here()), "Only move points in this world.",
                () -> { allWorlds = false; update(); })).active = scope != null && counts.here() > 0;
        addRenderableWidget(ButtonWidget.semantic(x + w - half, y, half, h,
                Component.literal("All worlds · " + counts.total()), "Move every point in this folder across worlds.",
                () -> { allWorlds = true; update(); })).active = scope != null && counts.total() > counts.here();
        int bottom = frame.y() + frame.height() - UiDensity.FRAME_EDGE - h;
        addRenderableWidget(ButtonWidget.semantic(x, bottom, w / 3, h, Component.literal("Cancel"),
                "Leave folder names unchanged.", this::onClose));
        confirm = addRenderableWidget(ButtonWidget.semantic(x + w / 3 + 6, bottom, w - w / 3 - 6, h,
                Component.literal("Rename"), "Confirm this folder rename.", this::rename));
        update();
    }

    private void update() {
        problem = null;
        confirm.active = allWorlds != null && !name.getValue().isBlank() && !name.getValue().strip().equals(from);
        confirm.setMessage(Component.literal(allWorlds == null ? "Rename" :
                allWorlds ? "Rename in all worlds" : "Rename in this world"));
    }

    private void rename() {
        var feature = WaypointFeature.get();
        if (feature == null || !java.util.Objects.equals(scope, WaypointFeature.scopeKey())) {
            problem = "World changed. Reopen Rename.";
            return;
        }
        String next = name.getValue().strip();
        problem = WaypointFolders.rename(AuroraConfig.get(), scope, from, next, allWorlds, counts);
        if (problem != null) return;
        feature.touch();
        renamed.accept(next);
        onClose();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        var frame = UiDensity.window(width, height);
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, frame.x(), frame.y(), frame.width(), frame.height(), radius,
                MaterialSurface.frameInset(radius), width, height);
        int x = name.getX(), w = name.getWidth();
        g.text(font, AuroraFontRenderer.ellipsize(font, "Rename folder · " + from, w, 1),
                x, frame.y() + UiDensity.HEADER_TOP, MaterialSurface.color(ThemeToken.ON_SURFACE), false);
        String message = problem != null ? problem : allWorlds == null ? "Choose where to rename this folder."
                : allWorlds ? counts.total() + " waypoints across all worlds" : counts.here() + " waypoints in this world";
        g.text(font, AuroraFontRenderer.ellipsize(font, message, w, 1), x, name.getY() + 2 * name.getHeight() + 18,
                MaterialSurface.color(problem == null ? ThemeToken.ON_BACKGROUND_SECONDARY : ThemeToken.STATUS_ERROR), false);
        super.extractRenderState(g, mx, my, delta);
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }
    @Override public boolean isPauseScreen() { return false; }
}
