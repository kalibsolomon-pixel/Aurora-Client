package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.hud.WaypointRenderer;
import com.aurora.client.screen.setting.ItemScaleSetting;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.worldmap.WaypointLabel;
import com.aurora.client.worldmap.WaypointLabel.Background;
import com.aurora.client.worldmap.WaypointLabel.Layout;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;
import java.util.Locale;

/** Local preview. Apply changes only the outer editor's draft. */
final class WaypointLabelScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private final Screen parent;
    private final Waypoint draft;
    private final Waypoint sample = new Waypoint();
    private final WaypointRenderer preview = new WaypointRenderer();
    private EditBox text, item;
    private ButtonWidget layout, background, outline, distance, size, apply;
    private String itemId, match = "";
    private int x, w, top, h, previewTop, previewHeight;
    private boolean invalidItem;

    WaypointLabelScreen(Screen parent, Waypoint draft, String name) {
        super(Component.literal("Label editor"));
        this.parent = parent;
        this.draft = draft;
        sample.name = name.strip();
        sample.color = draft.color;
        sample.icon = draft.icon;
        sample.marker = draft.marker;
        sample.death = draft.death;
        sample.label = draft.label;
        itemId = draft.label.item();
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override protected void init() {
        var frame = UiDensity.window(width, height);
        x = frame.x() + UiDensity.TITLE_X;
        w = frame.width() - 2 * UiDensity.TITLE_X;
        boolean tight = frame.height() < 270;
        h = tight ? 17 : UiDensity.HEADER_BUTTON_H;
        int gap = tight ? 4 : 6, pitch = h + gap;
        int footer = frame.y() + frame.height() - UiDensity.FRAME_EDGE - h;
        top = footer - 5 * pitch - gap;
        previewTop = frame.y() + (tight ? 27 : 36);
        previewHeight = top - previewTop - gap;
        int col = Math.min(76, w / 4);
        if (text == null) {
            text = new EditBox(font, 0, 0, w, h, Component.literal("Label text"));
            text.setMaxLength(128);
            text.setHint(Component.literal("Use waypoint name"));
            text.setValue(sample.label.text());
            text.setResponder(value -> refresh());
            item = new EditBox(font, 0, 0, w, h, Component.literal("Item icon"));
            item.setMaxLength(256);
            item.setHint(Component.literal("Search items or leave blank"));
            item.setValue(itemId);
            item.setResponder(this::search);
        }
        int held = Math.min(86, w / 4);
        place(text, x + col, top, w - col - held - gap);
        button(x + w - held, top, held, "Use name", () -> text.setValue(""));
        place(item, x + col, top + pitch, w - col - held - gap);
        var hand = minecraft.player == null ? null : minecraft.player.getMainHandItem();
        button(x + w - held, top + pitch, held, "Held item", () ->
                item.setValue(BuiltInRegistries.ITEM.getKey(hand.getItem()).toString())).active = hand != null && !hand.isEmpty();
        button(x + w - held, top + 2 * pitch, held, "Symbols", () ->
                NativeUi.setScreen(minecraft, new IconPickerScreen(this, "Map symbol", sample.icon, icon -> {
                    sample.icon = icon;
                    item.setValue("");
                })));
        int cell = (w - 2 * gap) / 3;
        int row = top + 3 * pitch;
        layout = button(x, row, cell, "Layout", () -> {
            var values = Layout.values();
            update(values[(sample.label.layout().ordinal() + 1) % values.length], sample.label.background(),
                    sample.label.outline(), sample.label.distance(), sample.label.percent());
        });
        background = button(x + cell + gap, row, cell, "Background", () -> {
            var values = Background.values();
            update(sample.label.layout(), values[(sample.label.background().ordinal() + 1) % values.length],
                    sample.label.outline(), sample.label.distance(), sample.label.percent());
        });
        size = button(x + 2 * (cell + gap), row, cell, "Size", () -> {
            int next = sample.label.percent() + 25;
            update(sample.label.layout(), sample.label.background(), sample.label.outline(), sample.label.distance(),
                    next > 200 ? 50 : next);
        });
        row += pitch;
        outline = button(x, row, cell, "Outline", () -> update(sample.label.layout(), sample.label.background(),
                !sample.label.outline(), sample.label.distance(), sample.label.percent()));
        distance = button(x + cell + gap, row, cell, "Distance", () -> update(sample.label.layout(),
                sample.label.background(), sample.label.outline(), !sample.label.distance(), sample.label.percent()));
        button(x + 2 * (cell + gap), row, cell, "Reset", () -> {
            sample.label = WaypointLabel.DEFAULT;
            sample.icon = "";
            text.setValue("");
            item.setValue("");
            search("");
        });
        int half = (w - gap) / 2;
        button(x, footer, half, "Cancel", this::onClose);
        apply = button(x + w - half, footer, half, "Apply", () -> {
            draft.label = sample.label;
            draft.icon = sample.icon;
            onClose();
        }).glassStyle(Button.GlassStyle.STAINED).primary(true);
        search(item.getValue());
        setInitialFocus(text);
    }

    private void place(EditBox field, int left, int y, int width) {
        field.setX(left);
        field.setY(y);
        field.setWidth(width);
        field.setHeight(h);
        addRenderableWidget(field);
    }

    private ButtonWidget button(int left, int y, int width, String name, Runnable action) {
        return addRenderableWidget(ButtonWidget.semantic(left, y, width, h, Component.literal(name), name, action));
    }

    private void search(String query) {
        var found = ItemScaleSetting.findMatchingItem(query);
        if (found == Items.AIR) found = null;
        invalidItem = !query.isBlank() && found == null;
        itemId = found == null ? "" : BuiltInRegistries.ITEM.getKey(found).toString();
        match = invalidItem ? "No matching item" : found == null ? "Using map symbol" : ItemScaleSetting.displayName(found);
        refresh();
    }

    private void refresh() {
        var s = sample.label;
        update(s.layout(), s.background(), s.outline(), s.distance(), s.percent());
    }

    private void update(Layout mode, Background fill, boolean border, boolean meters, int percent) {
        sample.label = new WaypointLabel(text.getValue(), itemId, mode, fill, border, meters, percent);
        layout.setMessage(Component.literal("Layout: " + titleCase(mode)));
        background.setMessage(Component.literal("Fill: " + titleCase(fill)));
        size.setMessage(Component.literal("Size: " + percent + "%"));
        outline.setMessage(Component.literal("Outline: " + (border ? "On" : "Off")));
        distance.setMessage(Component.literal("Distance: " + (meters ? "On" : "Off")));
        distance.active = sample.label.hasName();
        apply.active = !invalidItem;
    }

    private static String titleCase(Enum<?> value) {
        return value.name().charAt(0) + value.name().substring(1).toLowerCase(Locale.ROOT);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        var frame = UiDensity.window(width, height);
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, frame.x(), frame.y(), frame.width(), frame.height(), radius,
                MaterialSurface.frameInset(radius), width, height);
        int ink = ThemeManager.color(ThemeToken.ON_SURFACE);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        AuroraFontRenderer.drawCentered(g, font, title.getString(), x + w / 2,
                AuroraFontRenderer.textY(font, frame.y(), previewTop - frame.y()), ink);
        int cy = previewTop + previewHeight / 2;
        if (sample.label.layout() == Layout.HIDDEN) {
            AuroraFontRenderer.drawCentered(g, font, "Label hidden", x + w / 2, cy - font.lineHeight / 2, secondary);
        } else preview.preview(g, font, sample, x + w / 2, cy, w, previewHeight);
        g.text(font, AuroraFontRenderer.ellipsize(font, "Caption", text.getX() - x - 4, 1), x, AuroraFontRenderer.textY(font, top, h), secondary, false);
        g.text(font, AuroraFontRenderer.ellipsize(font, "Item icon", item.getX() - x - 4, 1), x, AuroraFontRenderer.textY(font, item.getY(), h), secondary, false);
        g.text(font, AuroraFontRenderer.ellipsize(font, match, w - Math.min(86, w / 4) - 8, 1), x,
                AuroraFontRenderer.textY(font, 2 * item.getY() - top, h),
                invalidItem ? ThemeManager.color(ThemeToken.STATUS_ERROR) : secondary, false);
        super.extractRenderState(g, mx, my, delta);
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }
    @Override public boolean isPauseScreen() { return false; }
}
