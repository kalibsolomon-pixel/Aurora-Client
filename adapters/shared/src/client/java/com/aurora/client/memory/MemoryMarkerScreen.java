package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.AuroraTheme;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Edit one flag without moving it or obscuring the action in the middle of the clip. */
final class MemoryMarkerScreen extends Screen implements ThemedScreen {
    private final MemoryViewerScreen parent;
    private final MemoryEdits.Marker marker;
    private final String time;
    private EditBox name;
    private final boolean resume;
    private int x, y, w, h;

    MemoryMarkerScreen(MemoryViewerScreen parent, MemoryEdits.Marker marker, long offset) {
        super(Component.literal("Marker name"));
        this.parent = parent;
        this.marker = marker;
        var session = MemoryViewer.session();
        resume = session != null && !session.playback.paused();
        if (resume) MemoryViewer.setPaused(true);
        time = MemoryTimelineView.formatPrecise(offset);
    }

    int overlayTop() { return y; }

    @Override public boolean parentGlassOnly() { return true; }
    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        w = Math.min(300, width - 12);
        int pad = 10, bh = UiDensity.FIELD_H;
        h = pad * 2 + font.lineHeight + 14 + bh * 2;
        x = (width - w) / 2;
        y = height - h - 8;
        int by = y + h - pad - bh;
        int right = x + w - pad;
        String draft = name == null ? marker.displayName() : name.getValue();
        name = new EditBox(font, x + pad, by - bh - 8, w - 2 * pad, bh, getNarrationMessage());
        name.setMaxLength(MemoryEdits.MAX_MARKER_NAME);
        name.setHint(Component.literal("Marker"));
        name.setValue(draft);
        name.moveCursorToEnd(false);
        name.setHighlightPos(0);
        addRenderableWidget(name);
        addRenderableWidget(ButtonWidget.semantic(right - 126, by, 60, bh, Component.literal("Cancel"),
                "Keep the original name.", this::onClose));
        addRenderableWidget(ButtonWidget.semantic(right - 60, by, 60, bh, Component.literal("Save"),
                "Save this name with the clip. Clear the field to reset it.", this::save)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
        setInitialFocus(name);
    }

    private void save() {
        var session = MemoryViewer.session();
        if (session != null && session.edits.renameMarker(marker, name.getValue())) {
            MemoryViewer.editsChanged(session, "Marker renamed at " + time);
        }
        onClose();
    }

    @Override public void onClose() {
        if (resume) MemoryViewer.setPaused(false);
        NativeUi.setScreen(minecraft, parent);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (name.isFocused() && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
            save();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public Component getNarrationMessage() { return Component.literal("Marker name at " + time); }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {}

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = AuroraTheme.RADIUS;
        GlassSurface.beginGlassPass();
        GlassSurface.container(g, x, y, w, h, radius);
        GlassSurface.overlayDimLayer(g, x, y, w, h, radius, 0);
        MaterialSurface.parent(g, x, y, w, h, radius, MaterialSurface.frameInset(radius));
        g.text(font, title, x + 10, y + 10, ThemeManager.color(ThemeToken.ON_SURFACE), false);
        g.text(font, time, x + w - 10 - font.width(time), y + 10,
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        super.extractRenderState(g, mx, my, delta);
    }
}
