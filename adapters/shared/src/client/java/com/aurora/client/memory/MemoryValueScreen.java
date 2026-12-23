package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.Slider;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** A paused editor with synchronized presets, precise entry, a slider and a key at the playhead. */
abstract class MemoryValueScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private final MemoryViewerScreen parent;
    final MemoryViewer.Session session;
    final boolean keyed;
    /** The key being changed, or null while choosing a value for the playhead. */
    final MemoryEdits.KeyRef editing;
    /** Opened to make or change a key, so applying the value to the whole clip is not offered. */
    private final boolean keyOnly;
    private final boolean resume;
    private final ButtonWidget[] presets;
    private final String position;
    private EditBox input;
    private MemorySlider slider;
    private ButtonWidget use, key;
    private int x, y, w, h;
    long current;
    private boolean changing, valid = true;
    private Component feedback;

    /** The value screen of a row: for its key {@code ref}, or for a new key at the playhead when that is null. */
    static MemoryValueScreen forKey(MemoryViewerScreen parent, MemoryViewer.Session s, MemoryTrack track, MemoryEdits.KeyRef ref) {
        return switch (track) {
            case SPEED -> new MemorySpeedScreen(parent, s, ref, true);
            case TIME -> new MemorySkyScreen(parent, s, ref, true);
            default -> new MemoryLensScreen(parent, s, track, ref);
        };
    }

    MemoryValueScreen(MemoryViewerScreen parent, MemoryViewer.Session session, String name, boolean keyed,
                      int count, long initial, MemoryEdits.KeyRef editing, boolean keyOnly) {
        super(Component.literal(name));
        this.parent = parent;
        this.session = session;
        resume = !session.playback.paused();
        if (resume) MemoryViewer.setPaused(true);
        this.keyed = keyed || keyOnly;
        this.editing = editing;
        this.keyOnly = keyOnly;
        presets = new ButtonWidget[count];
        current = initial;
        position = "At " + MemoryTimelineView.formatPrecise(editing == null ? session.positionFromStart()
                : session.edits.keyTime(editing.track(), editing.index()) - session.timeline.startMs());
    }

    abstract long preset(int index);
    abstract String label(int index);
    abstract String format(long value);
    abstract long parse(String draft);
    abstract Slider slider();
    abstract String preview(boolean valid);
    abstract void save(boolean addKey);
    void restore() {}

    int overlayTop() { return y; }
    @Override public boolean parentGlassOnly() { return true; }
    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        int bh = UiDensity.FIELD_H;
        int row = bh + 6;
        w = Math.min(332, width - 12);
        int hint = AuroraFontRenderer.captionLineHeight(font) + 6;
        h = 10 + font.lineHeight + 8 + row * 2 + bh + hint + 10;
        x = (width - w) / 2;
        y = height - h - 8;
        int left = x + 10, right = x + w - 10, bottom = y + h - 10 - bh;
        int total = 0;
        for (int i = 0; i < presets.length; i++) total += font.width(label(i));
        int extra = right - left - 4 * (presets.length - 1) - total;
        int bx = left;
        for (int i = 0; i < presets.length; i++) {
            String label = label(i);
            long value = preset(i);
            int bw = font.width(label) + Math.floorDiv(extra, presets.length - i);
            extra -= bw - font.width(label);
            presets[i] = addRenderableWidget(ButtonWidget.semantic(bx, bottom - row * 2 - hint, bw, bh,
                    Component.literal(label), title.getString() + " " + label,
                    () -> choose(value)));
            bx += bw + 4;
        }
        String draft = input == null ? format(current) : input.getValue();
        input = new EditBox(font, left, bottom - row - hint, 65, bh, title);
        input.setMaxLength(12);
        input.setValue(draft);
        input.moveCursorToEnd(false);
        input.setHighlightPos(0);
        addRenderableWidget(input);
        slider = addRenderableWidget(new MemorySlider(left + 75, input.getY(), right - left - 75, bh,
                title.getString(), slider(), () -> format(current)));
        input.setResponder(value -> {
            if (changing) return;
            long parsed = parse(value);
            valid = parsed >= 0;
            if (valid) current = parsed;
            preview();
        });
        addRenderableWidget(ButtonWidget.semantic(left, bottom, 60, bh, Component.literal("Cancel"),
                "Discard this change.", this::onClose));
        use = action(keyed ? "Use for next key" : "Apply to clip", keyed ? right - 178 : right - 96,
                bottom, keyed ? 100 : 96, keyed ? "Choose the value for the next key."
                        : "Use this value throughout playback.", false);
        NativeGui.visible(use, !keyOnly);
        key = action(editing == null ? "Set key" : "Save key", keyed ? right - 72 : right - 174, bottom, 72,
                editing == null ? "Set a key at this position." : "Change this key.", true);
        preview();
        setInitialFocus(input);
    }

    private ButtonWidget action(String label, int bx, int by, int bw, String hint, boolean addKey) {
        var button = addRenderableWidget(ButtonWidget.semantic(bx, by, bw, UiDensity.FIELD_H, Component.literal(label),
                hint, () -> commit(addKey)));
        if (addKey == keyed) button.glassStyle(Button.GlassStyle.STAINED).primary(true);
        return button;
    }

    private void choose(long value) {
        select(value);
        setFocused(input);
    }

    final void select(long value) {
        valid = true;
        if (current == value && value >= 0 && input.getValue().equals(format(value))) return;
        current = value;
        preview();
        changing = true;
        input.setValue(format(value));
        changing = false;
        input.moveCursorToEnd(false);
        input.setHighlightPos(0);
    }

    private void preview() {
        if (MemoryViewer.session() != session) return;
        String hint = preview(valid);
        use.active = key.active = valid;
        for (int i = 0; i < presets.length; i++) {
            boolean selected = valid && current == preset(i);
            presets[i].glassStyle(selected ? Button.GlassStyle.STAINED : Button.GlassStyle.NEUTRAL).primary(selected);
        }
        feedback = AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, hint, w - 20));
        input.setMessage(title.copy().append(". " + hint));
    }

    private void commit(boolean addKey) {
        if (!valid || MemoryViewer.session() != session) return;
        save(addKey);
        onClose();
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if ((input.isFocused() || slider.isFocused()) && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
            commit(keyed);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public void onClose() {
        if (MemoryViewer.session() == session) NativeUi.setScreen(minecraft, parent);
    }

    @Override public void removed() {
        if (MemoryViewer.session() == session) {
            restore();
            if (resume) MemoryViewer.setPaused(false);
        }
        super.removed();
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {}

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.beginGlassPass();
        GlassSurface.container(g, x, y, w, h, radius);
        GlassSurface.overlayDimLayer(g, x, y, w, h, radius, 0);
        MaterialSurface.parent(g, x, y, w, h, radius, MaterialSurface.frameInset(radius));
        g.text(font, title, x + 10, y + 10, ThemeManager.color(ThemeToken.ON_SURFACE), false);
        g.text(font, position, x + w - 10 - font.width(position), y + 10,
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        g.text(font, feedback, input.getX(), input.getY() + input.getHeight() + 4,
                ThemeManager.color(valid ? ThemeToken.ON_BACKGROUND_SECONDARY : ThemeToken.STATUS_ERROR), false);
        super.extractRenderState(g, mx, my, delta);
    }
}
