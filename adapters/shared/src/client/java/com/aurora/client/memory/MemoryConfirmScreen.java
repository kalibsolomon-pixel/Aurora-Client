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
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Asks before leaving the current world to watch a clip (Minecraft runs one world at a time). */
public final class MemoryConfirmScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final String EXPLANATION = "Watching a clip leaves your current world. "
            + "You can still save the buffered footage until you join another world.";
    private final MemoryTitle.Labels labels;

    private String clipLabel() {
        return (com.aurora.client.util.StreamerMode.hideOtherNames() ? labels.maskedTitle() : labels.original()).text();
    }
    private final String start;
    private final String explanation;
    private enum Prompt { WATCH, RETRY, DISCARD, BACKUP }
    private final Prompt prompt;
    private java.util.List<net.minecraft.util.FormattedCharSequence> lines;

    private final Screen parent;
    private final Runnable watch;
    private int x, y, w, h;

    MemoryConfirmScreen(Screen parent, java.nio.file.Path file, MemoryViewer.Start target, Runnable watch) {
        this(parent, file, target.marker() != null ? (target.offsetMs() < 0 ? "Pause at marker"
                : "Pause at " + MemoryTimelineView.formatPrecise(target.offsetMs()))
                + MemoryText.SEPARATOR + target.marker().name()
                : "Start at " + MemoryTimelineView.formatPrecise(target.offsetMs())
                + (target.camera() == MemoryCamera.Mode.FOLLOW ? MemoryText.SEPARATOR + "Follow your player" : ""),
                EXPLANATION, Prompt.WATCH, watch);
    }

    static MemoryConfirmScreen failed(Screen parent, java.nio.file.Path file, String problem, boolean inWorld, Runnable retry) {
        return new MemoryConfirmScreen(parent, file, inWorld ? "You stayed in your world" : "Playback did not start",
                problem, Prompt.RETRY, retry);
    }

    static MemoryConfirmScreen backup(Screen parent, java.nio.file.Path file, Runnable save) {
        return new MemoryConfirmScreen(parent, file, "Edits changed on disk",
                "Memory will back up any existing edits to a .bak file beside your clip, then save your changes. "
                + "The recording stays untouched.", Prompt.BACKUP, save);
    }

    static MemoryConfirmScreen project(Screen parent, java.nio.file.Path file, Runnable leave) {
        return new MemoryConfirmScreen(parent, file, "Unsaved project shot",
                "Discarding loses changes to this shot. The source clip stays intact. Stay and choose Save shot to update the project.",
                Prompt.DISCARD, leave);
    }

    static MemoryConfirmScreen unsaved(Screen parent, java.nio.file.Path file, boolean conflict, Runnable leave) {
        return new MemoryConfirmScreen(parent, file, "Unsaved changes",
                (conflict ? "The edits file changed outside Memory. " : "Memory could not save your latest edits. ")
                + "Discarding loses unsaved markers, cuts and camera or scene edits. Footage stays intact. Stay to retry with Ctrl+S.",
                Prompt.DISCARD, leave);
    }

    private MemoryConfirmScreen(Screen parent, java.nio.file.Path file, String detail, String message,
                                Prompt prompt, Runnable watch) {
        super(Component.literal(switch (prompt) {
            case WATCH -> "Leave to Watch?";
            case RETRY -> "Clip unavailable";
            case DISCARD -> "Leave without saving?";
            case BACKUP -> "Save with a backup?";
        }));
        this.prompt = prompt;
        this.explanation = message;
        String name = file.getFileName().toString();
        String clip = name.endsWith(MemoryClipFile.EXTENSION)
                ? name.substring(0, name.length() - MemoryClipFile.EXTENSION.length()) : name;
        labels = MemoryTitle.labels(clip);
        start = detail;
        this.parent = parent;
        this.watch = watch;
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override
    protected void init() {
        var frame = UiDensity.window(width, height);
        w = Math.min(356, frame.width());
        lines = font.split(Component.literal(explanation), Math.max(1, w - 2 * UiDensity.TITLE_X));
        h = Math.min(frame.height(), 128 + lines.size() * 11);
        x = (width - w) / 2;
        y = (height - h) / 2;
        int bh = UiDensity.HEADER_BUTTON_H;
        int bottom = y + h - UiDensity.FRAME_EDGE - bh;
        int right = x + w - UiDensity.FRAME_EDGE;
        if (prompt == Prompt.DISCARD) {
            addRenderableWidget(ButtonWidget.semantic(right - 64, bottom, 64, bh, Component.literal("Stay"),
                    "Return to your edits.", this::onClose).glassStyle(Button.GlassStyle.STAINED).primary(true));
            addRenderableWidget(ButtonWidget.semantic(right - 182, bottom, 112, bh, Component.literal("Discard and leave"),
                    "Leave without saving these changes.", watch).destructive(true));
            return;
        }
        if (prompt == Prompt.BACKUP) {
            addRenderableWidget(ButtonWidget.semantic(right - 112, bottom, 112, bh, Component.literal("Back up and save"),
                    "Keep the disk copy and save your edits.", watch).glassStyle(Button.GlassStyle.STAINED).primary(true));
            addRenderableWidget(ButtonWidget.semantic(right - 182, bottom, 64, bh, Component.literal("Cancel"),
                    "Return without writing.", this::onClose));
            return;
        }
        boolean failed = prompt == Prompt.RETRY;
        addRenderableWidget(ButtonWidget.semantic(right - 112, bottom, 112, bh, Component.literal(failed ? "Try again" : "Leave and Watch"),
                failed ? "Check the file again." : "Leaves this world and plays the clip.", watch)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
        addRenderableWidget(ButtonWidget.semantic(right - 112 - 6 - 64, bottom, 64, bh, Component.literal(failed ? "Back" : "Stay"),
                failed ? "Return to the previous screen." : "Stay in this world.", this::onClose));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        int edge = UiDensity.TITLE_X;
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);
        g.text(font, AuroraFontRenderer.role(title.getString(), AuroraFontRenderer.Role.TITLE), x + edge,
                AuroraFontRenderer.roleTextY(font, y + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                ThemeManager.color(ThemeToken.ON_SURFACE), false);
        int top = y + UiDensity.HEADER + 6;
        int left = x + UiDensity.FRAME_EDGE;
        int inner = w - 2 * UiDensity.FRAME_EDGE;
        MaterialSurface.inset(g, left, top, inner, 34, MaterialSurface.FIELD_RADIUS, false);
        g.text(font, AuroraFontRenderer.ellipsize(font, clipLabel(), inner - 16, 0), left + 8, top + 6,
                ThemeManager.color(ThemeToken.ON_SURFACE), false);
        g.text(font, AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, start, inner - 16)),
                left + 8, AuroraFontRenderer.captionY(font, top + 19, -1),
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        int lineY = top + 43;
        for (var line : lines) {
            g.text(font, line, x + edge, lineY, ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
            lineY += 11;
        }
        super.extractRenderState(g, mx, my, delta);
    }

    @Override public Component getNarrationMessage() {
        return Component.literal(title.getString() + " " + clipLabel() + ". " + start + ". " + explanation);
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }

    @Override public boolean isPauseScreen() { return false; }
}
