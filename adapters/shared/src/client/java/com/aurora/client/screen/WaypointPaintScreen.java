package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.config.AuroraConfig.WaypointDisplay;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.worldmap.WaypointBlocks;
import com.aurora.client.worldmap.WaypointPaint;
import com.aurora.client.worldmap.WaypointPaint.Plane;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Slices through the shape relative to the original navigation target. */
final class WaypointPaintScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int N = 13, MID = N / 2;
    private final Screen parent;
    private final Waypoint draft;
    private final WaypointPaint paint;
    private final boolean[] cells = new boolean[N * N];
    private Plane plane = Plane.FLOOR;
    private int layer, gx, gy, step, right, controls, pitch, buttonH;
    private int dragging = -1;
    private int lastU, lastV;
    private ButtonWidget view, undo, clear, brush, erase;
    private boolean erasing;
    private String count, slice;

    WaypointPaintScreen(Screen parent, Waypoint draft) {
        super(Component.literal("Paint blocks"));
        this.parent = parent;
        this.draft = draft;
        paint = new WaypointPaint(draft.blocks);
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override protected void init() {
        var frame = UiDensity.window(width, height);
        int edge = UiDensity.FRAME_EDGE, w = frame.width() - 2 * edge;
        buttonH = frame.height() < 260 ? 17 : 20;
        pitch = buttonH + 5;
        int bottom = frame.y() + frame.height() - edge - buttonH;
        int top = frame.y() + edge + pitch;
        step = Math.max(1, Math.min(w - 130, bottom - top - 6) / N);
        gx = frame.x() + edge;
        gy = top + (bottom - top - 6 - step * N) / 2;
        right = gx + N * step + 10;
        controls = gx + w - right;
        view = button(right, gy, controls, "View", () -> {
            plane = Plane.values()[(plane.ordinal() + 1) % Plane.values().length];
            layer = 0;
            refresh();
        });
        int half = (controls - 4) / 2;
        button(right, gy + pitch, half, "−", () -> { layer = Math.max(-64, layer - 1); refresh(); });
        button(right + controls - half, gy + pitch, half, "+", () -> { layer = Math.min(64, layer + 1); refresh(); });
        undo = button(right, gy + 3 * pitch, half, "Undo", () -> { paint.undo(); refresh(); });
        clear = button(right + controls - half, gy + 3 * pitch, half, "Clear", () -> { paint.clear(); refresh(); });
        brush = button(right, gy + 4 * pitch, half, "Brush", () -> { erasing = false; refresh(); });
        erase = button(right + controls - half, gy + 4 * pitch, half, "Erase", () -> { erasing = true; refresh(); });
        button(gx, bottom, (w - 6) / 2, "Cancel", this::onClose);
        button(gx + (w + 6) / 2, bottom, (w - 6) / 2, "Apply", () -> {
            draft.blocks = paint.result();
            var style = draft.display == null ? AuroraConfig.get().waypointDisplay : draft.display;
            if (draft.blocks != null && style == WaypointDisplay.BEAM) draft.display = WaypointDisplay.BOTH;
            onClose();
        }).glassStyle(Button.GlassStyle.STAINED).primary(true);
        dragging = -1;
        refresh();
    }

    private ButtonWidget button(int left, int y, int width, String name, Runnable action) {
        return addRenderableWidget(ButtonWidget.semantic(left, y, width, buttonH, Component.literal(name), name, action));
    }

    private void refresh() {
        view.setMessage(Component.literal(switch (plane) {
            case FLOOR -> "Floor  ·  X / Z";
            case FRONT -> "Wall  ·  X / Y";
            case SIDE -> "Wall  ·  Z / Y";
        }));
        slice = "Layer " + switch (plane) { case FLOOR -> "Y"; case FRONT -> "Z"; case SIDE -> "X"; }
                + (layer < 0 ? " " : " +") + layer;
        count = paint.count() + " / " + WaypointBlocks.LIMIT + " blocks";
        brush.setMessage(Component.literal(erasing ? "Brush" : "✓ Brush"));
        erase.setMessage(Component.literal(erasing ? "✓ Erase" : "Erase"));
        undo.active = paint.canUndo();
        clear.active = paint.count() > 1;
        java.util.Arrays.fill(cells, false);
        var shape = paint.result();
        if (shape != null) for (var cell : shape.offsets()) {
            int x = plane.u(cell) + MID, y = plane.v(cell) + MID;
            if (plane.layer(cell) == layer && x >= 0 && y >= 0 && x < N && y < N) cells[y * N + x] = true;
        }
        if (layer == 0) cells[MID * N + MID] = true;
    }

    private boolean inside(double x, double y) {
        return x >= gx && y >= gy && x < gx + N * step && y < gy + N * step;
    }

    private void stroke(MouseButtonEvent event, boolean begin) {
        int u = (int) (event.x() - gx) / step - MID;
        int v = (int) (event.y() - gy) / step - MID;
        if (!begin && u == lastU && v == lastV) return;
        lastU = u;
        lastV = v;
        if (begin) paint.begin(u, v);
        paint.stroke(plane, layer, u, v, erasing || dragging == InputConstants.MOUSE_BUTTON_RIGHT);
        refresh();
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if ((event.button() == InputConstants.MOUSE_BUTTON_LEFT || event.button() == InputConstants.MOUSE_BUTTON_RIGHT) && inside(event.x(), event.y())) {
            dragging = event.button();
            stroke(event, true);
            return true;
        }
        return super.mouseClicked(event, twice);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging == event.button()) {
            if (inside(event.x(), event.y())) stroke(event, false);
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging == event.button()) { dragging = -1; return true; }
        return super.mouseReleased(event);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        var frame = UiDensity.window(width, height);
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, frame.x(), frame.y(), frame.width(), frame.height(), radius,
                MaterialSurface.frameInset(radius), width, height);
        int ink = ThemeManager.color(ThemeToken.ON_SURFACE);
        int header = frame.y() + UiDensity.FRAME_EDGE;
        g.text(font, title, gx, header, ink, false);
        g.text(font, count, right + controls - font.width(count), header, ink, false);
        int endX = gx + step * N, endY = gy + step * N;
        g.fill(gx, gy, endX, endY, ThemeManager.color(ThemeToken.SURFACE_INSET) | 0xFF000000);
        int line = ThemeManager.color(ThemeToken.MATERIAL_BORDER_STRONG);
        for (int i = 0; i <= N; i++) {
            g.fill(gx, gy + i * step, endX + 1, gy + i * step + 1, line);
            g.fill(gx + i * step, gy, gx + i * step + 1, endY + 1, line);
        }
        for (int i = 0; i < cells.length; i++) if (cells[i]) {
            int x = gx + i % N * step, y = gy + i / N * step;
            g.fill(x + 1, y + 1, x + step, y + step, draft.color | 0xFF000000);
        }
        if (layer == 0) {
            int x = gx + MID * step, y = gy + MID * step;
            g.fill(x + 2, y + 2, x + step - 1, y + step - 1, 0xFF151921);
            g.fill(x + 4, y + 4, x + step - 3, y + step - 3, -1);
        }
        if (inside(mx, my)) {
            int x = gx + (mx - gx) / step * step, y = gy + (my - gy) / step * step;
            g.fill(x + 1, y + 1, x + step, y + step, 0x65FFFFFF);
        }
        hint(g, slice, gy + 2 * pitch, ink);
        hint(g, erasing ? "Drag to erase" : "Right-drag to erase", gy + 5 * pitch, ink);
        hint(g, "Dot = first block", gy + 6 * pitch, ink);
        super.extractRenderState(g, mx, my, delta);
    }

    private void hint(GuiGraphicsExtractor g, String text, int y, int ink) {
        AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.ellipsize(font, text, controls, 1),
                right + controls / 2, AuroraFontRenderer.textY(font, y, buttonH), ink);
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }
    @Override public boolean isPauseScreen() { return false; }
}
