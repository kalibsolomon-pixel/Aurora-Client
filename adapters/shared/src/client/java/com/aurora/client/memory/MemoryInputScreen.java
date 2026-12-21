package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Lower-edge input shared by marker naming and precise timeline navigation. */
final class MemoryInputScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private final MemoryViewerScreen parent;
    private final MemoryViewer.Session session;
    record MarkerName(String title, String initial, java.util.function.BiPredicate<MemoryEdits, String> rename) {
        static MarkerName added(MemoryEdits.Marker flag) {
            return new MarkerName("Marker name", flag.displayName(), (edits, value) -> edits.renameMarker(flag, value));
        }

        static MarkerName recorded(MemoryEdits edits, MemoryTimeline.Marker flag) {
            return new MarkerName("Recorded marker name", edits.recordedName(flag),
                    (current, value) -> current == edits && current.renameRecorded(flag, value));
        }
    }

    private final MarkerName marker;
    private boolean project;

    static MemoryInputScreen project(MemoryViewerScreen parent, MemoryViewer.Session session) {
        var screen = new MemoryInputScreen(parent, session,
                new MarkerName("Project name", "", (edits, name) -> false), 0);
        screen.project = true;
        return screen;
    }
    private final String time, initial;
    private EditBox input;
    private ButtonWidget apply;
    private final boolean resume;
    private long target = -1;
    private String feedback;
    private boolean adjusted;
    private int x, y, w, h;

    static MemoryInputScreen marker(MemoryViewerScreen parent, MarkerName marker, long offset) {
        return new MemoryInputScreen(parent, MemoryViewer.session(), marker, offset);
    }

    static MemoryInputScreen time(MemoryViewerScreen parent, MemoryViewer.Session session) {
        return new MemoryInputScreen(parent, session, null, session.timeline.durationMs());
    }

    private MemoryInputScreen(MemoryViewerScreen parent, MemoryViewer.Session session,
                              MarkerName marker, long offset) {
        super(Component.literal(marker == null ? "Jump to time" : marker.title()));
        this.parent = parent;
        this.marker = marker;
        this.session = session;
        resume = !session.playback.paused();
        if (resume) MemoryViewer.setPaused(true);
        time = marker == null ? "End " + MemoryTimelineView.inputTime(offset) : MemoryTimelineView.formatPrecise(offset);
        initial = marker == null ? MemoryTimelineView.inputTime(session.positionFromStart()) : marker.initial();
    }

    int overlayTop() { return y; }

    @Override public boolean parentGlassOnly() { return true; }
    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        w = Math.min(300, width - 12);
        int pad = 10, bh = UiDensity.FIELD_H;
        int hint = project || marker == null ? AuroraFontRenderer.captionLineHeight(font) + 6 : 0;
        h = pad * 2 + font.lineHeight + 14 + bh * 2 + hint;
        x = (width - w) / 2;
        y = height - h - 8;
        int by = y + h - pad - bh;
        int right = x + w - pad;
        if (input == null) {
            input = new EditBox(font, x + pad, by - bh - 8 - hint, w - 2 * pad, bh, getNarrationMessage());
            input.setMaxLength(project ? 48 : marker == null ? 32 : MemoryEdits.MAX_MARKER_NAME);
            input.setHint(Component.literal(project ? "Project name" : marker == null ? "0:00.00" : "Marker"));
            input.setValue(initial);
            input.moveCursorToEnd(false);
            input.setHighlightPos(0);
            if (project || marker == null) input.setResponder(this::validate);
        }
        input.setX(x + pad);
        input.setY(by - bh - 8 - hint);
        input.setWidth(w - 2 * pad);
        addRenderableWidget(input);
        addRenderableWidget(ButtonWidget.semantic(right - 126, by, 60, bh, Component.literal("Cancel"),
                marker == null ? "Return to the previous position." : "Keep the original name.", this::onClose));
        apply = addRenderableWidget(ButtonWidget.semantic(right - 60, by, 60, bh,
                Component.literal(marker == null ? "Jump" : "Save"),
                project ? "Create a project with this shot." : marker == null ? "Pause at this position." : "Save this name with the clip. Clear the field to reset it.",
                this::submit).glassStyle(Button.GlassStyle.STAINED).primary(true));
        if (project || marker == null) validate(input.getValue());
        setInitialFocus(input);
    }

    private void validate(String draft) {
        if (project) {
            feedback = MemoryProjects.invalidName(draft);
            if (feedback == null && session.outputRange() == null) feedback = "Choose a playable range first";
            apply.active = feedback == null;
            input.setMessage(Component.literal(feedback == null ? "Project name" : feedback));
            return;
        }
        var timeline = session.timeline;
        long offset = MemoryTimelineView.parseTime(draft);
        adjusted = false;
        target = -1;
        if (offset < 0) feedback = "Enter seconds or a time like 1:23.45.";
        else if (offset > timeline.durationMs()) feedback = "Choose a time from 0:00 to " + MemoryTimelineView.inputTime(timeline.durationMs()) + ".";
        else {
            long requested = timeline.startMs() + offset;
            target = timeline.nearestPlayable(requested, timeline.startMs(), timeline.endMs());
            adjusted = target != requested;
            feedback = adjusted ? "Recording paused here. Jump to " + MemoryTimelineView.inputTime(target - timeline.startMs()) + "."
                    : "Enter seconds or 1:23.45. Jump pauses playback.";
        }
        apply.active = target >= 0;
        input.setMessage(Component.literal("Jump to time. " + feedback));
    }

    private void submit() {
        if (!apply.active || MemoryViewer.session() != session) return;
        if (marker == null) {
            // Put the parent back first so a backwards seek can restore the active controls tab.
            NativeUi.setScreen(minecraft, parent);
            MemoryViewer.seek(minecraft, target);
            return;
        }
        if (project) {
            MemoryProjects.create(session, input.getValue());
            onClose();
            return;
        }
        if (marker.rename().test(session.edits, input.getValue()))
            MemoryViewer.editsChanged(session, "Marker renamed at " + time);
        onClose();
    }

    @Override public void onClose() {
        if (MemoryViewer.session() != session) return;
        if (resume) MemoryViewer.setPaused(false);
        NativeUi.setScreen(minecraft, parent);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (input.isFocused() && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
            submit();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public Component getNarrationMessage() {
        if (project) return title;
        return Component.literal(marker == null ? "Jump to time. " + time : marker.title() + " at " + time);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {}

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.beginGlassPass();
        GlassSurface.container(g, x, y, w, h, radius);
        GlassSurface.overlayDimLayer(g, x, y, w, h, radius, 0);
        MaterialSurface.parent(g, x, y, w, h, radius, MaterialSurface.frameInset(radius));
        g.text(font, title, x + 10, y + 10, ThemeManager.color(ThemeToken.ON_SURFACE), false);
        if (!project) g.text(font, time, x + w - 10 - font.width(time), y + 10,
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        if (feedback != null) {
            var token = !apply.active ? ThemeToken.STATUS_ERROR : adjusted ? ThemeToken.STATUS_WARNING
                    : ThemeToken.ON_BACKGROUND_SECONDARY;
            String line = AuroraFontRenderer.ellipsizeCaption(font, feedback, w - 20);
            g.text(font, AuroraFontRenderer.caption(line), x + 10, input.getY() + input.getHeight() + 4,
                    ThemeManager.color(token), false);
        }
        super.extractRenderState(g, mx, my, delta);
    }
}
