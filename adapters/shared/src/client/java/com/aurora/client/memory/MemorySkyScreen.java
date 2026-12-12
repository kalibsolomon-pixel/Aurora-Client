package com.aurora.client.memory;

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
import com.aurora.client.util.AuroraTheme;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Preview an exact time against the paused replay without writing a draft into the edits file. */
final class MemorySkyScreen extends Screen implements ThemedScreen {
    private final MemoryViewerScreen parent;
    private final MemoryViewer.Session session;
    private final boolean resume, keyed;
    private final ButtonWidget[] presets = new ButtonWidget[MemoryVisuals.TIMES.length];
    private final String position;
    private EditBox input;
    private MemorySlider slider;
    private ButtonWidget use, key;
    private int x, y, w, h;
    private long ticks;
    private boolean changing, valid = true;
    private Component feedback;

    MemorySkyScreen(MemoryViewerScreen parent, MemoryViewer.Session session) {
        super(Component.literal("Time of day"));
        this.parent = parent;
        this.session = session;
        resume = !session.playback.paused();
        if (resume) MemoryViewer.setPaused(true);
        keyed = !session.edits.timeKeys.isEmpty();
        ticks = keyed ? MemoryVisuals.visibleTicks(session) : session.edits.timeOfDay;
        position = "At " + MemoryTimelineView.formatPrecise(session.positionFromStart());
    }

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
        for (String label : MemoryVisuals.TIME_LABELS) total += font.width(label);
        int extra = right - left - 4 * (presets.length - 1) - total;
        int bx = left;
        for (int i = 0; i < presets.length; i++) {
            String label = MemoryVisuals.TIME_LABELS[i];
            long value = MemoryVisuals.TIMES[i];
            int bw = font.width(label) + Math.floorDiv(extra, presets.length - i);
            extra -= bw - font.width(label);
            presets[i] = addRenderableWidget(ButtonWidget.semantic(bx, bottom - row * 2 - hint, bw, bh,
                    Component.literal(label), value < 0 ? "Preview the recorded sky." : "Preview " + clock(value),
                    () -> choose(value)));
            bx += bw + 4;
        }
        String draft = input == null ? clock(ticks) : input.getValue();
        input = new EditBox(font, left, bottom - row - hint, 65, bh, title);
        input.setMaxLength(12);
        input.setHint(Component.literal("HH:mm"));
        input.setValue(draft);
        input.moveCursorToEnd(false);
        input.setHighlightPos(0);
        addRenderableWidget(input);
        slider = addRenderableWidget(new MemorySlider(left + 75, input.getY(), right - left - 75, bh, "Time of day",
                new Slider(() -> MemoryKeyTrack.dayMinute(ticks < 0 ? MemoryVisuals.visibleTicks(session) : ticks),
                        minute -> select(MemoryKeyTrack.dayTicks((int) minute)), 0, 1439, 1), () -> clock(ticks)));
        input.setResponder(value -> {
            if (changing) return;
            long parsed = MemoryKeyTrack.parseClock(value);
            valid = parsed >= 0;
            if (valid) ticks = parsed;
            preview();
        });
        addRenderableWidget(ButtonWidget.semantic(left, bottom, 60, bh, Component.literal("Cancel"),
                "Restore the previous sky.", this::onClose));
        use = action(keyed ? "Use for next key" : "Apply to clip", keyed ? right - 178 : right - 96,
                bottom, keyed ? 100 : 96, keyed ? "Choose the time for the next key on the Edit tab."
                        : "Use this sky throughout the clip.", false);
        key = action("Set key", keyed ? right - 72 : right - 174, bottom, 72,
                "Set a time key at this position.", true);
        preview();
        setInitialFocus(input);
    }

    private ButtonWidget action(String label, int bx, int by, int bw, String hint, boolean addKey) {
        var button = addRenderableWidget(ButtonWidget.semantic(bx, by, bw, UiDensity.FIELD_H, Component.literal(label),
                hint, () -> commit(addKey)));
        if (addKey == keyed) button.glassStyle(Button.GlassStyle.STAINED).primary(true);
        return button;
    }

    private String clock(long value) {
        long shown = value < 0 ? MemoryVisuals.visibleTicks(session) : value;
        return MemoryVisuals.clockLabel(MemoryKeyTrack.dayMinute(shown));
    }

    private void choose(long value) {
        select(value);
        setFocused(input);
    }

    private void select(long value) {
        valid = true;
        ticks = value;
        preview();
        changing = true;
        input.setValue(clock(value));
        changing = false;
        input.moveCursorToEnd(false);
        input.setHighlightPos(0);
    }

    private void preview() {
        if (MemoryViewer.session() != session) return;
        session.skyPreview = valid ? ticks : null;
        MemoryVisuals.applyTime(session);
        use.active = key.active = valid;
        for (int i = 0; i < presets.length; i++) {
            boolean selected = valid && ticks == MemoryVisuals.TIMES[i];
            presets[i].glassStyle(selected ? Button.GlassStyle.STAINED : Button.GlassStyle.NEUTRAL).primary(selected);
        }
        String hint = !valid ? "Enter a time from 00:00 to 23:59."
                : keyed ? "Preview only. Set a key to change the sky here."
                : "Drag to preview or enter a 24-hour time.";
        feedback = AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, hint, w - 20));
        input.setMessage(Component.literal("Time of day. " + hint));
    }

    private void commit(boolean addKey) {
        if (!valid || MemoryViewer.session() != session) return;
        if (addKey) MemoryKeys.addTimeKey(session, ticks < 0 ? MemoryVisuals.visibleTicks(session) : ticks);
        else MemoryVisuals.setTime(session, ticks);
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
        session.skyPreview = null;
        if (MemoryViewer.session() == session) {
            MemoryVisuals.applyTime(session);
            if (resume) MemoryViewer.setPaused(false);
        }
        super.removed();
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {}

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = AuroraTheme.RADIUS;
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
