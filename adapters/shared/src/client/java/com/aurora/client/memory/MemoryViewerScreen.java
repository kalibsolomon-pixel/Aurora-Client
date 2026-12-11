package com.aurora.client.memory;

import com.aurora.client.adapter.NativeKeyboard;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.TooltipPresenter;
import com.aurora.client.util.AuroraTheme;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

/**
 * The viewer's controls (Esc while watching a clip, instead of the pause menu):
 * a timeline to scrub, play and pause, speed, the camera, the look, editing,
 * video export and the game options. The clip keeps playing behind it unless paused.
 *
 * <p>Compact on purpose (owner, 2026-12-10): a short strip at the bottom with
 * small buttons and no title, and the rest of the screen is not dimmed, so
 * the clip stays in view while it is controlled. Leave Clip is not one of the
 * strip's buttons (owner, 2026-12-10): it stands alone above the strip's right
 * end, red, so it is easy to find and hard to hit by mistake. The screen's
 * corners are left to the HUD (Keystrokes sits top-left by default).
 */
public final class MemoryViewerScreen extends Screen implements ThemedScreen {
    private static final int MAX_WIDTH = 360;
    private static final int GAP = 4;
    private static final int PAD = 6;
    private static final int BUTTON_H = 16;
    private static final int INFO_H = 9;
    private static final int TIMELINE_H = MemoryTimelineWidget.HEIGHT;
    /** Room either side of a tab's label. */
    private static final int TAB_PAD = 6;
    /** Space between the strip and Leave Clip above it. */
    private static final int LEAVE_GAP = 6;
    private static final String LEAVE = "Leave Clip";

    private final MemoryTimelineWidget timeline;
    private int x, y, w, h;
    private int leaveY;

    // Header text memoization (zero per-frame string allocations on steady frames).
    private long lastShownSec = Long.MIN_VALUE;
    private long lastDurSec = Long.MIN_VALUE;
    private double lastZoomSpan = Double.NaN;
    private String lastSpeed = "";
    private boolean lastPaused;
    private String lastCamLabel = "";
    private float lastLensFov = Float.NaN;
    private float lastLensRoll = Float.NaN;
    private int lastHeaderW = -1;
    private String cachedTime = "";
    private int cachedTimeW;
    private String cachedStatusFitted = "";
    private int cachedStatusW;

    public MemoryViewerScreen() {
        super(Component.literal("Memory"));
        this.timeline = new MemoryTimelineWidget(() -> {
            if (minecraft != null && NativeUi.screen(minecraft) == this) rebuildWidgets();
        });
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override public boolean isPauseScreen() { return false; }

    /** The groups of controls; the open one is kept while the viewer runs. */
    private enum Tab { PLAYBACK("Playback"), CAMERA("Camera"), LOOK("Look"), KEYS("Keys"), EDIT("Edit"), EXPORT("Export");
        final String label;
        Tab(String label) { this.label = label; }
    }

    private static Tab tab = Tab.PLAYBACK;

    /** Opens the controls on a tab by its label (the acceptance probe). */
    public static MemoryViewerScreen onTab(String label) {
        for (Tab t : Tab.values()) if (t.label.equalsIgnoreCase(label)) tab = t;
        return new MemoryViewerScreen();
    }

    @Override
    protected void init() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) {
            onClose();
            return;
        }
        int bh = BUTTON_H;
        int edge = PAD;
        w = Math.min(MAX_WIDTH, width - 12);
        h = PAD + INFO_H + 3 + TIMELINE_H + GAP + 3 * bh + 2 * GAP + PAD;
        x = (width - w) / 2;
        y = height - h - 4;
        int inner = w - 2 * edge;
        timeline.layout(x + edge, y + PAD + INFO_H + 3, inner);

        int tabsTop = y + PAD + INFO_H + 3 + TIMELINE_H + GAP;
        Object[][] tabs = new Object[Tab.values().length][];
        for (Tab t : Tab.values()) {
            tabs[t.ordinal()] = new Object[]{t.label, "Shows the " + t.label.toLowerCase(java.util.Locale.ROOT) + " controls.",
                    (Runnable) () -> { tab = t; rebuildWidgets(); }};
        }
        tabRow(tabs, x + edge, tabsTop, inner, bh, tab.ordinal());

