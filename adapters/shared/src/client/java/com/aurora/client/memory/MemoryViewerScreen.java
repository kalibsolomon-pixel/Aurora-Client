package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeKeyboard;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.MemorySettings;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.TooltipPresenter;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The clip editor (Esc while watching a clip, instead of the pause menu). A
 * dock along the bottom holds the time, the transport, the speed and Export
 * over the timeline, whose rows carry their own buttons to add, remove and
 * switch off keys. A panel at the right holds the rest on three pages: Camera,
 * Visuals and Clip. The clip keeps playing behind it unless paused.
 *
 * <p>The dock replaced the compact strip of 2026-12-10 at the owner's request
 * (2026-12-23). It still never dims the clip, both the rows and the panel fold
 * away, and a small window starts with the rows folded. Leave Clip still
 * stands apart above the dock's right end, red, and the screen's left corners
 * are left to the HUD.
 */
public final class MemoryViewerScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int MARGIN = 4, PAD = 7, GAP = 4;
    private static final int BUTTON_H = 16, ICON_W = 20;
    /** Room either side of a label: {@link Button} ellipsizes a label past its width less 20. */
    private static final int LABEL_PAD = 10;
    /** Space between the dock and the buttons above it. */
    private static final int LEAVE_GAP = 6;
    /** Below this height the key rows start folded, so the clip keeps most of the screen. */
    private static final int ROOMY = 280;
    private static final int MINI = 12;
    private static final String LEAVE = "Leave Clip", OPTIONS = "Minecraft Options";
    /** The widest speed shown, so the speed buttons stay put while the speed changes. */
    private static final String SPEED_SAMPLE = "Keyed 15.99×";

    /** The panel's pages; the open one, and what is folded, are kept while the game runs. */
    private enum Page { CAMERA("Camera"), VISUALS("Visuals"), CLIP("Edit"), PROJECT("Projects");
        final String label;
        Page(String label) { this.label = label; }
    }

    private static Page page = Page.CLIP;
    private static boolean panelOpen = true;
    private static Boolean rowsFolded;
    private static final int[] SCROLL = new int[Page.values().length];

    private final MemoryTimelineWidget timeline;
    private final MemoryMenu menu = new MemoryMenu();
    private MemoryRows rows;
    private int x, y, w, h, labelW;
    private int panelX, panelY, panelW, panelH;
    private int leaveY, leaveX, leaveW, optionsW, labelLeft, labelRight, noticeTop;
    private int timeRoom;
    private boolean folded, voices;
    private MemoryEditStore.Status failure;
    private ButtonWidget speedButton, playButton, timeButton;
    private MemoryRows.Icon editSave, zoomIcon;
    private MemoryEditStore.Status shownSaveStatus;
    private String saveGlyph = "save";
    private boolean saveUsable, playShowsPlay, leaving, removingShot;

    // What the rows were built from, to rebuild when it changes underneath them.
    private boolean showingPreview, showingSave, projectWaiting;
    private long projectRevision;

    // Top-line text memoization (zero per-frame string allocations on steady frames).
    private long lastShownTime = Long.MIN_VALUE, lastDurSec = Long.MIN_VALUE;
    private boolean lastPrecise;
    private float lastLensFov = Float.NaN, lastLensRoll = Float.NaN;
    private Component cachedTime = Component.empty();
    private String lastSpeed = "";

    public MemoryViewerScreen() {
        super(Component.literal("Memory"));
        timeline = new MemoryTimelineWidget(new MemoryTimelineWidget.Host() {
            @Override public void edited() { refresh(); }
            @Override public void nameMarker(MemoryInputScreen.MarkerName marker, long offset) {
                NativeUi.setScreen(minecraft, MemoryInputScreen.marker(MemoryViewerScreen.this, marker, offset));
            }
            @Override public void itemMenu(MemoryTimelineWidget.ItemKind kind, int index, double mx, double my) {
                openItemMenu(kind, index, mx, my);
            }
        });
    }

    @Override public boolean parentGlassOnly() { return true; }
    @Override public boolean isPauseScreen() { return false; }

    static MemoryViewerScreen projects() {
        MemoryProjects.load();
        return on(Page.PROJECT);
    }

    static MemoryViewerScreen edit() { return on(Page.CLIP); }

    private static MemoryViewerScreen on(Page next) {
        page = next;
        panelOpen = true;
        return new MemoryViewerScreen();
    }

    /** Opens the editor on a page by its label, or the export window over it (the acceptance probe). */
    public static Screen onTab(String label) {
        String name = label.toLowerCase(java.util.Locale.ROOT);
        if (name.equals("export")) return new MemoryExportScreen(new MemoryViewerScreen());
        return on(switch (name) {
            case "look", "visuals" -> Page.VISUALS;
            case "edit", "clip" -> Page.CLIP;
            case "projects" -> Page.PROJECT;
            default -> Page.CAMERA;
        });
    }

    /** Folds the key rows or opens them (the acceptance probe). */
    public void fold(boolean fold) {
        rowsFolded = fold;
        rebuildWidgets();
    }

    private void refresh() {
        if (minecraft != null && NativeUi.screen(minecraft) == this) rebuildWidgets();
    }

    /** An action that rebuilds the rows after it runs. */
    private Runnable act(Runnable action) {
        return () -> {
            action.run();
            refresh();
        };
    }

    // ---- Layout ----

    @Override
    protected void init() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) {
            onClose();
            return;
        }
        menu.close();
        showingPreview = s.preview != null;
        showingSave = s.savingRange.get();
        projectRevision = MemoryProjects.revision();
        projectWaiting = s.visit == null && s.editStore.status() == MemoryEditStore.Status.SAVING;
        lastSpeed = "";
        lastShownTime = Long.MIN_VALUE;
        folded = rowsFolded == null ? height < ROOMY : rowsFolded;
        voices = !s.voice.isEmpty();

        w = width - 2 * MARGIN;
        x = MARGIN;
        h = PAD + BUTTON_H + GAP + MemoryTimelineWidget.height(folded, voices) + PAD - 1;
        y = height - h - MARGIN;
        int left = x + PAD, inner = w - 2 * PAD;
        boolean wide = inner >= 340;
        int names = 0;
        for (MemoryTrack track : MemoryTrack.values()) names = Math.max(names, AuroraFontRenderer.captionWidth(font, track.label));
        labelW = Math.max(4 * MINI, names + 6 + (wide ? 3 : 1) * MINI) + 4;
        timeline.layout(left + labelW, timelineY(), inner - labelW, folded, voices);

        panelW = Math.min(196, width * 11 / 20);
        panelX = width - MARGIN - panelW;
        panelY = MARGIN;
        panelH = y - MARGIN - panelY;

        header(s, left, y + PAD, inner);
        rowButtons(s, left, wide);

        // Above the dock and apart from it: the game's options on the left, Leave Clip on the right.
        int end = panelOpen ? panelX - MARGIN : x + w;
        noticeTop = leaveY = y - LEAVE_GAP - BUTTON_H;
        leaveW = iconLabelWidth(LEAVE);
        optionsW = iconLabelWidth(OPTIONS);
        boolean named = end - x >= leaveW + optionsW + GAP;
        if (!named) leaveW = optionsW = ICON_W;
        leaveX = end - leaveW;
        var options = addRenderableWidget(button(OPTIONS, "Minecraft's options: render distance, controls and the rest.",
                x, leaveY, optionsW, () -> NativeUi.setScreen(minecraft, NativeUi.optionsScreen(minecraft, this))));
        var leave = addRenderableWidget(button(LEAVE, "Stops watching and returns to " + s.back.name() + ".",
                leaveX, leaveY, leaveW, () -> requestLeave(s)).destructive(true));
        if (named) {
            options.icon(IconCatalog.glyph("settings"));
            leave.icon(IconCatalog.glyph("logout"));
        } else {
            options.iconOnly(IconCatalog.glyph("settings"));
            leave.iconOnly(IconCatalog.glyph("logout"));
        }
        failure = failure(s);
        if (failure != null) {
            boolean conflict = failure == MemoryEditStore.Status.CONFLICT;
            int room = end - x;
            String issue = conflict ? "Edits changed on disk" : "Couldn’t save edits";
            String action = conflict ? "Back up and save" : "Retry";
            String label = issue + " · " + action;
            if (font.width(label) + 20 > room) label = action;
            addRenderableWidget(button(label, issue + ". " + action + " (Ctrl+S). Your footage stays intact.",
                    x, leaveY - BUTTON_H - GAP, room, () -> retry(s)));
        }
        labelLeft = x + optionsW + 4;
        labelRight = end - leaveW - 4;
        rows = null;
        if (panelOpen) panel(s);
    }

    private int timelineY() { return y + PAD + BUTTON_H + GAP; }

    /** The time, the transport in the middle, then the speed, what is folded, and Export. A narrow dock drops the least used first. */
    private void header(MemoryViewer.Session s, int left, int top, int inner) {
        boolean steps = inner >= 400, skips = inner >= 270, named = inner >= 360;
        int right = left + inner;
        int exportW = named ? iconLabelWidth("Export") : ICON_W;
        right -= exportW;
        var export = addRenderableWidget(button("Export", "Choose the video, picture and sound, then export the range, or queue several (Ctrl+E).", right, top, exportW,
                () -> NativeUi.setScreen(minecraft, new MemoryExportScreen(this)))
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
        if (named) export.icon(IconCatalog.glyph("movie"));
        else export.iconOnly(IconCatalog.glyph("movie"));
        right -= GAP + ICON_W;
        addRenderableWidget(icon(panelOpen ? "Hide Panel" : "Show Panel", "Camera, visuals and clip settings.",
                panelOpen ? "right_panel_close" : "right_panel_open", right, top, () -> { panelOpen = !panelOpen; refresh(); }));
        right -= 2 + ICON_W;
        addRenderableWidget(icon(folded ? "Show Rows" : "Fold Rows", folded ? "Gives camera, FOV, speed, time and shake keys a row each."
                : "Puts every key on one row, to see more of the clip.", folded ? "unfold_more" : "unfold_less", right, top,
                () -> { rowsFolded = !folded; refresh(); }));

        int count = skips ? 5 : 3, groupW = count * ICON_W + (count - 1) * 2;
        // Leave the time jump usable even when the longest keyed speed would fill the dock.
        int timeMin = font.width("0:00") + 2 * LABEL_PAD;
        int speedRoom = right - left - groupW - 6 * GAP - timeMin - (steps ? 2 * (ICON_W + 2) : 0);
        int speedW = Math.min(font.width(SPEED_SAMPLE) + 2 * LABEL_PAD, Math.max(38, speedRoom));
        right -= 2 * GAP;
        if (steps) {
            right -= ICON_W;
            addRenderableWidget(icon("Faster", "The next faster speed, up to 16× (↑). While speed keys play, for the next key.", "add", right, top,
                    act(MemoryViewer::faster)));
            right -= 2;
        }
        right -= speedW;
        speedButton = addRenderableWidget(button(s.playback.speedLabel(), "Choose an exact playback speed.", right, top, speedW,
                () -> NativeUi.setScreen(minecraft, new MemorySpeedScreen(this, s))));
        if (steps) {
            right -= 2 + ICON_W;
            addRenderableWidget(icon("Slower", "The next slower speed, down to 0.25× (↓). While speed keys play, for the next key.", "remove", right, top,
                    act(MemoryViewer::slower)));
        }
        right -= 2 * GAP;

        playShowsPlay = s.playback.paused();
        int bx = Math.min(left + (inner - groupW) / 2, right - groupW);
        timeRoom = Math.max(0, Math.min(bx - 2 * GAP - left, font.width("00:00.00 / 00:00.00") + 24)) - 12;
        timeButton = addRenderableWidget(button("Jump to time", "Jump to a time (Ctrl+G). Enter seconds, or minutes and seconds.", left, top, timeRoom + 12, this::jumpToTime));
        if (skips) {
            addRenderableWidget(icon("Previous", "Jumps to the marker or key before this moment.", "skip_previous", bx, top,
                    () -> MemoryViewer.jumpMoment(minecraft, false)));
            bx += ICON_W + 2;
        }
        addRenderableWidget(icon("Back 5 Seconds", "Back five seconds (←).", "replay_5", bx, top, () -> nudge(s, -MemoryViewer.SEEK_STEP_MS)));
        bx += ICON_W + 2;
        playButton = addRenderableWidget(icon("Play or Pause", "Plays or pauses the clip (Space). The free camera still flies while paused.",
                playIcon(playShowsPlay), bx, top, MemoryViewer::togglePause));
        bx += ICON_W + 2;
        addRenderableWidget(icon("Forward 5 Seconds", "Forward five seconds (→).", "forward_5", bx, top, () -> nudge(s, MemoryViewer.SEEK_STEP_MS)));
        if (skips) {
            bx += ICON_W + 2;
            addRenderableWidget(icon("Next", "Jumps to the next marker or key.", "skip_next", bx, top, () -> MemoryViewer.jumpMoment(minecraft, true)));
        }
    }

    private void nudge(MemoryViewer.Session s, long ms) { MemoryViewer.seek(minecraft, s.playback.positionMs() + ms); }

    /** Beside the timeline: history and zoom at the ruler, then each row's own buttons. */
    private void rowButtons(MemoryViewer.Session s, int left, boolean wide) {
        int top = timelineY(), ruler = MemoryTimelineWidget.rulerHeight(), end = left + labelW - 4;
        int step = Math.min(18, (labelW - 4) / 4);
        addRenderableWidget(mini("Undo", "Steps back one change (Ctrl+Z).", left, top, step, ruler, () -> "undo",
                () -> !s.undo.isEmpty(), act(() -> MemoryViewer.undo(true))));
        addRenderableWidget(mini("Redo", "Restores the last undone change (Ctrl+Y).", left + step, top, step, ruler, () -> "redo",
                () -> !s.redo.isEmpty(), act(() -> MemoryViewer.undo(false))));
        editSave = addRenderableWidget(mini("Save edits", "", left + 2 * step, top, step, ruler, () -> saveGlyph, () -> saveUsable, () -> retry(s)));
        zoomIcon = addRenderableWidget(mini("Zoom", "Zooms in around the playhead, or back out to the whole clip. Scroll over the timeline to fine-tune.",
                left + 3 * step, top, step, ruler, () -> s.timelineView.isZoomed() ? "zoom_out_map" : "zoom_in",
                () -> s.timeline.durationMs() > MemoryTimelineView.MIN_VISIBLE_MS, () -> {
                    if (s.timelineView.isZoomed()) s.timelineView.reset();
                    else s.timelineView.setZoom(4, s.positionFromStart());
                }));
        shownSaveStatus = null;
        editStatus(s);

        addRenderableWidget(mini("Add Marker", "Marks this moment (M).", end - MINI, top + timeline.laneY(), MINI, MemoryTimelineWidget.laneHeight(),
                () -> "add", () -> !s.loading, act(MemoryViewer::addMarker)));
        int rowH = MemoryTimelineWidget.rowHeight();
        if (folded) {
            addRenderableWidget(mini("Add Key", "Adds a key of any kind here.", end - MINI, top + timeline.rowY(MemoryTrack.CAMERA), MINI, rowH,
                    () -> "add", () -> !s.loading, () -> {
                        var items = new ArrayList<MemoryMenu.Item>();
                        for (MemoryTrack track : MemoryTrack.values()) items.add(new MemoryMenu.Item(track.label + " Key", () -> addKey(s, track)));
                        menu.open(font, items, end - MINI, top + timeline.rowY(MemoryTrack.CAMERA), 1, rowH, width, height);
                    }));
            return;
        }
        for (MemoryTrack track : MemoryTrack.values()) {
            int ry = top + timeline.rowY(track), rx = end - (wide ? 3 : 1) * MINI;
            addRenderableWidget(mini("Add " + track.label + " Key", addTip(track), rx, ry, MINI, rowH, () -> "add", () -> !s.loading, () -> addKey(s, track)));
            if (!wide) continue;
            addRenderableWidget(mini("Remove " + track.label + " Key", "Removes the key at the playhead.", rx + MINI, ry, MINI, rowH,
                    () -> "remove", () -> MemoryKeys.near(s, track) >= 0, act(() -> MemoryKeys.removeNear(track))));
            addRenderableWidget(mini(track.label + " Keys On or Off", "Switched off, the keys stay but no longer drive the clip.", rx + 2 * MINI, ry, MINI, rowH,
                    () -> s.edits.enabled(track) ? "visibility" : "visibility_off", () -> true, act(() -> MemoryKeys.toggle(track))));
        }
    }

    private static String addTip(MemoryTrack track) {
        return switch (track) {
            case CAMERA -> "Keeps this view: the camera's place, direction and lens (K). Two or more make a path to fly.";
            case FOV -> "Sets the field of view here, to zoom between keys.";
            case SPEED -> "Sets the playback speed here, to ramp between keys.";
            case TIME -> "Sets the time of day here. The sky turns forward between keys.";
            case SHAKE -> "Sets the handheld camera shake here.";
        };
    }

    /** A camera key is the view itself; the other rows ask for the value first. */
    private void addKey(MemoryViewer.Session s, MemoryTrack track) {
        if (track == MemoryTrack.CAMERA) act(() -> MemoryCamera.addKeyframe(minecraft)).run();
        else NativeUi.setScreen(minecraft, MemoryValueScreen.forKey(this, s, track, null));
    }

    // ---- The panel ----

    private void panel(MemoryViewer.Session s) {
        int left = panelX + PAD, inner = panelW - 2 * PAD, top = panelY + PAD;
        if (page == Page.PROJECT) {
            addRenderableWidget(icon("Back", "Back to the clip's settings.", "arrow_back", left, top, act(() -> { page = Page.CLIP; removingShot = false; })));
        } else {
            Page[] pages = {Page.CLIP, Page.CAMERA, Page.VISUALS};
            int need = 0, tx = left;
            for (Page p : pages) need += font.width(p.label);
            int extra = inner - 2 * (pages.length - 1) - need;
            for (int i = 0; i < pages.length; i++) {
                Page p = pages[i];
                int tw = i == pages.length - 1 ? left + inner - tx : font.width(p.label) + extra / pages.length;
                var tab = addRenderableWidget(ButtonWidget.semantic(tx, top, tw, BUTTON_H, Component.literal(p.label), null, act(() -> page = p)));
                if (p == page) tab.glassStyle(Button.GlassStyle.STAINED).primary(true);
                tx += tw + 2;
            }
        }
        top += BUTTON_H + 3;
        rows = new MemoryRows(font, menu, left, inner + 3, this::addRenderableWidget);
        switch (page) {
            case CAMERA -> cameraRows(s);
            case VISUALS -> visualRows(s);
            case CLIP -> clipRows(s);
            case PROJECT -> projectRows(s);
        }
        // No taller than its rows, so a short page leaves more of the clip in view.
        int room = panelY + panelH - PAD + 2 - top, used = Math.min(room, rows.fullHeight());
        panelH -= room - used;
        rows.place(top, used, SCROLL[page.ordinal()]);
    }

    private ButtonWidget small(String label, String tip, Runnable action) { return button(label, tip, 0, 0, 40, act(action)); }

    private ButtonWidget small(String label, String tip, boolean enabled, Runnable action) {
        var b = small(label, tip, action);
        b.active = enabled;
        return b;
    }

    private void cameraRows(MemoryViewer.Session s) {
        rows.choice("View", "Where the clip is seen from (C). Camera Path needs two camera keys.", () -> s.mode.label, () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            for (var mode : MemoryCamera.Mode.values())
                items.add(new MemoryMenu.Item(mode.label, mode == s.mode, mode != MemoryCamera.Mode.PATH || MemoryCamera.pathReady(s),
                        act(() -> MemoryCamera.set(minecraft, s, mode))));
            return items;
        });
        rows.link("Target", "Who Their View, Follow and Orbit watch. Opens the players in range (P).", () -> {
            var target = MemoryCamera.target(minecraft, s);
            return target == null || target.getId() == s.recordedPlayerId ? "You" : target.getName().getString();
        }, () -> NativeUi.setScreen(minecraft, new MemoryPlayersScreen(this)), () -> true);
        rows.buttons(small("Pick Target", "Takes the entity under the crosshair (T). Nothing there picks you again.", () -> MemoryCamera.pickTarget(minecraft)),
                small(hideTargetLabel(s), "Hides the target, or shows it again. With no target, shows everything hidden (H).",
                        s.targetId != Integer.MIN_VALUE || !s.edits.hiddenEntities.isEmpty(), () -> MemoryVisuals.toggleTargetHidden(minecraft)));
        rows.slider("FOV", "Field of view (− and =). Camera keys keep it, and FOV keys replace it.",
                MemoryRows.slider(() -> s.lensFov > 0 ? s.lensFov : minecraft.options.fov().get(), v -> s.lensFov = (float) v,
                        MemoryCamera.MIN_FOV, MemoryCamera.MAX_FOV, 1),
                () -> s.lensFov > 0 ? Integer.toString(Math.round(s.lensFov)) : "Game", null);
        rows.slider("Roll", "Tilts the picture (Z and X). R levels it and resets the FOV.",
                MemoryRows.slider(() -> s.lensRoll, v -> s.lensRoll = (float) v, -MemoryCamera.MAX_ROLL, MemoryCamera.MAX_ROLL, 1),
                () -> Math.round(s.lensRoll) + "°", null);
        rows.heading("Keys");
        rows.choice("Easing", "How new keys move on to the next. Right-click a key to change it later.", () -> s.interpolation.label, () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            for (var mode : MemoryCameraPath.Interpolation.values())
                items.add(new MemoryMenu.Item(mode.label, mode == s.interpolation, () -> s.interpolation = mode));
            return items;
        });
        rows.choice("Shake", "Handheld shake on Follow, Orbit and Camera Path. Shake keys replace it.",
                () -> s.edits.active(MemoryTrack.SHAKE).isEmpty() ? MemoryCamera.shakeLabel(s) : "Keyed", () -> {
                    var items = new ArrayList<MemoryMenu.Item>();
                    for (int i = 0; i < MemoryCameraPath.SHAKE_LABELS.length; i++) {
                        int level = i;
                        items.add(new MemoryMenu.Item(MemoryCameraPath.SHAKE_LABELS[i], i == s.edits.cameraShake, () -> {
                            s.edits.cameraShake = level;
                            MemoryViewer.editsChanged(s, "Camera shake: " + MemoryCamera.shakeLabel(s));
                        }));
                    }
                    return items;
                });
        rows.buttons(small("Add Camera Key", "Keeps this view on the timeline (K).", () -> MemoryCamera.addKeyframe(minecraft)),
                small("Clear Path", "Removes every camera key. Undo brings them back.", !s.edits.camera.isEmpty(), MemoryCamera::clearKeyframes));
        rows.heading("Presets");
        var cfg = AuroraConfig.get();
        var preset = cfg.memoryPresets.get(Integer.toString(s.presetSlot));
        rows.choice("Slot", "Three sets of camera and export settings, kept with your profile.", () -> "Preset " + s.presetSlot, () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            for (int i = 1; i <= 3; i++) {
                int slot = i;
                items.add(new MemoryMenu.Item("Preset " + i + (cfg.memoryPresets.get(Integer.toString(i)) == null ? " (empty)" : ""),
                        i == s.presetSlot, act(() -> s.presetSlot = slot)));
            }
            return items;
        });
        rows.buttons(small("Use", "Applies the preset's camera and export settings.", preset != null && preset.valid(), () -> usePreset(s, preset)),
                small(preset == null ? "Store" : "Replace", "Stores the view, lens, easing, shake and export settings. Keys stay with the clip.", () -> storePreset(s)));
    }

    private static void storePreset(MemoryViewer.Session s) {
        var cfg = AuroraConfig.get();
        cfg.memoryPresets.put(Integer.toString(s.presetSlot), new MemoryPreset(s.mode.name(), s.lensFov, s.lensRoll,
                s.edits.cameraShake, s.interpolation, cfg.memoryExportFormat, cfg.memoryExportResolution,
                cfg.memoryExportFrameRate, cfg.memoryExportQuality, cfg.memoryExportAudio, cfg.memoryExportHud, MemorySettings.export(cfg)));
        AuroraConfig.save();
        MemoryNotices.editorStatus("Preset " + s.presetSlot + " stored");
    }

    private void usePreset(MemoryViewer.Session s, MemoryPreset preset) {
        MemoryCamera.Mode mode;
        try { mode = MemoryCamera.Mode.valueOf(preset.mode()); }
        catch (IllegalArgumentException invalid) { return; }
        if (mode == MemoryCamera.Mode.PATH && !MemoryCamera.pathReady(s)) {
            MemoryNotices.editorStatus("Add two camera keys first");
            return;
        }
        s.lensFov = preset.fov();
        s.lensRoll = preset.roll();
        s.interpolation = preset.interpolation();
        s.edits.cameraShake = preset.shake();
        MemoryCamera.set(minecraft, s, mode);
        MemoryViewer.editsChanged(s, "Preset " + s.presetSlot);
        var cfg = AuroraConfig.get();
        if (preset.export() != null) MemorySettings.use(cfg, preset.export());
        else {
            cfg.memoryExportFormat = preset.format();
            cfg.memoryExportResolution = preset.resolution();
            cfg.memoryExportFrameRate = preset.rate();
            cfg.memoryExportCustomFps = 0;
            cfg.memoryExportQuality = preset.quality();
            cfg.memoryExportHud = preset.hud();
            cfg.memoryExportAudio = preset.audio();
        }
        AuroraConfig.save();
    }

    private void layer(MemoryViewer.Session s, MemoryLayer layer, String tip) {
        rows.toggle(layer.label, tip, () -> !s.edits.hides(layer), () -> MemoryVisuals.toggle(layer));
    }

    private void visualRows(MemoryViewer.Session s) {
        rows.heading("Scene");
        rows.link("Time of Day", "Holds the sky at one time for the whole clip. Time keys replace it.", () -> MemoryVisuals.timeLabel(s),
                () -> NativeUi.setScreen(minecraft, new MemorySkyScreen(this, s)), () -> true);
        rows.choice("Weather", "Shows the clip as recorded, clear, raining or in a storm.", () -> MemoryVisuals.weatherLabel(s), () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            for (int i = 0; i < MemoryVisuals.WEATHERS.length; i++) {
                int choice = i;
                items.add(new MemoryMenu.Item(MemoryVisuals.WEATHER_LABELS[i], MemoryVisuals.WEATHERS[i].equals(s.edits.weather),
                        () -> MemoryVisuals.setWeather(s, choice)));
            }
            return items;
        });
        rows.toggle("Night Vision", "Lights dark places and night scenes.", () -> s.edits.nightVision, () -> MemoryVisuals.toggleNightVision(minecraft));
        layer(s, MemoryLayer.SKY, "The sky, sun, stars and clouds.");
        layer(s, MemoryLayer.FOG, "Distance, water and lava fog.");
        rows.heading("Subjects");
        layer(s, MemoryLayer.BLOCKS, "The world's blocks. Off leaves the players and the sky.");
        layer(s, MemoryLayer.ENTITIES, "Mobs, items, projectiles and everything else that moves, except players.");
        layer(s, MemoryLayer.PLAYERS, "Hide players in the viewer and export. Names in chat and voices can still identify them.");
        rows.toggle("Other Players", "Every player but you.", () -> !s.edits.hideOtherPlayers, MemoryVisuals::toggleOtherPlayers,
                () -> !s.edits.hides(MemoryLayer.PLAYERS));
        rows.link("Player visibility", "Show or hide individuals in both the viewer and export. Chat and voice tracks are separate.",
                () -> "Players", () -> NativeUi.setScreen(minecraft, new MemoryPlayersScreen(this)), () -> true);
        rows.toggle("Nametags", "The names over players and entities.", () -> !s.edits.hideNametags, MemoryVisuals::toggleNametags);
        layer(s, MemoryLayer.PARTICLES, "Hits, potions, explosions and the rest.");
        rows.toggle("Aurora Overlays", "Aurora's hitboxes and waypoints. Off by default, for clean footage.", () -> s.edits.showOverlays, MemoryVisuals::toggleOverlays);
        rows.heading("Recorded interface");
        layer(s, MemoryLayer.CHAT, "Chat recorded in the clip.");
        layer(s, MemoryLayer.BOSS_BAR, "Boss bars recorded in the clip.");
        layer(s, MemoryLayer.TITLES, "Large titles and subtitles.");
        layer(s, MemoryLayer.SCOREBOARD, "The scoreboard at the side.");
        layer(s, MemoryLayer.ACTION_BAR, "Messages above the hotbar.");
        rows.heading("Editor aids · Never exported");
        if (!s.attacks.isEmpty()) rows.toggle("Fight Stats", "Shows swing reach, accuracy and jump timing in the editor.", () -> s.showStats, () -> s.showStats = !s.showStats);
        for (var guide : MemoryVisuals.Guide.values()) rows.toggle(guide.label, guide.tip, () -> MemoryVisuals.shows(guide), () -> MemoryVisuals.toggle(guide));
    }

    private void clipRows(MemoryViewer.Session s) {
        rows.buttons(small("Add Marker", "Mark this moment (M).", MemoryViewer::addMarker),
                button("Keyboard guide", "View shortcuts or choose an action.", 0, 0, 40, () -> shortcuts(s)));
        rows.heading("Trim range");
        rows.buttons(small("Set In", "Starts the range to save or export here (I). Drag its handle to move it.", MemoryViewer::setIn),
                small("Set Out", "Ends the range to save or export here (O). Drag its handle to move it.", MemoryViewer::setOut),
                small("Clear", "Forgets the in and out points.", MemoryViewer.hasRange(), MemoryViewer::clearRange));
        rows.buttons(small(showingPreview ? "Stop" : "Preview", showingPreview ? "Pauses here."
                        : "Plays the selected scenes, or the range when none are selected.", () -> MemoryViewer.previewRange(minecraft)),
                small(showingSave ? "Saving…" : "Save as Clip", "Saves the range as a new clip, with its markers.", !showingSave && MemoryViewer.hasRange(), MemoryViewer::saveRange));
        if (voices) {
            rows.heading("Voices");
            if (s.voice.has(MemoryVoice.Source.MICROPHONE)) rows.slider("Microphone", "How loud your recorded voice plays, here and in exports.",
                    MemoryRows.slider(() -> s.edits.microphoneVolume, v -> s.edits.microphoneVolume = (int) v, 0, MemoryEdits.MAX_VOLUME, 5),
                    () -> s.edits.microphoneVolume + "%", () -> MemoryViewer.editsChanged(s, "Microphone volume " + s.edits.microphoneVolume + "%"));
            if (s.voice.has(MemoryVoice.Source.VOICE_CHAT)) rows.slider("Voice Chat", "How loud other players' voices play, here and in exports.",
                    MemoryRows.slider(() -> s.edits.voiceVolume, v -> s.edits.voiceVolume = (int) v, 0, MemoryEdits.MAX_VOLUME, 5),
                    () -> s.edits.voiceVolume + "%", () -> MemoryViewer.editsChanged(s, "Voice chat volume " + s.edits.voiceVolume + "%"));
        }
        if (!s.attacks.isEmpty() || s.reel.size() > 0) {
            var reel = s.reel;
            rows.heading("Highlights");
            if (reel.size() > 0) rows.buttons(
                    small("Scene " + (reel.index() + 1) + "/" + reel.size(), "Jumps to the next group of confirmed hits.",
                            () -> { if (!s.loading) MemoryViewer.seek(minecraft, reel.next().inMs()); }),
                    small((reel.chosen() ? "Remove" : "Add") + " (" + reel.count() + ")",
                            "Preview and Export use the selected scenes in time order. Remove all to use In and Out.", reel.index() >= 0, () -> {
                                if (s.loading) return;
                                if (s.preview != null) MemoryViewer.previewRange(minecraft);
                                reel.toggle(s.timeline.gaps());
                            }));

        }
        rows.heading("Projects");
        rows.link("Projects", "Collects shots from several clips and exports them as one video.",
                () -> MemoryProjects.selected() == null ? "Open" : MemoryProjects.label(), act(() -> {
                    page = Page.PROJECT;
                    MemoryProjects.load();
                }), () -> true);
    }

    private void shortcuts(MemoryViewer.Session s) {
        menu.open(font, java.util.List.of(
                new MemoryMenu.Item("M · Add marker", act(MemoryViewer::addMarker)),
                new MemoryMenu.Item("I · Set In", act(MemoryViewer::setIn)),
                new MemoryMenu.Item("O · Set Out", act(MemoryViewer::setOut)),
                new MemoryMenu.Item("K · Camera key", act(() -> MemoryCamera.addKeyframe(minecraft))),
                new MemoryMenu.Item("C · Change camera", act(() -> MemoryCamera.cycle(minecraft))),
                new MemoryMenu.Item("Ctrl+G · Jump to time", this::jumpToTime),
                new MemoryMenu.Item("Ctrl+Z · Undo", act(() -> MemoryViewer.undo(true))),
                new MemoryMenu.Item("Ctrl+Shift+Z · Redo", act(() -> MemoryViewer.undo(false))),
                new MemoryMenu.Item("Ctrl+S · Save or retry", () -> retry(s)),
                new MemoryMenu.Item("Ctrl+E · Export", () -> NativeUi.setScreen(minecraft, new MemoryExportScreen(this)))
        ), panelX, panelY, panelW, BUTTON_H, width, height);
    }

    private void projectRows(MemoryViewer.Session s) {
        MemoryProjects.ensureLoaded();
        var selected = MemoryProjects.selected();
        boolean ready = MemoryProjects.ready() && !s.loading && (s.visit != null || s.editStore.status() != MemoryEditStore.Status.SAVING);
        boolean has = ready && selected != null;
        int index = MemoryProjects.index();
        rows.link("Project", "Goes to the next project. A project keeps its own copies of edits and camera paths.", MemoryProjects::label,
                act(() -> { removingShot = false; MemoryProjects.nextProject(); }), () -> true);
        rows.link("Shot", "Goes to the next shot, in playback order.", MemoryProjects::shotLabel,
                act(() -> { removingShot = false; MemoryProjects.nextShot(); }), () -> has);
        rows.buttons(small("New project", "Starts a named project with these scenes, this range or the full clip.", ready,
                () -> NativeUi.setScreen(minecraft, MemoryInputScreen.project(this, s))), small("Add current range as shot", "Keep a reusable shot with its own edits. The source clip stays intact.", has, () -> MemoryProjects.append(s)));
        rows.buttons(small("Open", "Edits the selected shot. Changes stay in this project.", has, () -> openProject(s, MemoryProjects.Action.EDIT)),
                small("Save shot", "Updates the opened shot with your position, scenes, camera and edits.", ready && s.visit != null, () -> MemoryProjects.update(s)));
        rows.buttons(small("Earlier", "Moves the shot one place earlier.", has && index > 0, () -> MemoryProjects.move(-1)),
                small("Later", "Moves the shot one place later.", has && index + 1 < selected.cuts().size(), () -> MemoryProjects.move(1)),
                small(removingShot ? "Confirm" : "Remove", "Removes only this shot. Removing the last one removes the project. Clips are kept.", has, () -> {
                    if (removingShot) MemoryProjects.remove();
                    removingShot = !removingShot;
                }));
        var settings = MemorySettings.projectExport(AuroraConfig.get());
        var tracks = new ArrayList<String>();
        if (settings.gameAudio()) tracks.add("Game");
        if (settings.microphone()) tracks.add("Mic");
        if (settings.voiceChat()) tracks.add("Voice chat");
        rows.heading(tracks.isEmpty() ? "No audio" : "AAC · " + String.join(" + ", tracks));
        var export = small("Export project as MP4", "Combine all shots in one MP4. The AAC mix includes selected tracks where recorded, even if your last single clip was a GIF.",
                has, () -> openProject(s, MemoryProjects.Action.EXPORT));
        export.glassStyle(Button.GlassStyle.STAINED).primary(true);
        rows.buttons(small("Play project", "Plays every shot in order.", has, () -> openProject(s, MemoryProjects.Action.PLAY)), export);
    }

    // ---- Menus on the timeline ----

    private void openItemMenu(MemoryTimelineWidget.ItemKind kind, int index, double mx, double my) {
        var s = MemoryViewer.session();
        if (s == null) return;
        var items = new ArrayList<MemoryMenu.Item>();
        MemoryTrack track = kind.track();
        if (track != null) {
            var picked = List.copyOf(s.selection());
            boolean one = picked.size() == 1;
            var ref = new MemoryEdits.KeyRef(track, index);
            if (one) {
                items.add(new MemoryMenu.Item("Go To", () -> MemoryViewer.seek(minecraft, s.edits.keyTime(track, index))));
                if (track == MemoryTrack.CAMERA) {
                    items.add(new MemoryMenu.Item("Look From Here", act(() -> MemoryCamera.standAt(minecraft, s, index))));
                    items.add(new MemoryMenu.Item("Replace With Current View", act(() -> MemoryCamera.replaceKeyframe(minecraft, s, index))));
                } else items.add(new MemoryMenu.Item("Edit Value", () -> NativeUi.setScreen(minecraft, MemoryValueScreen.forKey(this, s, track, ref))));
            }
            boolean onlyCamera = picked.stream().allMatch(k -> k.track() == MemoryTrack.CAMERA);
            for (var mode : MemoryCameraPath.Interpolation.values()) {
                // A spline curves through space; the other rows would only ease.
                if (mode == MemoryCameraPath.Interpolation.HERMITE && !onlyCamera) continue;
                items.add(new MemoryMenu.Item(mode.label, one && s.edits.interpolation(track, index) == mode, act(() -> MemoryKeys.ease(s, picked, mode))));
            }
            items.add(new MemoryMenu.Item("Copy", () -> MemoryKeys.copy(s, picked)));
            items.add(new MemoryMenu.Item(one ? "Remove" : "Remove " + picked.size() + " Keys", act(() -> MemoryKeys.remove(s, picked))));
        } else if (kind == MemoryTimelineWidget.ItemKind.MARKER) {
            var marker = s.edits.markers.get(index);
            items.add(new MemoryMenu.Item("Go To", () -> MemoryViewer.seek(minecraft, marker.timeMs)));
            items.add(new MemoryMenu.Item("Rename", () -> NativeUi.setScreen(minecraft, MemoryInputScreen.marker(this,
                    MemoryInputScreen.MarkerName.added(marker), marker.timeMs - s.timeline.startMs()))));
            items.add(new MemoryMenu.Item("Remove", act(() -> MemoryViewer.removeMarker(index))));
        } else {
            var flag = s.timeline.markers().get(index);
            items.add(new MemoryMenu.Item("Go To", () -> MemoryViewer.seek(minecraft, flag.timeMs())));
            if (flag.cue() == MemoryTimeline.Cue.RECORDED) items.add(new MemoryMenu.Item("Rename", () -> NativeUi.setScreen(minecraft,
                    MemoryInputScreen.marker(this, MemoryInputScreen.MarkerName.recorded(s.edits, flag), flag.timeMs() - s.timeline.startMs()))));
        }
        menu.open(font, items, (int) mx, (int) my, 1, 1, width, height);
    }

    // ---- Leaving, saving and projects ----

    private void openProject(MemoryViewer.Session s, MemoryProjects.Action action) {
        Runnable open = () -> MemoryProjects.open(minecraft, s, action);
        if (s.visit != null && MemoryProjects.dirty(s))
            NativeUi.setScreen(minecraft, MemoryConfirmScreen.project(this, s.file, open));
        else if (s.visit == null && (s.editStore.status() == MemoryEditStore.Status.FAILED
                || s.editStore.status() == MemoryEditStore.Status.CONFLICT))
            NativeUi.setScreen(minecraft, MemoryConfirmScreen.unsaved(this, s.file,
                    s.editStore.status() == MemoryEditStore.Status.CONFLICT, open));
        else open.run();
    }

    private void requestLeave(MemoryViewer.Session s) {
        if (s.visit != null) {
            leaving = MemoryProjects.busy();
            if (leaving) return;
            if (MemoryProjects.dirty(s)) NativeUi.setScreen(minecraft,
                    MemoryConfirmScreen.project(this, s.file, () -> MemoryViewer.leave(minecraft)));
            else MemoryViewer.leave(minecraft);
            return;
        }
        var status = s.editStore.status();
        leaving = status == MemoryEditStore.Status.SAVING;
        if (leaving) return;
        if (status == MemoryEditStore.Status.FAILED || status == MemoryEditStore.Status.CONFLICT) {
            NativeUi.setScreen(minecraft, MemoryConfirmScreen.unsaved(this, s.file,
                    status == MemoryEditStore.Status.CONFLICT, () -> MemoryViewer.leave(minecraft)));
        } else MemoryViewer.leave(minecraft);
    }

    private static MemoryEditStore.Status failure(MemoryViewer.Session s) {
        if (s.visit != null) return null;
        return switch (s.editStore.status()) {
            case FAILED -> MemoryEditStore.Status.FAILED;
            case CONFLICT -> MemoryEditStore.Status.CONFLICT;
            default -> null;
        };
    }

    private void retry(MemoryViewer.Session s) {
        if (s.visit != null) {
            MemoryProjects.update(s);
            return;
        }
        switch (s.editStore.status()) {
            case FAILED -> MemoryViewer.writeEdits(s, false);
            case CONFLICT -> NativeUi.setScreen(minecraft, MemoryConfirmScreen.backup(this, s.file, () -> {
                MemoryViewer.writeEdits(s, true);
                NativeUi.setScreen(minecraft, this);
            }));
            default -> MemoryNotices.editorStatus(saveLabel);
        }
    }

    private String saveLabel = "";

    private void editStatus(MemoryViewer.Session s) {
        var status = s.editStore.status();
        if (s.visit != null) {
            if (shownSaveStatus != MemoryEditStore.Status.SAVED) {
                shownSaveStatus = MemoryEditStore.Status.SAVED;
                saveIcon("save", "Save project shot", "Updates this project shot. The source clip stays unchanged.", false);
            }
            saveUsable = MemoryProjects.ready();
            return;
        }
        if (shownSaveStatus == status) return;
        shownSaveStatus = status;
        switch (status) {
            case CLEAN -> saveIcon("save", "Autosave on", "Changes save beside the clip. The original recording stays intact.", false);
            case SAVING -> saveIcon("pending", "Saving edits…", "Writing your latest change.", false);
            case SAVED -> saveIcon("check_circle", "Edits saved", "Your latest changes are on disk.", false);
            case BACKED_UP -> saveIcon("check_circle", "Edits saved", "The earlier edits are in a .bak file beside your clip.", false);
            case DAMAGED -> saveIcon("warning", "Damaged edits", "Your first change will back up the old file beside the clip.", true);
            case UNREADABLE -> saveIcon("warning", "Edits unavailable", "Check the edits file and reopen this clip.", true);
            case FAILED -> saveIcon("error", "Retry save", "Check free space and file permissions, then click or press Ctrl+S.", true);
            case CONFLICT -> saveIcon("error", "Edits changed on disk", "Click or press Ctrl+S to back up the disk copy and save your changes.", true);
        }
    }

    private void saveIcon(String glyph, String label, String hint, boolean warning) {
        saveGlyph = glyph;
        saveLabel = label;
        editSave.describe(label, hint, warning);
        saveUsable = shownSaveStatus == MemoryEditStore.Status.FAILED || shownSaveStatus == MemoryEditStore.Status.CONFLICT;
    }

    // ---- Small pieces ----

    private static String playIcon(boolean paused) { return paused ? "play_arrow" : "pause"; }

    /** What Hide Target does now: hide or show the picked target, or with none picked show everything hidden. */
    private static String hideTargetLabel(MemoryViewer.Session s) {
        if (s.targetId != Integer.MIN_VALUE) return s.edits.hiddenEntities.contains(s.targetId) ? "Show Target" : "Hide Target";
        return s.edits.hiddenEntities.isEmpty() ? "Hide Target" : "Show Hidden";
    }

    /** A button whose description shows on hover and is read as its hint. */
    private static ButtonWidget button(String label, String tip, int bx, int by, int bw, Runnable action) {
        ButtonWidget b = ButtonWidget.semantic(bx, by, bw, BUTTON_H, Component.literal(label), null, action);
        if (tip != null) b.tooltip(Component.literal(tip));
        return b;
    }

    /** A button showing only an icon; its label stays its accessible name and leads its hover text. */
    private static ButtonWidget icon(String label, String tip, String glyph, int bx, int by, Runnable action) {
        return button(label, label + ": " + tip, bx, by, ICON_W, action).iconOnly(IconCatalog.glyph(glyph));
    }

    private MemoryRows.Icon mini(String label, String tip, int bx, int by, int bw, int bh, java.util.function.Supplier<String> glyph,
                                 java.util.function.BooleanSupplier enabled, Runnable action) {
        return new MemoryRows.Icon(font, bx, by, bw, bh, 9, label, tip, glyph, enabled, action);
    }

    /** A button with a leading icon: the label's room is the width less 10 and two icon slots ({@link Button}). */
    private int iconLabelWidth(String label) { return font.width(label) + 10 + 2 * (Button.ICON_EM + Button.ICON_GAP); }

    @Override
    public void tick() {
        super.tick();
        var s = MemoryViewer.session();
        if (s == null) return;
        editStatus(s);
        if (leaving) {
            requestLeave(s);
            return;
        }
        if (menu.isOpen()) return;
        boolean stale = page == Page.PROJECT && (projectRevision != MemoryProjects.revision()
                || projectWaiting != (s.visit == null && s.editStore.status() == MemoryEditStore.Status.SAVING));
        if (stale) removingShot = false;
        if (page == Page.CLIP) stale |= showingSave != s.savingRange.get() || showingPreview != (s.preview != null);
        if ((stale || failure != failure(s)) && !timeline.isDragging()) rebuildWidgets();
    }

    /** Top of the detached buttons in menu coordinates. */
    int overlayTop() { return leaveY; }

    int noticeTop() { return noticeTop; }

    // ---- Drawing ----

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        // The clip stays visible behind the controls.
    }

    /** The dock's, the panel's and the lone buttons' glass in one pass, without a window's full-screen dim: only their own areas close it. */
    private void windows(GuiGraphicsExtractor g) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.beginGlassPass();
        GlassSurface.container(g, x, y, w, h, radius);
        if (panelOpen) GlassSurface.container(g, panelX, panelY, panelW, panelH, radius);
        int pill = BUTTON_H / 2;
        GlassSurface.container(g, x, leaveY, optionsW, BUTTON_H, pill);
        GlassSurface.container(g, leaveX, leaveY, leaveW, BUTTON_H, pill);
        GlassSurface.overlayDimLayer(g, x, y, w, h, radius, 0);
        if (panelOpen) GlassSurface.overlayDimLayer(g, panelX, panelY, panelW, panelH, radius, 0);
        MaterialSurface.parent(g, x, y, w, h, radius, MaterialSurface.frameInset(radius));
        if (panelOpen) MaterialSurface.parent(g, panelX, panelY, panelW, panelH, radius, MaterialSurface.frameInset(radius));
        MaterialSurface.parent(g, x, leaveY, optionsW, BUTTON_H, pill, MaterialSurface.frameInset(pill));
        MaterialSurface.parent(g, leaveX, leaveY, leaveW, BUTTON_H, pill, MaterialSurface.frameInset(pill));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) {
            onClose();
            return;
        }
        windows(g);

        // Playback can pause by itself: the play button follows without a rebuild.
        boolean paused = s.playback.paused();
        if (playButton != null && paused != playShowsPlay) {
            playShowsPlay = paused;
            playButton.icon(IconCatalog.glyph(playIcon(paused)));
        }

        long scrubMs = timeline.scrubOffsetMs();
        long shown = scrubMs >= 0 ? scrubMs : s.positionFromStart();
        if (s.showStats && !s.attacks.isEmpty() && leaveY > font.lineHeight + 6) {
            String detail = s.reviewAt(shown + s.timeline.startMs());
            if (!detail.isEmpty()) {
                int room = panelOpen ? panelX : width;
                String fit = MemoryText.fitParts(font, detail, room - 16);
                g.text(font, fit, (room - font.width(fit)) / 2, 4, 0xffffffff, true);
            }
        }
        topLine(s, shown, paused || s.preview != null || scrubMs >= 0);
        speedButton.active = timeButton.active = !s.loading;

        // An open menu covers what is under it, so nothing there lights up.
        int mx = menu.isOpen() ? -1 : mouseX, my = menu.isOpen() ? -1 : mouseY;
        timeline.layout(x + PAD + labelW, timelineY(), w - 2 * PAD - labelW, folded, voices);
        MaterialSurface.inset(g, timeline.x(), timeline.y() - 1, timeline.width(), timeline.height() + 2, MaterialSurface.FIELD_RADIUS, false);
        timeline.render(g, font, s, y, width, mx, my);
        rowNames(g, s);
        if (rows != null) {
            rows.render(g);
            if (page == Page.PROJECT) g.text(font, Page.PROJECT.label, panelX + PAD + ICON_W + 6,
                    AuroraFontRenderer.textY(font, panelY + PAD, BUTTON_H), MaterialSurface.color(ThemeToken.ON_SURFACE), false);
        }
        super.extractRenderState(g, mx, my, delta);
        timeline.renderOverlay(g, font, s, leaveY, y - LEAVE_GAP, labelLeft, labelRight);
        noticeTop = TooltipPresenter.drawAbove(g, width, height, leaveY);
        menu.render(g, font, mouseX, mouseY);
    }

    private void topLine(MemoryViewer.Session s, long shown, boolean precise) {
        long durMs = s.timeline.durationMs(), shownTime = precise ? shown / 10L : Math.max(0L, (shown + 500L) / 1000L);
        long durSec = Math.max(0L, (durMs + 500L) / 1000L);
        if (shownTime != lastShownTime || precise != lastPrecise || durSec != lastDurSec || s.lensFov != lastLensFov || s.lensRoll != lastLensRoll) {
            lastShownTime = shownTime;
            lastPrecise = precise;
            lastDurSec = durSec;
            lastLensFov = s.lensFov;
            lastLensRoll = s.lensRoll;
            String lens = MemoryCamera.lensLabel(s);
            String time = MemoryText.playbackTime(font, shown, durMs, precise, timeRoom) + (lens.isEmpty() ? "" : MemoryText.SEPARATOR + lens);
            cachedTime = Component.literal(MemoryText.fitParts(font, time, timeRoom));
            timeButton.setMessage(cachedTime);
        }
        String speed = s.playback.speedLabel();
        if (!speed.equals(lastSpeed)) {
            lastSpeed = speed;
            speedButton.setMessage(Component.literal(speed));
        }
    }

    private void rowNames(GuiGraphicsExtractor g, MemoryViewer.Session s) {
        int left = x + PAD + 2, top = timelineY();
        int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), off = MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED);
        name(g, "Markers", left, top + timeline.laneY(), MemoryTimelineWidget.laneHeight(), ink);
        if (voices) name(g, "Voices", left, top + timeline.voiceY(), MemoryTimelineWidget.voiceHeight(), ink);
        int rowH = MemoryTimelineWidget.rowHeight();
        if (folded) name(g, "Keys", left, top + timeline.rowY(MemoryTrack.CAMERA), rowH, ink);
        else for (MemoryTrack track : MemoryTrack.values()) name(g, track.label, left, top + timeline.rowY(track), rowH,
                !s.edits.enabled(track) ? off : s.edits.keyCount(track) > 0 ? MaterialSurface.color(ThemeToken.ON_SURFACE) : ink);
    }

    private void name(GuiGraphicsExtractor g, String text, int nx, int ny, int nh, int ink) {
        g.text(font, AuroraFontRenderer.caption(text), nx, AuroraFontRenderer.captionTextY(font, ny, nh), ink, false);
    }

    // ---- Input ----

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (menu.mouseScrolled(vertical)) return true;
        MemoryViewer.Session s = MemoryViewer.session();
        if (s != null && timeline.mouseScrolled(s, minecraft, mouseX, mouseY, horizontal, vertical)) return true;
        if (rows != null && mouseX >= panelX && mouseY >= panelY && mouseY < panelY + panelH && vertical != 0) {
            rows.scroll(vertical);
            SCROLL[page.ordinal()] = rows.first();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (menu.mouseClicked(event.x(), event.y())) return true;
        MemoryViewer.Session s = MemoryViewer.session();
        boolean adds = event.hasControlDownWithQuirk() || event.hasShiftDown();
        if (s != null && timeline.mouseClicked(s, minecraft, event.x(), event.y(), event.button(), doubleClick, adds)) {
            setFocused(null);
            return true;
        }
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
        boolean released = super.mouseReleased(event);
        // A clicked control must not keep the keyboard: Space plays the clip, it does not press the button again.
        setFocused(null);
        return released;
    }

    private void jumpToTime() {
        var session = MemoryViewer.session();
        if (session != null && !session.loading && !timeline.isDragging())
            NativeUi.setScreen(minecraft, MemoryInputScreen.time(this, session));
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (menu.keyPressed(event)) return true;
        if (event.key() == InputConstants.KEY_ESCAPE && timeline.cancelDrag()) return true;
        var s = MemoryViewer.session();
        if (s == null) return super.keyPressed(event);
        if (event.hasControlDownWithQuirk()) {
            Runnable command = switch (event.key()) {
                case InputConstants.KEY_S -> () -> retry(s);
                case InputConstants.KEY_G -> this::jumpToTime;
                case InputConstants.KEY_E -> () -> NativeUi.setScreen(minecraft, new MemoryExportScreen(this));
                case InputConstants.KEY_A -> () -> selectAll(s);
                case InputConstants.KEY_C -> () -> MemoryKeys.copy(s, s.selection());
                case InputConstants.KEY_X -> act(() -> { MemoryKeys.copy(s, s.selection()); MemoryKeys.remove(s, s.selection()); });
                case InputConstants.KEY_V -> act(() -> MemoryKeys.paste(s));
                default -> null;
            };
            if (NativeKeyboard.isUndoKey(event)) command = act(() -> MemoryViewer.undo(!event.hasShiftDown()));
            else if (NativeKeyboard.isRedoKey(event)) command = act(() -> MemoryViewer.undo(false));
            if (command != null) {
                command.run();
                return true;
            }
        }
        if (event.key() == InputConstants.KEY_DELETE || event.key() == InputConstants.KEY_BACKSPACE) {
            act(() -> {
                if (s.selection().isEmpty()) MemoryCamera.removeKeyframe();
                else MemoryKeys.remove(s, s.selection());
            }).run();
            return true;
        }
        if (rows != null && (event.key() == InputConstants.KEY_PAGEDOWN || event.key() == InputConstants.KEY_PAGEUP)) {
            rows.page(event.key() == InputConstants.KEY_PAGEDOWN ? 1 : -1);
            SCROLL[page.ordinal()] = rows.first();
            return true;
        }
        return getFocused() == null && !s.loading && shortcut(s, event.key()) || super.keyPressed(event);
    }

    /** The keys that also work while watching, for when no control has the keyboard. */
    private boolean shortcut(MemoryViewer.Session s, int key) {
        Runnable action = switch (key) {
            case InputConstants.KEY_SPACE, InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> MemoryViewer::togglePause;
            case InputConstants.KEY_LEFT -> () -> nudge(s, -MemoryViewer.SEEK_STEP_MS);
            case InputConstants.KEY_RIGHT -> () -> nudge(s, MemoryViewer.SEEK_STEP_MS);
            case InputConstants.KEY_UP -> act(MemoryViewer::faster);
            case InputConstants.KEY_DOWN -> act(MemoryViewer::slower);
            case InputConstants.KEY_COMMA -> () -> { if (s.playback.paused()) nudge(s, -MemoryViewer.STEP_MS); };
            case InputConstants.KEY_PERIOD -> () -> { if (s.playback.paused()) nudge(s, MemoryViewer.STEP_MS); };
            case InputConstants.KEY_K -> act(() -> MemoryCamera.addKeyframe(minecraft));
            case InputConstants.KEY_M -> act(MemoryViewer::addMarker);
            case InputConstants.KEY_I -> act(MemoryViewer::setIn);
            case InputConstants.KEY_O -> act(MemoryViewer::setOut);
            case InputConstants.KEY_C -> act(() -> MemoryCamera.cycle(minecraft));
            case InputConstants.KEY_T -> act(() -> MemoryCamera.pickTarget(minecraft));
            case InputConstants.KEY_H -> act(() -> MemoryVisuals.toggleTargetHidden(minecraft));
            case InputConstants.KEY_P -> () -> NativeUi.setScreen(minecraft, new MemoryPlayersScreen(this));
            default -> null;
        };
        if (action == null) return false;
        action.run();
        return true;
    }

    private static void selectAll(MemoryViewer.Session s) {
        var all = new ArrayList<MemoryEdits.KeyRef>();
        for (MemoryTrack track : MemoryTrack.values())
            for (int i = 0; i < s.edits.keyCount(track); i++) all.add(new MemoryEdits.KeyRef(track, i));
        s.select(all);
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
     * to {@code toSeconds} (clip-relative) for {@code camera|fov|speed|time|shake|marker|in|out|scrub|pan}.
     */
    public String timelineDrag(String kindName, double fromSeconds, double toSeconds) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) throw new IllegalStateException("Not watching a Memory clip");
        s.timelineView.syncDuration(s.timeline.durationMs());
        if (w <= 0) init();

        String lower = kindName.toLowerCase(java.util.Locale.ROOT);
        int button = "pan".equals(lower) ? InputConstants.MOUSE_BUTTON_MIDDLE : InputConstants.MOUSE_BUTTON_LEFT;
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

    /** Right-clicks the timeline item near {@code atSeconds} and takes Remove from its menu. */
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
        // The menu's last line removes the item.
        mouseClicked(new MouseButtonEvent(ix, iy, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_RIGHT, 0)), false);
        menu.pickLast();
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

    /** Opens the menu of the timeline item near {@code atSeconds}, for a look at it. */
    public void timelineMenu(String kindName, double atSeconds) {
        double[] at = timelineItemCoords(kindName, atSeconds);
        mouseClicked(new MouseButtonEvent(at[0], at[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_RIGHT, 0)), false);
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
