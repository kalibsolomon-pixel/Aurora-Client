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
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * The viewer's controls (Esc while watching a clip, instead of the pause menu):
 * a timeline to scrub, play and pause, speed, the camera, the game options
 * and leaving. The clip keeps playing behind it unless paused.
 */
public final class MemoryViewerScreen extends Screen implements ThemedScreen {
    private static final int MAX_WIDTH = 420;
    private static final int GAP = 6;

    private final Slider timeline;
    /** Playback position while the timeline is dragged, or -1; the seek happens on release. */
    private double scrub = -1;
    private int x, y, w, h;

    public MemoryViewerScreen() {
        super(Component.literal("Memory"));
        MemoryViewer.Session s = MemoryViewer.session();
        long duration = s == null ? 1 : Math.max(1, s.timeline.durationMs());
        timeline = new Slider(this::timelineValue, v -> scrub = v, 0, duration, 250).canonicalStates();
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    protected void init() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) {
            onClose();
            return;
        }
        int bh = UiDensity.HEADER_BUTTON_H;
        int edge = UiDensity.TITLE_X;
        w = Math.min(MAX_WIDTH, width - 16);
        h = UiDensity.HEADER + 22 + 4 * bh + 3 * GAP + UiDensity.FRAME_EDGE + 4;
        x = (width - w) / 2;
        y = height - h - 8;
        int inner = w - 2 * edge;

        int row1 = y + UiDensity.HEADER + 22;
        String play = s.playback.paused() ? "Play" : "Pause";
        Object[][] first = {
                {"−5 s", "Back five seconds.", (Runnable) () -> MemoryViewer.seek(minecraft, s.playback.positionMs() - MemoryViewer.SEEK_STEP_MS)},
                {play, "Pauses or resumes the clip. The camera still moves while it is paused.", (Runnable) () -> { MemoryViewer.togglePause(); rebuildWidgets(); }},
                {"+5 s", "Forward five seconds.", (Runnable) () -> MemoryViewer.seek(minecraft, s.playback.positionMs() + MemoryViewer.SEEK_STEP_MS)},
                {"Slower", "Halves the playback speed, down to a quarter.", (Runnable) MemoryViewer::slower},
                {"Faster", "Doubles the playback speed, up to four times.", (Runnable) MemoryViewer::faster},
        };
        row(first, x + edge, row1, inner, bh, 1);

        int row2 = row1 + bh + GAP;
        String camera = s.follow ? "Free Camera" : "Your View";
        Object[][] second = {
                {camera, s.follow ? "Fly around the clip on your own." : "Watch through your own eyes in the clip.",
                        (Runnable) () -> { MemoryViewer.toggleFollow(minecraft); rebuildWidgets(); }},
                {"Options", "Minecraft's options: render distance, controls and the rest.",
                        (Runnable) () -> NativeUi.setScreen(minecraft, NativeUi.optionsScreen(minecraft, this))},
                {"Leave Clip", "Returns to the title screen.", (Runnable) () -> MemoryViewer.leave(minecraft)},
        };
        row(second, x + edge, row2, inner, bh, -1);

        int row3 = row2 + bh + GAP;
        Object[][] third = {
                {"Set In", "Starts the range to save here (I).", (Runnable) MemoryViewer::setIn},
                {"Set Out", "Ends the range to save here (O).", (Runnable) MemoryViewer::setOut},
                {"Clear Range", "Forgets the in and out points.", (Runnable) MemoryViewer::clearRange},
                {"Save Range", "Saves from the in point to the out point as a new clip. Either end defaults to the clip's own.",
                        (Runnable) MemoryViewer::saveRange},
        };
        row(third, x + edge, row3, inner, bh, -1);

        int row4 = row3 + bh + GAP;
        Object[][] fourth = {
                {"Previous Marker", "Jumps to the marker before this moment ([).", (Runnable) () -> MemoryViewer.jumpMarker(minecraft, false)},
                {"Add Marker", "Marks this moment on the timeline (M). Markers are kept with the clip.", (Runnable) MemoryViewer::addMarker},
                {"Next Marker", "Jumps to the next marker (]).", (Runnable) () -> MemoryViewer.jumpMarker(minecraft, true)},
        };
        row(fourth, x + edge, row4, inner, bh, -1);
    }

    /** Lays out a row of equal buttons; the one at {@code primary} (or none, at -1) is stained. */
    private void row(Object[][] buttons, int left, int top, int width, int bh, int primary) {
        int n = buttons.length;
        int bw = (width - (n - 1) * GAP) / n;
        for (int i = 0; i < n; i++) {
            ButtonWidget b = ButtonWidget.semantic(left + i * (bw + GAP), top, i == n - 1 ? width - i * (bw + GAP) : bw, bh,
                    Component.literal((String) buttons[i][0]), (String) buttons[i][1], (Runnable) buttons[i][2]);
            if (i == primary) b.glassStyle(Button.GlassStyle.STAINED).primary(true);
            addRenderableWidget(b);
        }
    }

    private double timelineValue() {
        if (scrub >= 0) return scrub;
        MemoryViewer.Session s = MemoryViewer.session();
        return s == null ? 0 : s.positionFromStart();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        // The clip stays visible behind the controls.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) {
            onClose();
            return;
        }
        int radius = AuroraTheme.RADIUS;
        int edge = UiDensity.TITLE_X;
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);

        int titleY = AuroraFontRenderer.roleTextY(font, y + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE);
        g.text(font, AuroraFontRenderer.role(title.getString(), AuroraFontRenderer.Role.TITLE), x + edge, titleY,
                ThemeManager.color(ThemeToken.ON_SURFACE), false);
        long shown = scrub >= 0 ? Math.round(scrub) : s.positionFromStart();
        String time = MemoryNotices.duration(shown) + " / " + MemoryNotices.duration(s.timeline.durationMs())
                + "  ·  " + s.playback.speedLabel() + (s.playback.paused() ? "  ·  Paused" : "");
        int timeW = font.width(time);
        g.text(font, time, x + w - edge - timeW, titleY, ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);

        int trackTop = y + UiDensity.HEADER + 2;
        timeline.layout(x + edge, trackTop, w - 2 * edge, 16);
        timeline.renderShapes(g, x + edge, trackTop, w - 2 * edge, 16);
        timeline.renderOverlay(g, x + edge, trackTop, w - 2 * edge, 16, mouseX, mouseY);
        // The slider's track sits 12 px above its box's bottom and is 4 px tall.
        MemoryTimelineMarks.draw(g, s, x + edge, trackTop + 4, w - 2 * edge, 4, 2);
        super.extractRenderState(g, mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (timeline.mouseClicked(event.x(), event.y(), event.button())) return true;
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (timeline.mouseDragged(event.x(), event.y(), event.button(), dx, dy)) return true;
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (timeline.mouseReleased(event.x(), event.y(), event.button())) {
            MemoryViewer.Session s = MemoryViewer.session();
            if (s != null && scrub >= 0) MemoryViewer.seek(minecraft, s.timeline.startMs() + Math.round(scrub));
            scrub = -1;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public void onClose() {
        NativeUi.setScreen(minecraft, null);
    }
}