        // The icon and label share the face: the label's room is the width less 10 and two icon slots (Button).
        int leaveW = font.width(LEAVE) + 10 + 2 * (Button.ICON_EM + Button.ICON_GAP);
        leaveY = y - LEAVE_GAP - bh;
        addRenderableWidget(ButtonWidget.semantic(x + w - leaveW, leaveY, leaveW, bh, Component.literal(LEAVE),
                "Stops watching and returns to the title screen.", () -> MemoryViewer.leave(minecraft))
                .destructive(true).icon(IconCatalog.glyph("logout")));

        int row1 = tabsTop + bh + GAP;
        int row2 = row1 + bh + GAP;
        switch (tab) {
            case PLAYBACK -> {
                String play = s.playback.paused() ? "Play" : "Pause";
                row(new Object[][]{
                        {"−5 s", "Back five seconds (←).", act(() -> MemoryViewer.seek(minecraft, s.playback.positionMs() - MemoryViewer.SEEK_STEP_MS))},
                        {play, "Pauses or resumes the clip (Enter). The camera still moves while it is paused.", act(MemoryViewer::togglePause)},
                        {"+5 s", "Forward five seconds (→).", act(() -> MemoryViewer.seek(minecraft, s.playback.positionMs() + MemoryViewer.SEEK_STEP_MS))},
                        {"Slower", "Halves the playback speed, down to a quarter (↓).", act(MemoryViewer::slower)},
                        {"Faster", "Doubles the playback speed, up to 16 times for timelapses (↑).", act(MemoryViewer::faster)},
                }, x + edge, row1, inner, bh, -1);
                row(new Object[][]{
                        {"Options", "Minecraft's options: render distance, controls and the rest.",
                                (Runnable) () -> NativeUi.setScreen(minecraft, NativeUi.optionsScreen(minecraft, this))},
                        {MemoryVisuals.guides() ? "Guides: On" : "Guides: Off", "Rule-of-thirds lines for framing shots. They never appear in exports.",
                                act(MemoryVisuals::toggleGuides)},
                }, x + edge, row2, inner, bh, -1);
            }
            case CAMERA -> {
                row(new Object[][]{
                        {MemoryCamera.label(minecraft, s), "Cycles Free Camera, Their View, Follow, Orbit and Camera Path (C). Camera Path needs two keyframes.",
                                act(() -> MemoryCamera.cycle(minecraft))},
                        {"Players", "Lists the players in the clip: watch through their eyes, follow them, or hide them (P).",
                                (Runnable) () -> NativeUi.setScreen(minecraft, new MemoryPlayersScreen(this))},
                        {"Pick Target", "The entity under the crosshair becomes who Their View, Follow and Orbit watch; nothing there picks you again (T).",
                                act(() -> MemoryCamera.pickTarget(minecraft))},
                        {"New: " + s.interpolation.label, "How new keyframes move on to the next: Smooth eases, Linear is steady, Spline curves through them, Hold stays still and then cuts.",
                                act(MemoryCamera::cycleInterpolation)},
                }, x + edge, row1, inner, bh, -1);
                row(new Object[][]{
                        {"Add Key", "Adds a camera keyframe: the camera's place, view and field of view at this moment (K).", act(() -> MemoryCamera.addKeyframe(minecraft))},
                        {"Remove Key", "Removes the camera keyframe within a second of this moment (Delete).", act(MemoryCamera::removeKeyframe)},
                        {"Clear Path", "Removes every camera keyframe.", act(MemoryCamera::clearKeyframes)},
                        {"Shake: " + MemoryCamera.shakeLabel(s), "Handheld camera shake on Follow, Orbit and Camera Path; the same every time the clip plays, so exports match.",
                                act(MemoryCamera::cycleShake)},
                }, x + edge, row2, inner, bh, -1);
            }
            case LOOK -> {
                row(new Object[][]{
                        {"Time: " + MemoryVisuals.timeLabel(s), "Shows the clip at another time of day, or as recorded.", act(MemoryVisuals::cycleTime)},
                        {"Weather: " + MemoryVisuals.weatherLabel(s), "Shows the clip clear, raining, thundering, or as recorded.", act(MemoryVisuals::cycleWeather)},
                        {s.edits.nightVision ? "Night Vision: On" : "Night Vision: Off", "Lights dark places and night scenes; kept with the clip and in exports.",
                                act(() -> MemoryVisuals.toggleNightVision(minecraft))},
                }, x + edge, row1, inner, bh, -1);
                row(new Object[][]{
                        {s.edits.hideNametags ? "Show Nametags" : "Hide Nametags", "Shows or hides every nametag.", act(MemoryVisuals::toggleNametags)},
                        {s.edits.hideOtherPlayers ? "Show Players" : "Hide Players", "Shows or hides every player but you.", act(MemoryVisuals::toggleOtherPlayers)},
                        {s.targetId == Integer.MIN_VALUE ? "Show Hidden" : "Hide Target", "Hides the picked target, or shows it again; with no target picked, shows everything hidden (H).",
                                act(() -> MemoryVisuals.toggleTargetHidden(minecraft))},
                        {s.edits.showOverlays ? "Overlays: On" : "Overlays: Off", "Aurora's hitboxes and waypoints in the clip and its exports. Off by default, for clean footage.",
                                act(MemoryVisuals::toggleOverlays)},
                }, x + edge, row2, inner, bh, -1);
            }
            case EDIT -> {
                row(new Object[][]{
                        {"Set In", "Starts the range to save here (I).", act(MemoryViewer::setIn)},
                        {"Set Out", "Ends the range to save here (O).", act(MemoryViewer::setOut)},
                        {"Clear Range", "Forgets the in and out points.", act(MemoryViewer::clearRange)},
                        {"Save Range", "Saves from the in point to the out point as a new clip. Either end defaults to the clip's own.",
                                act(MemoryViewer::saveRange)},
                }, x + edge, row1, inner, bh, -1);
                row(new Object[][]{
                        {"‹ Marker", "Jumps to the marker before this moment ([).", act(() -> MemoryViewer.jumpMarker(minecraft, false))},
                        {"Add Marker", "Marks this moment on the timeline (M). Markers are kept with the clip.", act(MemoryViewer::addMarker)},
                        {"Marker ›", "Jumps to the next marker (]).", act(() -> MemoryViewer.jumpMarker(minecraft, true))},
                        {"Undo", "Steps back the last change to this clip's edits: keyframes, keys, markers, range and looks (Ctrl+Z; Ctrl+Y redoes).",
                                act(() -> MemoryViewer.undo(true))},
                }, x + edge, row2, inner, bh, -1);
            }
            case KEYS -> {
                row(new Object[][]{
                        {"‹ Key", "Jumps to the keyframe before this moment, of any kind (Shift+[).", act(() -> MemoryViewer.jumpKey(minecraft, false))},
                        {"Add Speed Key", "Keeps the speed set with Slower and Faster (↑/↓) at this moment. Playback eases from one speed key to the next: ramps into slow motion, timelapses. Exports follow them.",
                                act(MemoryKeys::addSpeedKey)},
                        {"Add Time Key", "Keeps the time of day shown now (choose one with Time on the Look tab) at this moment. The sky turns forward from one time key to the next.",
                                act(MemoryKeys::addTimeKey)},
                        {"Key ›", "Jumps to the next keyframe, of any kind (Shift+]).", act(() -> MemoryViewer.jumpKey(minecraft, true))},
                }, x + edge, row1, inner, bh, -1);
                row(new Object[][]{
                        {"Remove Speed", "Removes the speed key within a second of this moment.", act(MemoryKeys::removeSpeedKey)},
                        {"Clear Speed", "Removes every speed key; Slower and Faster set the speed again.", act(MemoryKeys::clearSpeedKeys)},
                        {"Remove Time", "Removes the time key within a second of this moment.", act(MemoryKeys::removeTimeKey)},
                        {"Clear Time", "Removes every time key; the sky follows the Time option again.", act(MemoryKeys::clearTimeKeys)},
                }, x + edge, row2, inner, bh, -1);
            }
            case EXPORT -> {
                AuroraConfig cfg = AuroraConfig.get();
                Object[][] options = cfg.memoryExportFormat.hasQuality()
                        ? new Object[][]{formatButton(cfg), resolutionButton(cfg), frameRateButton(cfg),
                                {cfg.memoryExportQuality.label + " Quality", "Higher quality makes larger files.",
                                        act(() -> { cfg.memoryExportQuality = cfg.memoryExportQuality.next(); AuroraConfig.save(); })}}
                        : new Object[][]{formatButton(cfg), resolutionButton(cfg), frameRateButton(cfg)};
                tabRow(options, x + edge, row1, inner, bh, -1);
                row(new Object[][]{
                        {MemoryViewer.hasRange() ? "Export Range" : "Export Clip",
                                "Renders the range from the in point to the out point, or the whole clip, as a video at the chosen resolution and playback speed. The game runs slower while it works; Esc cancels.",
                                (Runnable) () -> MemoryExport.start(minecraft)},
                        {"Exports Folder", "Opens the folder exported videos are saved in.", (Runnable) () -> {
                            java.nio.file.Path folder = MemoryExport.directory();
                            try { java.nio.file.Files.createDirectories(folder); } catch (java.io.IOException ignored) { }
                            NativeUi.openPath(folder);
                        }},
                }, x + edge, row2, inner, bh, 0);
            }
        }
    }

    private Object[] formatButton(AuroraConfig cfg) {
        return new Object[]{cfg.memoryExportFormat.label,
                "MP4, WebM and GIF need FFmpeg installed on your computer. GIF makes a small looping clip for sharing (no sound, at most 20 fps and 640 px wide). PNG Frames saves every frame as a picture instead.",
                act(() -> { cfg.memoryExportFormat = cfg.memoryExportFormat.next(); AuroraConfig.save(); })};
    }

    private Object[] resolutionButton(AuroraConfig cfg) {
        MemoryExportPlan.Resolution res = cfg.memoryExportResolution == null
                ? MemoryExportPlan.Resolution.WINDOW : cfg.memoryExportResolution;
        return new Object[]{res.shortLabel,
                "Export size and orientation (" + res.label + "). Window uses the game window's size; presets render at their own size and aspect ratio.",
                act(() -> { cfg.memoryExportResolution = res.next(); AuroraConfig.save(); })};
    }

    private Object[] frameRateButton(AuroraConfig cfg) {
        return new Object[]{cfg.memoryExportFrameRate.label, "Frames per second of the exported video.",
                act(() -> { cfg.memoryExportFrameRate = cfg.memoryExportFrameRate.next(); AuroraConfig.save(); })};
    }

    /** An action that refreshes the labels after it runs. */
    private Runnable act(Runnable action) {
        return () -> {
            action.run();
            if (minecraft != null && NativeUi.screen(minecraft) == this) rebuildWidgets();
        };
    }

    /**
     * The tabs: each as wide as its label needs plus an equal share of what is
     * left, so six of them fit the compact strip without cutting "Playback".
     */
    private void tabRow(Object[][] buttons, int left, int top, int width, int bh, int primary) {
        int n = buttons.length;
        int[] need = new int[n];
        int total = 0;
        for (int i = 0; i < n; i++) {
            need[i] = font.width((String) buttons[i][0]) + 2 * TAB_PAD;
            total += need[i];
        }
        int spare = Math.max(0, width - (n - 1) * GAP - total);
        int bx = left;
        for (int i = 0; i < n; i++) {
            int bw = i == n - 1 ? left + width - bx : need[i] + spare / n;
            ButtonWidget b = ButtonWidget.semantic(bx, top, bw, bh, Component.literal((String) buttons[i][0]),
                    (String) buttons[i][1], (Runnable) buttons[i][2]);
            if (i == primary) b.glassStyle(Button.GlassStyle.STAINED).primary(true);
            addRenderableWidget(b);
            bx += bw + GAP;
        }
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

    /** The panel's height, Leave Clip above it, and the gap to the bottom edge. */
    int reservedHeight(int screenH) {
        return Math.max(0, screenH - leaveY);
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
        // The window's glass without its full-screen dim: only the panel's own area closes the pass.
        GlassSurface.beginGlassPass();
        GlassSurface.container(g, x, y, w, h, radius);
        GlassSurface.overlayDimLayer(g, x, y, w, h, radius, 0);
        MaterialSurface.parent(g, x, y, w, h, radius, MaterialSurface.frameInset(radius));

        long scrubMs = timeline.scrubOffsetMs();
        long shown = scrubMs >= 0 ? scrubMs : s.positionFromStart();
        long durMs = s.timeline.durationMs();
        long shownSec = Math.max(0L, (shown + 500L) / 1000L);
        long durSec = Math.max(0L, (durMs + 500L) / 1000L);
        double viewSpan = s.timelineView.viewSpanMs();
        String speed = s.playback.speedLabel();
        boolean paused = s.playback.paused();
        String camLabel = MemoryCamera.label(minecraft, s);
        float lensFov = s.lensFov;
        float lensRoll = s.lensRoll;
        if (shownSec != lastShownSec || durSec != lastDurSec || viewSpan != lastZoomSpan || w != lastHeaderW
                || !speed.equals(lastSpeed) || paused != lastPaused || !camLabel.equals(lastCamLabel)
                || lensFov != lastLensFov || lensRoll != lastLensRoll) {
            lastShownSec = shownSec;
            lastDurSec = durSec;
            lastZoomSpan = viewSpan;
            lastHeaderW = w;
            lastSpeed = speed;
            lastPaused = paused;
            lastCamLabel = camLabel;
            lastLensFov = lensFov;
            lastLensRoll = lensRoll;

            String zoom = s.timelineView.formatZoom();
            cachedTime = MemoryNotices.duration(shown) + " / " + MemoryNotices.duration(durMs)
                    + (zoom.isEmpty() ? "" : MemoryText.SEPARATOR + zoom);
            cachedTimeW = font.width(cachedTime);
            String lens = MemoryCamera.lensLabel(s);
            String status = speed + (paused ? MemoryText.SEPARATOR + "Paused" : "")
                    + MemoryText.SEPARATOR + camLabel
                    + (lens.isEmpty() ? "" : MemoryText.SEPARATOR + lens);
            cachedStatusFitted = MemoryText.fitParts(font, status, Math.max(0, w - 2 * PAD - cachedTimeW - 8));
            cachedStatusW = font.width(cachedStatusFitted);
        }
        g.text(font, cachedTime, x + PAD, y + PAD, ThemeManager.color(ThemeToken.ON_SURFACE), false);
        g.text(font, cachedStatusFitted, x + w - PAD - cachedStatusW, y + PAD, ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);

        timeline.layout(x + PAD, y + PAD + INFO_H + 3, w - 2 * PAD);
        timeline.render(g, font, s, y, width, mouseX, mouseY);
        super.extractRenderState(g, mouseX, mouseY, delta);
        timeline.renderOverlay(g, font, s, y, width);
        TooltipPresenter.draw(g, 0, 0, width, height);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s != null && timeline.mouseScrolled(s, minecraft, mouseX, mouseY, horizontal, vertical)) return true;
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s != null && timeline.mouseClicked(s, event.x(), event.y(), event.button())) return true;
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s != null && timeline.mouseDragged(s, event.x(), event.y(), event.button())) return true;
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s != null && timeline.mouseReleased(s, minecraft, event.x(), event.y(), event.button())) return true;
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE && timeline.cancelDrag()) return true;
        if (event.hasControlDownWithQuirk()) {
            if (NativeKeyboard.isUndoKey(event)) {
                MemoryViewer.undo(!event.hasShiftDown());
                rebuildWidgets();
                return true;
            }
            if (NativeKeyboard.isRedoKey(event)) {
                MemoryViewer.undo(false);
                rebuildWidgets();
                return true;
            }
        }
        return super.keyPressed(event);
    }

    // ---- Probe hooks (drive the real widget through its own input handlers) ----

    /** Sets timeline zoom factor (anchored at the playhead) and returns a one-line status. */
    public String timelineZoom(double factor) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) throw new IllegalStateException("Not watching a Memory clip");
        s.timelineView.syncDuration(s.timeline.durationMs());
        s.timelineView.setZoom(factor, s.positionFromStart());
        return String.format(java.util.Locale.ROOT, "zoom=%.2fx view=%.2f..%.2fs",
                s.timelineView.zoomFactor(), s.timelineView.viewStartMs() / 1000.0, s.timelineView.viewEndMs() / 1000.0);
    }

    /** Pans the zoomed timeline window to start at {@code startSeconds} from clip start. */
    public String timelinePan(double startSeconds) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) throw new IllegalStateException("Not watching a Memory clip");
        s.timelineView.syncDuration(s.timeline.durationMs());
        s.timelineView.setViewStartMs(startSeconds * 1000.0);
        return String.format(java.util.Locale.ROOT, "zoom=%.2fx view=%.2f..%.2fs",
                s.timelineView.zoomFactor(), s.timelineView.viewStartMs() / 1000.0, s.timelineView.viewEndMs() / 1000.0);
    }

    /**
     * Drives a real mouse drag on the timeline widget from {@code fromSeconds}
     * to {@code toSeconds} (clip-relative) for {@code camera|speed|time|marker|in|out|scrub|pan}.
     */
    public String timelineDrag(String kindName, double fromSeconds, double toSeconds) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) throw new IllegalStateException("Not watching a Memory clip");
        s.timelineView.syncDuration(s.timeline.durationMs());
        if (w <= 0) init();

        String lower = kindName.toLowerCase(java.util.Locale.ROOT);
        int button = "pan".equals(lower) ? 1 : 0;
        MemoryTimelineWidget.ItemKind kind = MemoryTimelineWidget.parseKind(lower);
        long fromMs = kind == MemoryTimelineWidget.ItemKind.NONE
                ? Math.round(fromSeconds * 1000.0)
                : timeline.resolveItemOffsetMs(s, kind, Math.round(fromSeconds * 1000.0));
        long toMs = Math.round(toSeconds * 1000.0);

        double startX = s.timelineView.msToX(fromMs, timeline.trackX(), timeline.trackW());
        double endX = s.timelineView.msToX(toMs, timeline.trackX(), timeline.trackW());
        double laneY = timeline.laneCenterY(kind);
        MouseButtonInfo info = new MouseButtonInfo(button, 0);
        if (!mouseClicked(new MouseButtonEvent(startX, laneY, info), false)) {
            throw new IllegalStateException("Timeline declined click for " + kindName + " at " + startX + "," + laneY);
        }
        double midX = (startX + endX) * 0.5;
        mouseDragged(new MouseButtonEvent(midX, laneY, info), midX - startX, 0);
        mouseDragged(new MouseButtonEvent(endX, laneY, info), endX - midX, 0);
        mouseReleased(new MouseButtonEvent(endX, laneY, info));
        return String.format(java.util.Locale.ROOT, "drag %s %.2fs->%.2fs (x %.1f->%.1f y %.1f)",
                kindName, fromMs / 1000.0, toMs / 1000.0, startX, endX, laneY);
    }

    /** Drives a real right-click on the timeline item near {@code atSeconds} to remove it. */
    public String timelineRemove(String kindName, double atSeconds) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) throw new IllegalStateException("Not watching a Memory clip");
        s.timelineView.syncDuration(s.timeline.durationMs());
        if (w <= 0) init();

        MemoryTimelineWidget.ItemKind kind = MemoryTimelineWidget.parseKind(kindName);
        if (kind == MemoryTimelineWidget.ItemKind.NONE) throw new IllegalArgumentException("Unknown timeline item " + kindName);
        long itemMs = timeline.resolveItemOffsetMs(s, kind, Math.round(atSeconds * 1000.0));
        double ix = s.timelineView.msToX(itemMs, timeline.trackX(), timeline.trackW());
        double iy = timeline.laneCenterY(kind);
        mouseClicked(new MouseButtonEvent(ix, iy, new MouseButtonInfo(1, 0)), false);
        return String.format(java.util.Locale.ROOT, "remove %s at %.2fs (x %.1f y %.1f)", kindName, itemMs / 1000.0, ix, iy);
    }

    /** GUI coordinates of the timeline item (or scrub time) for parking the pointer during hover captures. */
    public double[] timelineItemCoords(String kindName, double atSeconds) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) throw new IllegalStateException("Not watching a Memory clip");
        s.timelineView.syncDuration(s.timeline.durationMs());
        if (w <= 0) init();

        MemoryTimelineWidget.ItemKind kind = MemoryTimelineWidget.parseKind(kindName);
        long itemMs = kind == MemoryTimelineWidget.ItemKind.NONE
                ? Math.round(atSeconds * 1000.0)
                : timeline.resolveItemOffsetMs(s, kind, Math.round(atSeconds * 1000.0));
        double ix = s.timelineView.msToX(itemMs, timeline.trackX(), timeline.trackW());
        double iy = timeline.laneCenterY(kind);
        return new double[]{ix, iy};
    }

    @Override
    public void removed() {
        timeline.retire();
        super.removed();
    }

    @Override
    public void onClose() {
        NativeUi.setScreen(minecraft, null);
    }
}
