package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.KeyEvent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Several flags in one file match the search. Only build buttons for the current page. */
final class MemoryMarkerScreen extends NativeGui.ScreenBase implements ThemedScreen, MemoryViewer.ReviewSource {
    private static final int TOP = UiDensity.HEADER + 24;
    private static final int STEP = UiDensity.HEADER_BUTTON_H + 4;
    private static final int EDGE = UiDensity.FRAME_EDGE;
    private final MemoryLibraryScreen library;
    private final MemoryClips.Entry clip;
    private final List<MemoryLibrary.NamedMarker> matches;
    private int x, y, w, h, perPage, first, selected, timeWidth;
    private long start = -1;
    private boolean requested;
    private String count, clipTitle, heading;
    private int countX;
    private int[] timeX;
    private String[] times;
    private ButtonWidget[] choices;

    MemoryMarkerScreen(MemoryLibraryScreen library, MemoryClips.Entry clip, List<MemoryLibrary.NamedMarker> matches) {
        super(Component.literal("Matching markers"));
        this.library = library;
        this.clip = clip;
        this.matches = matches;
    }

    @Override public boolean parentGlassOnly() { return true; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { NativeUi.setScreen(minecraft, library); }
    @Override public MemoryViewer.Destination returnTo(Path file) { return library.returnTo(file); }

    @Override protected void init() {
        var frame = UiDensity.window(width, height);
        w = Math.min(356, frame.width());
        x = (width - w) / 2;
        int room = Math.max(1, (frame.height() - TOP - EDGE) / STEP);
        int capacity = Math.min(7, room);
        // Leave room for paging and balance the last page without moving the navigation buttons.
        if (matches.size() > capacity) capacity = Math.clamp(room - 1, 1, 7);
        perPage = Math.ceilDiv(matches.size(), Math.ceilDiv(matches.size(), capacity));
        boolean pages = perPage < matches.size();
        h = TOP + perPage * STEP + EDGE + (pages ? STEP : 0);
        y = (height - h) / 2;
        int left = x + EDGE, right = x + w - EDGE;
        int bh = UiDensity.HEADER_BUTTON_H;
        addRenderableWidget(ButtonWidget.semantic(right - 54, y + UiDensity.HEADER_TOP, 54, bh,
                Component.literal("Back"), "Return to Memory Library.", this::onClose));
        first = selected / perPage * perPage;
        int end = Math.min(first + perPage, matches.size());
        heading = AuroraFontRenderer.ellipsizeRole(font, title.getString(), right - x - UiDensity.TITLE_X - 60,
                AuroraFontRenderer.Role.TITLE);
        count = AuroraFontRenderer.ellipsize(font, (first + 1) + "–" + end + " of " + matches.size(),
                Math.max(1, right - left - 144), 0);
        countX = x + (w - font.width(count)) / 2;
        clipTitle = AuroraFontRenderer.ellipsizeCaption(font, clip.title().text(), w - 2 * UiDensity.TITLE_X);
        timeWidth = Math.min((right - left) / 3, font.width("0:00:00.00") + 12);
        choices = new ButtonWidget[end - first];
        for (int i = first; i < end; i++) {
            var marker = matches.get(i);
            int index = i, slot = index - first;
            choices[slot] = addRenderableWidget(ButtonWidget.semantic(left + timeWidth + 4,
                    y + TOP + slot * STEP, right - left - timeWidth - 4, bh, Component.literal(marker.name()),
                    "Open paused at " + marker.name() + ".", () -> {
                        selected = index;
                        MemoryViewer.watchEntry(minecraft, this, clip, offset(marker), marker);
                    }));
        }
        if (pages) {
            int top = y + TOP + perPage * STEP + 4;
            addRenderableWidget(ButtonWidget.semantic(left, top, 68, bh, Component.literal("Previous"),
                    "Previous matches (Page Up).", () -> select(selected - perPage))).active = first > 0;
            addRenderableWidget(ButtonWidget.semantic(right - 68, top, 68, bh, Component.literal("Next"),
                    "More matches (Page Down).", () -> select(selected + perPage))).active = end < matches.size();
        }
        setInitialFocus(choices[selected - first]);
        updateTimes();
        if (!requested) {
            requested = true;
            CompletableFuture.supplyAsync(() -> {
                try {
                    return MemoryClipFile.markerClockStart(clip.file(), clip.meta());
                } catch (IOException | RuntimeException unavailable) {
                    return -1L;
                }
            }, MemoryRecorder.WORKER).thenAcceptAsync(ms -> {
                start = ms;
                if (NativeUi.screen(minecraft) == this) updateTimes();
            }, minecraft);
        }
    }

    private long offset(MemoryLibrary.NamedMarker marker) {
        return start < 0 || marker.timeMs() < start ? -1 : marker.timeMs() - start;
    }

    private void updateTimes() {
        times = new String[choices.length];
        timeX = new int[choices.length];
        for (int i = 0; i < choices.length; i++) {
            var marker = matches.get(first + i);
            long ms = offset(marker);
            String at = ms < 0 ? "#" + (first + i + 1) : MemoryTimelineView.formatPrecise(ms);
            times[i] = AuroraFontRenderer.ellipsize(font, at, timeWidth - 6, 0);
            timeX[i] = x + EDGE + (timeWidth - font.width(times[i])) / 2;
            choices[i].tooltip(Component.literal(at + MemoryText.SEPARATOR + marker.name()));
        }
    }

    private void select(int next) {
        selected = Math.clamp(next, 0, matches.size() - 1);
        if (selected < first || selected >= first + choices.length) rebuildWidgets();
        else setFocused(choices[selected - first]);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        // Tab and mouse focus can also select a row.
        for (int i = 0; i < choices.length; i++) if (choices[i] == getFocused()) selected = first + i;
        switch (event.key()) {
            case InputConstants.KEY_UP -> select(selected - 1);
            case InputConstants.KEY_DOWN -> select(selected + 1);
            case InputConstants.KEY_PAGEUP -> select(selected - perPage);
            case InputConstants.KEY_PAGEDOWN -> select(selected + perPage);
            case InputConstants.KEY_HOME -> select(0);
            case InputConstants.KEY_END -> select(matches.size() - 1);
            default -> { return super.keyPressed(event); }
        }
        return true;
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (vertical == 0 || perPage == matches.size()) return false;
        select(selected + (vertical < 0 ? perPage : -perPage));
        return true;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);
        int text = ThemeManager.color(ThemeToken.ON_SURFACE);
        int muted = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        g.text(font, AuroraFontRenderer.role(heading, AuroraFontRenderer.Role.TITLE), x + UiDensity.TITLE_X,
                AuroraFontRenderer.roleTextY(font, y + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE), text, false);
        g.text(font, AuroraFontRenderer.caption(clipTitle), x + UiDensity.TITLE_X,
                AuroraFontRenderer.captionY(font, y + UiDensity.HEADER + 4, -1), muted, false);
        int left = x + EDGE;
        MaterialSurface.inset(g, left, y + TOP, timeWidth, choices.length * STEP - 4, MaterialSurface.FIELD_RADIUS, false);
        for (int i = 0; i < choices.length; i++) {
            g.text(font, times[i], timeX[i],
                    y + TOP + i * STEP + (UiDensity.HEADER_BUTTON_H - font.lineHeight) / 2, text, false);
        }
        if (perPage < matches.size()) g.text(font, count, countX,
                y + TOP + perPage * STEP + 4 + (UiDensity.HEADER_BUTTON_H - font.lineHeight) / 2, muted, false);
        super.extractRenderState(g, mx, my, delta);
    }
}
