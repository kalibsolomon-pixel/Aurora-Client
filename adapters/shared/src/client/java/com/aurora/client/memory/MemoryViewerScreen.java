package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeKeyboard;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.TooltipPresenter;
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
 * The viewer's controls (Esc while watching a clip, instead of the pause menu).
 * The top line always holds the clip's time, the transport (previous and next
 * marker or keyframe, five seconds back and forward, play and pause) and the
 * speed; below it are the timeline, four tabs (Camera, Look, Edit, Export)
 * with Undo and Redo beside them, and the open tab's controls (more on a narrow
 * window, where a row wraps between whole buttons). The clip keeps playing
 * behind it unless paused.
 *
 * <p>Compact on purpose (owner, 2026-12-10): a short strip at the bottom with
 * small buttons and no title, and the rest of the screen is not dimmed, so
 * the clip stays in view while it is controlled. Leave Clip is not one of the
 * strip's buttons (owner, 2026-12-10): it stands alone above the strip's right
 * end, red, so it is easy to find and hard to hit by mistake; the game's
 * Options sit above its left end. The screen's corners are left to the HUD
 * (Keystrokes sits top-left by default).
 *
 * <p>Cleaned up for clarity (owner, 2026-12-11): toggles read
 * {@code Name: State}, buttons that add something start with Add, every button
 * explains itself (with its key) on hover, and single keyframes, keys and
 * markers are moved by dragging and removed by right-clicking them on the
 * timeline rather than by buttons of their own.
 */
public final class MemoryViewerScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int MAX_WIDTH = 400;
    private static final int GAP = 4;
    private static final int PAD = 6;
    private static final int BUTTON_H = 16;
    private static final int TIMELINE_H = MemoryTimelineWidget.HEIGHT;
    /** Room either side of a label: {@link Button} ellipsizes a label past its width less 20. */
    private static final int LABEL_PAD = 10;
    /** An icon-only button's width. */
    private static final int ICON_W = 20;
    /** Space between the strip and the buttons above it. */
    private static final int LEAVE_GAP = 6;
    private static final String LEAVE = "Leave Clip";
    private static final String OPTIONS = "Options";
    /** The widest speed shown, so the speed buttons stay put while the speed changes. */
    private static final String SPEED_SAMPLE = "Keyed 15.99×";

    private final MemoryTimelineWidget timeline;
    private int x, y, w, h;
    private int leaveY, labelLeft, labelRight, noticeTop;
    /** The top line: where the time may run to, and the speed readout's box. */
    private int timeRoom;
    private ButtonWidget speedButton;
    private ButtonWidget editSave, undoButton, redoButton;
    private MemoryEditStore.Status shownSaveStatus;
    private boolean leaving;
    private ButtonWidget playButton, timeButton, zoomButton;
    private boolean playShowsPlay;

    // Top-line text memoization (zero per-frame string allocations on steady frames).
    private long lastShownTime = Long.MIN_VALUE;
    private boolean lastPrecise;
    private boolean showingPreview, showingSave;
    private MemoryCamera.Mode shownMode;
    private int shownKeys, shownTarget;
    private final Runnable speedKeyAction = act(MemoryKeys::addSpeedKey);
    private final Runnable timeKeyAction = act(MemoryKeys::addTimeKey);
    private ButtonWidget speedKeyButton, timeKeyButton;
    private double nextSpeed;
    private long nextMinute;
    private final Runnable saveRangeAction = act(MemoryViewer::saveRange);
    private final Runnable previewAction = act(() -> MemoryViewer.previewRange(minecraft));
    private long lastDurSec = Long.MIN_VALUE;
    private double lastZoomSpan = Double.NaN;
    private float lastLensFov = Float.NaN;
    private float lastLensRoll = Float.NaN;
    private int lastTimeRoom = -1;
    private Component cachedTime = Component.empty();
    private String lastSpeed = "";

    public MemoryViewerScreen() {
        super(Component.literal("Memory"));
        this.timeline = new MemoryTimelineWidget(() -> {
            if (minecraft != null && NativeUi.screen(minecraft) == this) rebuildWidgets();
        }, (marker, offset) -> NativeUi.setScreen(minecraft, MemoryInputScreen.marker(this, marker, offset)));
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override public boolean isPauseScreen() { return false; }

    /** The groups of controls; the open one is kept while the viewer runs. */
    private enum Tab { CAMERA("Camera"), LOOK("Look"), EDIT("Edit"), EXPORT("Export");
        final String label;
        Tab(String label) { this.label = label; }
    }

    private static Tab tab = Tab.CAMERA;
    private boolean projectView, removingShot, projectWaiting;
    private long projectRevision;

    static MemoryViewerScreen projects() {
        var controls = edit();
        controls.projectView = true;
        MemoryProjects.load();
        return controls;
    }

    static MemoryViewerScreen edit() {
        tab = Tab.EDIT;
        return new MemoryViewerScreen();
    }

    /** Opens the controls on a tab by its label (the acceptance probe). */
    public static MemoryViewerScreen onTab(String label) {
        for (Tab t : Tab.values()) if (t.label.equalsIgnoreCase(label)) tab = t;
        return new MemoryViewerScreen();
    }

    /** One button: its label (also its accessible name), what it does (shown on hover), the action, and whether it is stained. */
    private record Control(String label, String tip, Runnable action, boolean primary, boolean enabled) {
        Control(String label, String tip, Runnable action, boolean primary) {
            this(label, tip, action, primary, true);
        }

        static Control unavailable(String label, String tip) {
            return new Control(label, tip, () -> {}, false, false);
        }

        Control(String label, String tip, Runnable action) {
            this(label, tip, action, false);
        }
    }

    @Override
    protected void init() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) {
            onClose();
            return;
        }
        showingPreview = s.preview != null;
        showingSave = s.savingRange.get();
        shownMode = s.mode;
        shownKeys = s.edits.camera.size();
        shownTarget = s.targetId;
        speedKeyButton = timeKeyButton = null;
        nextSpeed = s.playback.selectedSpeed();
        nextMinute = MemoryVisuals.dayMinute(MemoryVisuals.shownDayTime(s));
        lastSpeed = "";
        int bh = BUTTON_H;
        w = Math.min(MAX_WIDTH, width - 12);
        int left0 = (width - w) / 2 + PAD;
        int inner = w - 2 * PAD;
        // A row too wide for a narrow window wraps between whole buttons, and the strip grows to hold it.
        List<Control[]> lines = new ArrayList<>();
        projectRevision = MemoryProjects.revision();
        projectWaiting = s.visit == null && s.editStore.status() == MemoryEditStore.Status.SAVING;
        for (Control[] r : projectView ? projectRows(s, inner) : tabRows(s)) wrap(r, inner, lines);
        if (!projectView && tab == Tab.EDIT && (!s.attacks.isEmpty() || s.reel.size() > 0)) wrap(reviewRow(s), inner, lines);
        if (!projectView && tab == Tab.EXPORT) wrap(presets(s), inner, lines);
        h = PAD + bh + GAP + TIMELINE_H + GAP + bh + lines.size() * (GAP + bh) + PAD;
        x = (width - w) / 2;
        y = height - h - 4;
        int left = left0;
        timeline.layout(left, timelineY(), inner);

        // Above the strip and apart from it: the game's options on the left, Leave Clip on the right.
        noticeTop = leaveY = y - LEAVE_GAP - bh;
        int optionsW = iconLabelWidth(OPTIONS);
        addRenderableWidget(button(new Control(OPTIONS, "Minecraft's options: render distance, controls and the rest.",
                () -> NativeUi.setScreen(minecraft, NativeUi.optionsScreen(minecraft, this))),
                x, leaveY, optionsW, bh).icon(IconCatalog.glyph("settings")));
        int leaveW = iconLabelWidth(LEAVE);
        labelLeft = x + optionsW + 4;
        labelRight = x + w - leaveW - 4;
        addRenderableWidget(button(new Control(LEAVE, "Stops watching and returns to " + s.back.name() + ".",
                () -> requestLeave(s)), x + w - leaveW, leaveY, leaveW, bh)
                .destructive(true).icon(IconCatalog.glyph("logout")));

        topLine(s, left, y + PAD, inner, bh);

        int tabsTop = timelineY() + TIMELINE_H + GAP;
        tabs(s, left, tabsTop, inner, bh);
        int top = tabsTop + bh + GAP;
        for (Control[] line : lines) {
            row(line, left, top, inner, bh);
            top += bh + GAP;
        }
    }

    /** The open tab's rows of buttons. */
    private Control[][] tabRows(MemoryViewer.Session s) {
        return switch (tab) {
            case CAMERA -> new Control[][]{
                cameras(s),
                new Control[]{
                        playersButton(s),
                        new Control("Pick Target", "The entity under the crosshair becomes who Their View, Follow and Orbit watch; nothing there picks you again (T).",
                                act(() -> MemoryCamera.pickTarget(minecraft))),
                        new Control(hideTargetLabel(s), "Hides the picked target, or shows it again; with no target picked, shows everything hidden (H).",
                                act(() -> MemoryVisuals.toggleTargetHidden(minecraft)), false,
                                s.targetId != Integer.MIN_VALUE || !s.edits.hiddenEntities.isEmpty()),
                },
                new Control[]{
                        new Control("Add Key", "Adds a camera keyframe here: the camera's place, view and field of view (K). Drag one on the timeline to move it; right-click it, or press Delete near it, to remove it.",
                                act(() -> MemoryCamera.addKeyframe(minecraft))),
                        new Control("Clear Path", "Removes every camera keyframe.", act(MemoryCamera::clearKeyframes),
                                false, !s.edits.camera.isEmpty()),
                        new Control("Motion: " + s.interpolation.label, "How new keyframes move on to the next: Smooth eases, Linear is steady, Spline curves through them, Hold stays still and then cuts.",
                                act(MemoryCamera::cycleInterpolation)),
                        new Control("Shake: " + MemoryCamera.shakeLabel(s), "Handheld camera shake on Follow, Orbit and Camera Path; the same every time the clip plays, so exports match.",
                                act(MemoryCamera::cycleShake)),
                },
            };
            case LOOK -> new Control[][]{
                new Control[]{
                        new Control("Time: " + MemoryVisuals.timeLabel(s), "Preview the sky at a preset or exact time. Apply it to the clip or set a key here.",
                                () -> NativeUi.setScreen(minecraft, new MemorySkyScreen(this, s))),
                        new Control("Weather: " + MemoryVisuals.weatherLabel(s), "Shows the clip clear, raining, thundering, or as recorded.",
                                act(MemoryVisuals::cycleWeather)),
                        new Control("Night Vision: " + onOff(s.edits.nightVision), "Lights dark places and night scenes; kept with the clip and in exports.",
                                act(() -> MemoryVisuals.toggleNightVision(minecraft))),
                },
                new Control[]{
                        new Control("Nametags: " + onOff(!s.edits.hideNametags), "Shows or hides every nametag.", act(MemoryVisuals::toggleNametags)),
                        new Control("Players: " + onOff(!s.edits.hideOtherPlayers), "Shows or hides every player but you.", act(MemoryVisuals::toggleOtherPlayers)),
                        new Control("Overlays: " + onOff(s.edits.showOverlays), "Aurora's hitboxes and waypoints in the clip and its exports. Off by default, for clean footage.",
                                act(MemoryVisuals::toggleOverlays)),
                        new Control("Guides: " + onOff(MemoryVisuals.guides()), "Rule-of-thirds lines for framing shots. They never appear in exports.",
                                act(MemoryVisuals::toggleGuides)),
                },
            };
            case EDIT -> new Control[][]{
                new Control[]{
                        new Control("Set In", "Starts the range to save or export here (I). Drag its handle on the timeline to move it.", act(MemoryViewer::setIn)),
                        new Control("Set Out", "Ends the range to save or export here (O). Drag its handle on the timeline to move it.", act(MemoryViewer::setOut)),
                        previewButton(),
                        new Control(showingSave ? "Saving…" : "Save Range", showingSave
                                ? "Writing the selected footage to a new clip."
                                : "Save a new clip with the selected markers. Set In or Out first. A missing end uses the clip boundary.",
                                saveRangeAction, false, !showingSave),
                        new Control("Clear Range", "Forgets the in and out points.", act(MemoryViewer::clearRange)),
                },
                new Control[]{
                        new Control("Add Marker", "Mark this moment (M). Click an added flag to name it, drag to move it or right-click to remove it. Right-click a recorded flag to name it. [ and ] jump between markers.",
                                act(MemoryViewer::addMarker)),
                        new Control(speedKeyLabel(), "Add a speed key here. Click the speed to enter a value or use the arrow keys. Playback and exports ease between keys. Right-click a key to remove it.",
                                speedKeyAction),
                        new Control(timeKeyLabel(), "Add a time key here. Choose the sky with Time on the Look tab. The sky moves forward between keys. Right-click a key to remove it.",
                                timeKeyAction),
                        new Control("Projects", "Collect shots from several clips, save edits and export a reel.",
                                act(() -> { projectView = true; MemoryProjects.load(); })),
                        new Control("Clear Keys", "Removes every speed and time key; the speed and the Time option apply again.",
                                act(MemoryKeys::clearKeys)),
                },
            };
            case EXPORT -> exportRows(s);
        };
    }

    private Control[][] projectRows(MemoryViewer.Session s, int inner) {
        var selected = MemoryProjects.selected();
        boolean ready = MemoryProjects.ready() && !s.loading
                && (s.visit != null || s.editStore.status() != MemoryEditStore.Status.SAVING);
        boolean has = ready && selected != null;
        int index = MemoryProjects.index();
        boolean editing = s.visit != null;
        String name = com.aurora.client.ui.util.AuroraFontRenderer.ellipsize(font, MemoryProjects.label(), inner - 2 * LABEL_PAD, 1);
        String clip = com.aurora.client.ui.util.AuroraFontRenderer.ellipsize(font, MemoryProjects.shotLabel(), inner - 2 * LABEL_PAD, 1);
        return new Control[][]{
                { new Control(name, "Next project. A project keeps its own copies of edits and camera paths.",
                        act(() -> { removingShot = false; MemoryProjects.nextProject(); }), true) },
                { new Control(clip, "Next shot in playback order.",
                        act(() -> { removingShot = false; MemoryProjects.nextShot(); }), false, has) },
                { new Control("New Project", "Start a named project with this scene selection, range or full clip.",
                        () -> NativeUi.setScreen(minecraft, MemoryInputScreen.project(this, s)), false, ready),
                  new Control("Add Shot", "Append the current clip and its edits to this project.",
                        act(() -> MemoryProjects.append(s)), false, has),
                  new Control("Save Shot", "Update the opened shot with your current position, scenes, camera and edits.",
                        act(() -> MemoryProjects.update(s)), false, ready && editing),
                  new Control("Open Shot", "Resume editing the selected shot. Changes stay in this project.",
                        () -> openProject(s, MemoryProjects.Action.EDIT), false, has) },
                { new Control("Earlier", "Move the selected shot one place earlier.", act(() -> MemoryProjects.move(-1)), false, has && index > 0),
                  new Control("Later", "Move the selected shot one place later.", act(() -> MemoryProjects.move(1)), false,
                        has && index + 1 < selected.cuts().size()),
                  new Control(removingShot ? "Confirm removal" : "Remove Shot",
                        "Remove only this shot. Removing the last shot removes its project. Clips are kept.",
                        act(() -> {
                            if (removingShot) MemoryProjects.remove();
                            removingShot = !removingShot;
                        }), false, has) },
                { new Control("Play Reel", "Preview every shot in order.", () -> openProject(s, MemoryProjects.Action.PLAY), false, has),
                  new Control("Export MP4", "Render the whole project using FFmpeg and your current video, audio and HUD settings.",
                        () -> openProject(s, MemoryProjects.Action.EXPORT), true, has) }
        };
    }

    private void openProject(MemoryViewer.Session s, MemoryProjects.Action action) {
        Runnable open = () -> MemoryProjects.open(minecraft, s, action);
        if (s.visit != null && s.projectEdit != s.savedEdit)
            NativeUi.setScreen(minecraft, MemoryConfirmScreen.project(this, s.file, open));
        else if (s.visit == null && (s.editStore.status() == MemoryEditStore.Status.FAILED
                || s.editStore.status() == MemoryEditStore.Status.CONFLICT))
            NativeUi.setScreen(minecraft, MemoryConfirmScreen.unsaved(this, s.file,
                    s.editStore.status() == MemoryEditStore.Status.CONFLICT, open));
        else open.run();
    }

    private Control[] cameras(MemoryViewer.Session s) {
        var modes = MemoryCamera.Mode.values();
        Control[] buttons = new Control[modes.length];
        for (var mode : modes) {
            String tip = switch (mode) {
                case FREE -> "Fly around the scene, even while paused.";
                case THEIR_VIEW -> "See through the target's eyes.";
                case FOLLOW -> "Follow the target from behind. The camera moves closer near walls.";
                case ORBIT -> "Circle the target once every 12 seconds of footage. Pausing holds the shot.";
                case PATH -> "Add at least two camera keys to fly between saved views.";
            };
            boolean available = mode != MemoryCamera.Mode.PATH || s.edits.camera.size() >= 2;
            buttons[mode.ordinal()] = new Control(mode.label, tip + " C cycles cameras during playback.",
                    act(() -> MemoryCamera.set(minecraft, s, mode)), mode == s.mode, available);
        }
        return buttons;
    }

    private Control playersButton(MemoryViewer.Session s) {
        var target = MemoryCamera.target(minecraft, s);
        String name = target == null || target.getId() == s.recordedPlayerId ? "You" : target.getName().getString();
        String title = "Players" + MemoryText.SEPARATOR + name;
        return new Control(MemoryText.fitPartsEllipsizeLastWord(font, title, Math.max(0, Math.min(126, (w - 20) / 3 - 20))),
                "Current target: " + name + ". Open Players to watch through their eyes, follow them or hide them (P).",
                () -> NativeUi.setScreen(minecraft, new MemoryPlayersScreen(this)));
    }

    private String speedKeyLabel() {
        return "+ Speed Key " + MemoryKeys.speedLabel(nextSpeed);
    }

    private String timeKeyLabel() {
        return "+ Time Key " + MemoryVisuals.clockLabel(nextMinute);
    }

    private Control previewButton() {
        return new Control(showingPreview ? "Stop" : "Preview", showingPreview
                ? "Pause the preview here."
                : "Preview selected highlights, or the In to Out range when no scenes are selected.",
                previewAction, showingPreview);
    }

    private Control[] reviewRow(MemoryViewer.Session s) {
        var reel = s.reel;
        return new Control[]{
                new Control("Scene " + (reel.index() + 1) + "/" + reel.size(),
                        "Jump to the next group of confirmed hits with a short lead-in.",
                        act(() -> { if (!s.loading) MemoryViewer.seek(minecraft, reel.next().inMs()); }), false, reel.size() > 0),
                new Control((reel.chosen() ? "Remove" : "Add") + " (" + reel.count() + ")",
                        "Select scenes in this recording. Preview and Export use the selection in time order. Remove all to use In and Out.",
                        act(() -> {
                            if (s.loading) return;
                            if (s.preview != null) MemoryViewer.previewRange(minecraft);
                            reel.toggle(s.timeline.gaps());
                            if (s.visit != null) s.projectEdit++;
                        }), reel.chosen(), reel.index() >= 0),
                new Control("Stats " + onOff(s.showStats),
                        "Show swing reach, fight accuracy and nearby jump timing in the viewer only.",
                        act(() -> s.showStats = !s.showStats), s.showStats)
        };
    }

    private Control[] presets(MemoryViewer.Session s) {
        var cfg = AuroraConfig.get();
        String slot = Integer.toString(s.presetSlot);
        var preset = cfg.memoryPresets.get(slot);
        return new Control[]{
                new Control("Preset " + slot, "Cycle the three camera and export slots for this profile.",
                        act(() -> s.presetSlot = s.presetSlot % 3 + 1)),
                new Control(preset == null ? "Store" : "Replace", "Store camera mode, lens, motion, shake and export settings. Paths stay with the clip.",
                        act(() -> {
                            cfg.memoryPresets.put(slot, new MemoryPreset(s.mode.name(), s.lensFov, s.lensRoll,
                                    s.edits.cameraShake, s.interpolation, cfg.memoryExportFormat, cfg.memoryExportResolution,
                                    cfg.memoryExportFrameRate, cfg.memoryExportQuality, cfg.memoryExportAudio, cfg.memoryExportHud));
                            AuroraConfig.save();
                        })),
                new Control("Use preset", "Apply the selected camera and export settings. Path requires two camera keys.",
                        act(() -> {
                            MemoryCamera.Mode mode;
                            try { mode = MemoryCamera.Mode.valueOf(preset.mode()); }
                            catch (IllegalArgumentException invalid) { return; }
                            if (mode == MemoryCamera.Mode.PATH && s.edits.camera.size() < 2) {
                                MemoryNotices.editorStatus("Add two camera keys first");
                                return;
                            }
                            s.lensFov = preset.fov();
                            s.lensRoll = preset.roll();
                            s.interpolation = preset.interpolation();
                            s.edits.cameraShake = preset.shake();
                            MemoryCamera.set(minecraft, s, mode);
                            MemoryViewer.editsChanged(s, "Preset " + slot);
                            cfg.memoryExportFormat = preset.format();
                            cfg.memoryExportResolution = preset.resolution();
                            cfg.memoryExportFrameRate = preset.rate();
                            cfg.memoryExportQuality = preset.quality();
                            cfg.memoryExportHud = preset.hud();
                            cfg.memoryExportAudio = preset.audio();
                            AuroraConfig.save();
                        }), false, preset != null && preset.valid())
        };
    }

    private Control[][] exportRows(MemoryViewer.Session s) {
        var cfg = AuroraConfig.get();
        var format = cfg.memoryExportFormat;
        var range = s.outputRange();
        Control[] options = format.hasQuality()
                ? new Control[]{formatButton(cfg), resolutionButton(cfg), frameRateButton(cfg),
                    new Control(cfg.memoryExportQuality.label + " Quality", "Higher quality makes larger files.",
                            act(() -> { cfg.memoryExportQuality = cfg.memoryExportQuality.next(); AuroraConfig.save(); }))}
                : new Control[]{formatButton(cfg), resolutionButton(cfg), frameRateButton(cfg)};
        Control sound = format.carriesAudio()
                ? new Control("Game Audio: " + onOff(cfg.memoryExportAudio),
                        "Include Minecraft sounds and music. PNG frames save audio as a separate WAV file.",
                        act(() -> { cfg.memoryExportAudio = !cfg.memoryExportAudio; AuroraConfig.save(); }))
                : Control.unavailable("Silent GIF", "GIF does not support sound. Your audio setting stays the same.");
        boolean window = cfg.memoryExportResolution == null || cfg.memoryExportResolution.isWindow();
        Control hud = window
                ? new Control("Interface: " + onOff(cfg.memoryExportHud),
                        "Include recorded chat, scoreboard, boss bars and titles. Progress moves to the window title.",
                        act(() -> { cfg.memoryExportHud = !cfg.memoryExportHud; AuroraConfig.save(); }))
                : Control.unavailable("Interface: Window only", "Choose Window resolution to include the interface.");
        Control export;
        if (range == null) {
            export = Control.unavailable("No footage selected", "Move In or Out to include recorded footage.");
        } else {
            var plan = new MemoryExportPlan(range.inMs(), range.outMs(), cfg.memoryExportFrameRate.fps,
                    s.playback.selectedSpeed(), s.outputGaps(), s.edits.speedKeys);
            String label = s.reel.range() != null ? "Export " + s.reel.count() + (s.reel.count() == 1 ? " scene" : " scenes") : MemoryViewer.hasRange() ? "Export Range" : "Export Clip";
            String summary = format == MemoryExportPlan.Format.GIF
                    ? MemoryExportPlan.GIF_MAX_WIDTH + " px max · " + MemoryExportPlan.GIF_MAX_FPS + " fps"
                    : (s.edits.speedKeys.isEmpty() ? "" : "~") + plan.frameCount() + " frames";
            String timing = "About " + MemoryTimelineView.formatPrecise(Math.round(plan.frameCount() * 1000.0 / plan.fps()))
                    + (s.edits.speedKeys.isEmpty() ? " at the selected speed." : " with your speed keys.");
            export = new Control(label + MemoryText.SEPARATOR + summary,
                    timing + " Recording pauses are skipped. Esc cancels the export.",
                    () -> MemoryExport.start(minecraft), true);
        }
        return new Control[][]{options, {sound, hud, previewButton()}, {export,
                new Control("Exports Folder", "Open saved videos and image sequences.",
                        () -> MemoryClips.openFolder(this, MemoryExport.directory(),
                                () -> MemoryNotices.record("Couldn’t open the exports folder")))}};
    }

    private int timelineY() {
        return y + PAD + BUTTON_H + GAP;
    }

    /**
     * The top line: the time on the left (drawn each frame), the transport in
     * the middle, and Slower, the speed and Faster on the right. On a narrow
     * window the transport gives way to the speed and the time is shortened.
     */
    private void topLine(MemoryViewer.Session s, int left, int top, int width, int bh) {
        int speedW = font.width(SPEED_SAMPLE) + 20;
        int fasterX = left + width - ICON_W;
        int speedX = fasterX - GAP - speedW;
        int slowerX = speedX - GAP - ICON_W;
        boolean keyed = !s.edits.speedKeys.isEmpty();
        addRenderableWidget(iconButton(new Control("Slower", keyed
                ? "Choose the next slower preset for a key (↓). Existing keys still drive playback."
                : "Choose the next slower preset, down to 0.25× (↓).", act(MemoryViewer::slower)),
                "remove", slowerX, top, bh));
        speedButton = addRenderableWidget(button(new Control(s.playback.speedLabel(),
                "Choose an exact playback speed or set a speed key here.",
                () -> NativeUi.setScreen(minecraft, new MemorySpeedScreen(this, s))), speedX, top, speedW, bh));
        addRenderableWidget(iconButton(new Control("Faster", keyed
                ? "Choose the next faster preset for a key (↑). Existing keys still drive playback."
                : "Choose the next faster preset, up to 16× (↑).", act(MemoryViewer::faster)),
                "add", fasterX, top, bh));

        Control[] transport = {
                new Control("Previous", "Jumps to the marker or keyframe before this moment.", act(() -> MemoryViewer.jumpMoment(minecraft, false))),
                new Control("Back 5 Seconds", "Back five seconds (←).",
                        act(() -> MemoryViewer.seek(minecraft, s.playback.positionMs() - MemoryViewer.SEEK_STEP_MS))),
                new Control("Play or Pause", "Plays or pauses the clip (Enter). Free Camera can still fly while paused. Orbit stops with the clip.", act(MemoryViewer::togglePause)),
                new Control("Forward 5 Seconds", "Forward five seconds (→).",
                        act(() -> MemoryViewer.seek(minecraft, s.playback.positionMs() + MemoryViewer.SEEK_STEP_MS))),
                new Control("Next", "Jumps to the next marker or keyframe.", act(() -> MemoryViewer.jumpMoment(minecraft, true))),
        };
        playShowsPlay = s.playback.paused();
        String[] icons = {"skip_previous", "replay_5", playIcon(playShowsPlay), "forward_5", "skip_next"};
        int groupW = transport.length * ICON_W + (transport.length - 1) * GAP;
        int zoomW = Math.max(font.width("Zoom in"), font.width("99.9×")) + 20;
        int zoomX = slowerX - GAP - zoomW;
        zoomButton = null;
        int transportEnd = slowerX - 2 * GAP;
        if (s.timeline.durationMs() > MemoryTimelineView.MIN_VISIBLE_MS
                && zoomX - GAP - groupW - GAP - left >= font.width("0:00.00") + 20) {
            transportEnd = zoomX - GAP;
            zoomButton = addRenderableWidget(ButtonWidget.semantic(zoomX, top, zoomW, bh, Component.literal("Zoom"),
                    "Zoom around the playhead or show the whole timeline.", () -> {
                        if (s.timelineView.isZoomed()) s.timelineView.reset();
                        else s.timelineView.setZoom(4, s.positionFromStart());
                    }));
        }
        int bx = Math.min(left + (width - groupW) / 2, transportEnd - groupW);
        int clockWidth = Math.max(0, bx - GAP - left);
        boolean showIcon = clockWidth >= font.width("0:00.00 / 0:00.00") + 10 + 2 * (Button.ICON_EM + Button.ICON_GAP);
        timeRoom = Math.max(0, clockWidth - (showIcon ? 10 + 2 * (Button.ICON_EM + Button.ICON_GAP) : 20));
        timeButton = ButtonWidget.semantic(left, top, clockWidth, bh, cachedTime,
                "Jump to time. Type seconds or minutes and seconds.", this::jumpToTime);
        if (showIcon) timeButton.icon(IconCatalog.glyph("schedule"));
        timeButton.tooltip(Component.literal("Jump to time (Ctrl+G). Enter seconds or minutes and seconds."));
        addRenderableWidget(timeButton);
        lastShownTime = Long.MIN_VALUE;
        lastZoomSpan = -1;
        for (int i = 0; i < transport.length; i++) {
            ButtonWidget b = iconButton(transport[i], icons[i], bx, top, bh);
            if (i == 2) playButton = b;
            addRenderableWidget(b);
            bx += ICON_W + GAP;
        }
    }

    /** The tabs, with Undo and Redo at the row's right end: they step through edits made on any tab. */
    private void tabs(MemoryViewer.Session s, int left, int top, int width, int bh) {
        int redoX = left + width - ICON_W;
        int undoX = redoX - GAP - ICON_W;
        int saveX = undoX - GAP - ICON_W;
        Control[] tabs = new Control[Tab.values().length];
        for (Tab t : Tab.values()) tabs[t.ordinal()] = new Control(t.label, null, () -> { projectView = removingShot = false; tab = t; rebuildWidgets(); }, t == tab && !projectView);
        row(tabs, left, top, saveX - 2 * GAP - left, bh);
        editSave = addRenderableWidget(iconButton(new Control("Save edits", "", () -> retry(s)), "save", saveX, top, bh));
        undoButton = addRenderableWidget(iconButton(new Control("Undo", "Step back one change (Ctrl+Z).",
                act(() -> MemoryViewer.undo(true))), "undo", undoX, top, bh));
        redoButton = addRenderableWidget(iconButton(new Control("Redo", "Restore the last undone change (Ctrl+Y).",
                act(() -> MemoryViewer.undo(false))), "redo", redoX, top, bh));
        shownSaveStatus = null;
        editStatus(s);
    }

    private void requestLeave(MemoryViewer.Session s) {
        if (s.visit != null) {
            leaving = MemoryProjects.busy();
            if (leaving) return;
            if (s.projectEdit != s.savedEdit) NativeUi.setScreen(minecraft,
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
            default -> MemoryNotices.editorStatus(editSave.getMessage().getString());
        }
    }

    private void editStatus(MemoryViewer.Session s) {
        undoButton.active = !s.undo.isEmpty();
        redoButton.active = !s.redo.isEmpty();
        var status = s.editStore.status();
        if (s.visit != null) {
            var saved = s.projectEdit == s.savedEdit ? MemoryEditStore.Status.SAVED : MemoryEditStore.Status.CLEAN;
            if (shownSaveStatus != saved) {
                shownSaveStatus = saved;
                saveIcon("save", "Save project shot", "Update this project shot. The source clip stays unchanged.", false);
            }
            editSave.active = MemoryProjects.ready();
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
        editSave.setMessage(Component.literal(label));
        editSave.iconOnly(IconCatalog.glyph(glyph)).destructive(warning);
        editSave.tooltip(Component.literal(label + ". " + hint));
        editSave.active = shownSaveStatus == MemoryEditStore.Status.FAILED || shownSaveStatus == MemoryEditStore.Status.CONFLICT;
    }

    private Control formatButton(AuroraConfig cfg) {
        return new Control(cfg.memoryExportFormat.label,
                "MP4, WebM and GIF need FFmpeg installed on your computer. GIF makes a small looping clip for sharing (no sound, at most 20 fps and 640 px wide). PNG Frames saves every frame as a picture instead.",
                act(() -> { cfg.memoryExportFormat = cfg.memoryExportFormat.next(); AuroraConfig.save(); }));
    }

    private Control resolutionButton(AuroraConfig cfg) {
        MemoryExportPlan.Resolution res = cfg.memoryExportResolution == null
                ? MemoryExportPlan.Resolution.WINDOW : cfg.memoryExportResolution;
        return new Control(res.shortLabel,
                "Export size and orientation (" + res.label + "). Window uses the game window's size; presets render at their own size and aspect ratio.",
                act(() -> { cfg.memoryExportResolution = res.next(); AuroraConfig.save(); }));
    }

    private Control frameRateButton(AuroraConfig cfg) {
        boolean gif = cfg.memoryExportFormat == MemoryExportPlan.Format.GIF;
        return new Control((gif ? "Render: " : "") + cfg.memoryExportFrameRate.label,
                gif ? "Frame rate before conversion. The saved GIF uses 20 fps." : "Frames per second of the exported video.",
                act(() -> { cfg.memoryExportFrameRate = cfg.memoryExportFrameRate.next(); AuroraConfig.save(); }));
    }

    private static String onOff(boolean on) {
        return on ? "On" : "Off";
    }

    /** The play button's icon name: play while paused, pause while playing. */
    private static String playIcon(boolean paused) {
        return paused ? "play_arrow" : "pause";
    }

    /** What Hide Target does now: hide or show the picked target, or with none picked show everything hidden. */
    private static String hideTargetLabel(MemoryViewer.Session s) {
        if (s.targetId != Integer.MIN_VALUE) return s.edits.hiddenEntities.contains(s.targetId) ? "Show Target" : "Hide Target";
        return s.edits.hiddenEntities.isEmpty() ? "Hide Target" : "Show Hidden";
    }

    /** An action that refreshes the labels after it runs. */
    private Runnable act(Runnable action) {
        return () -> {
            action.run();
            if (minecraft != null && NativeUi.screen(minecraft) == this) rebuildWidgets();
        };
    }

    /** A button whose description shows on hover and is read as its hint. */
    private ButtonWidget button(Control c, int bx, int by, int bw, int bh) {
        ButtonWidget b = ButtonWidget.semantic(bx, by, bw, bh, Component.literal(c.label()), null, c.action());
        b.active = c.enabled();
        if (c.tip() != null) b.tooltip(Component.literal(c.tip()));
        return b;
    }

    /** A button showing only the icon named {@code icon}; its label stays its accessible name and leads its hover text. */
    private ButtonWidget iconButton(Control c, String icon, int bx, int by, int bh) {
        ButtonWidget b = button(new Control(c.label(), c.label() + ": " + c.tip(), c.action()), bx, by, ICON_W, bh);
        return b.iconOnly(IconCatalog.glyph(icon));
    }

    /** A button with a leading icon: the label's room is the width less 10 and two icon slots ({@link Button}). */
    private int iconLabelWidth(String label) {
        return font.width(label) + 10 + 2 * (Button.ICON_EM + Button.ICON_GAP);
    }

    /** The width a button needs to show its whole label. */
    private int need(Control c) {
        // Keep the range handles and buttons in place as Preview becomes Stop and back.
        int text = c.action() == previewAction ? Math.max(font.width("Preview"), font.width("Stop")) : font.width(c.label());
        if (c.action() == saveRangeAction) text = Math.max(font.width("Save Range"), font.width("Saving…"));
        if (c.action() == speedKeyAction) text = Math.max(text, font.width("+ Speed Key 15.99×"));
        if (c.action() == timeKeyAction) text = Math.max(text, font.width("+ Time Key 00:00"));
        return text + 2 * LABEL_PAD;
    }

    /**
     * Adds {@code row} to {@code lines}, split into as few lines of nearly
     * equal button counts as fit {@code width}: wrapping falls between whole
     * buttons, so labels keep their words on a narrow window.
     */
    private void wrap(Control[] row, int width, List<Control[]> lines) {
        int n = row.length;
        for (int k = 1; k <= n; k++) {
            List<Control[]> split = new ArrayList<>(k);
            boolean fits = true;
            for (int i = 0, from = 0; i < k; i++) {
                int to = from + (n - from) / (k - i);
                Control[] line = java.util.Arrays.copyOfRange(row, from, to);
                int used = (line.length - 1) * GAP;
                for (Control c : line) used += need(c);
                fits &= used <= width || line.length == 1;
                split.add(line);
                from = to;
            }
            if (fits) {
                lines.addAll(split);
                return;
            }
        }
    }

    /**
     * Lays out a row of buttons, each as wide as its label needs plus an equal
     * share of what is left. When the labels need more than the row has, every
     * button shrinks in proportion and the longest labels end in an ellipsis.
     * A control marked primary is stained.
     */
    private void row(Control[] buttons, int left, int top, int width, int bh) {
        int n = buttons.length;
        int room = width - (n - 1) * GAP;
        int[] need = new int[n];
        int total = 0;
        for (int i = 0; i < n; i++) {
            need[i] = need(buttons[i]);
            total += need[i];
        }
        int spare = room - total;
        int bx = left;
        for (int i = 0; i < n; i++) {
            int bw = i == n - 1 ? left + width - bx
                    : spare >= 0 ? need[i] + spare / n : Math.max(1, need[i] * room / total);
            ButtonWidget b = button(buttons[i], bx, top, bw, bh);
            if (buttons[i].action() == speedKeyAction) speedKeyButton = b;
            if (buttons[i].action() == timeKeyAction) timeKeyButton = b;
            if (buttons[i].primary()) b.glassStyle(Button.GlassStyle.STAINED).primary(true);
            addRenderableWidget(b);
            bx += bw + GAP;
        }
    }

    @Override
    public void tick() {
        super.tick();
        var s = MemoryViewer.session();
        if (s == null) return;
        editStatus(s);
        if (projectView && (projectRevision != MemoryProjects.revision() || projectWaiting !=
                (s.visit == null && s.editStore.status() == MemoryEditStore.Status.SAVING))) {
            removingShot = false;
            rebuildWidgets();
        }
        if (leaving) {
            requestLeave(s);
            return;
        }
        if (tab == Tab.CAMERA && (shownMode != s.mode || shownKeys != s.edits.camera.size()
                || shownTarget != s.targetId)) rebuildWidgets();
        if (tab == Tab.EDIT && showingSave != s.savingRange.get()) rebuildWidgets();
        if ((tab == Tab.EDIT || tab == Tab.EXPORT) && showingPreview != (s.preview != null)) rebuildWidgets();
        if (speedKeyButton != null && nextSpeed != s.playback.selectedSpeed()) {
            nextSpeed = s.playback.selectedSpeed();
            speedKeyButton.setMessage(Component.literal(speedKeyLabel()));
        }
        if (timeKeyButton != null) {
            long minute = MemoryVisuals.dayMinute(MemoryVisuals.shownDayTime(s));
            if (nextMinute != minute) {
                nextMinute = minute;
                timeKeyButton.setMessage(Component.literal(timeKeyLabel()));
            }
        }
    }

    /** Top of the detached buttons in menu coordinates. */
    int overlayTop() { return leaveY; }

    int noticeTop() { return noticeTop; }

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
        int radius = MaterialSurface.WINDOW_RADIUS;
        // The window's glass without its full-screen dim: only the panel's own area closes the pass.
        GlassSurface.beginGlassPass();
        GlassSurface.container(g, x, y, w, h, radius);
        GlassSurface.overlayDimLayer(g, x, y, w, h, radius, 0);
        MaterialSurface.parent(g, x, y, w, h, radius, MaterialSurface.frameInset(radius));

        // Enter pauses with the controls open too: the play button follows without a rebuild.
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
                String fit = MemoryText.fitParts(font, detail, width - 16);
                g.text(font, fit, (width - font.width(fit)) / 2, 4, 0xffffffff, true);
            }
        }
        long durMs = s.timeline.durationMs();
        boolean precise = paused || s.preview != null || scrubMs >= 0;
        long shownTime = precise ? shown / 10L : Math.max(0L, (shown + 500L) / 1000L);
        long durSec = Math.max(0L, (durMs + 500L) / 1000L);
        double viewSpan = s.timelineView.viewSpanMs();
        float lensFov = s.lensFov;
        float lensRoll = s.lensRoll;
        if (shownTime != lastShownTime || precise != lastPrecise || durSec != lastDurSec || viewSpan != lastZoomSpan || timeRoom != lastTimeRoom
                || lensFov != lastLensFov || lensRoll != lastLensRoll) {
            lastShownTime = shownTime;
            lastPrecise = precise;
            lastDurSec = durSec;
            boolean zoomChanged = viewSpan != lastZoomSpan;
            lastZoomSpan = viewSpan;
            lastTimeRoom = timeRoom;
            lastLensFov = lensFov;
            lastLensRoll = lensRoll;

            String zoom = s.timelineView.formatZoom();
            if (zoomButton != null && zoomChanged) {
                String label = zoom.isEmpty() ? "Zoom in" : "Zoom " + zoom;
                int available = zoomButton.getWidth() - 20;
                zoomButton.setMessage(Component.literal(font.width(label) <= available ? label
                        : font.width(zoom) <= available ? zoom : "Reset"));
                zoomButton.tooltip(Component.literal(zoom.isEmpty() ? "Zoom in around the playhead. Scroll over the timeline to fine-tune."
                        : "Timeline zoom " + zoom + ". Click to show the full clip."));
            }
            String lens = MemoryCamera.lensLabel(s);
            String time = MemoryText.playbackTime(font, shown, durMs, precise, timeRoom)
                    + (zoomButton != null || zoom.isEmpty() ? "" : MemoryText.SEPARATOR + "Zoom " + zoom)
                    + (lens.isEmpty() ? "" : MemoryText.SEPARATOR + lens);
            cachedTime = Component.literal(MemoryText.fitParts(font, time, timeRoom));
            timeButton.setMessage(cachedTime);
        }
        String speed = s.playback.speedLabel();
        if (!speed.equals(lastSpeed)) {
            lastSpeed = speed;
            speedButton.setMessage(Component.literal(speed));
        }
        speedButton.active = timeButton.active = !s.loading;

        timeline.layout(x + PAD, timelineY(), w - 2 * PAD);
        MaterialSurface.inset(g, timeline.x(), timeline.y() - 2, timeline.width(), TIMELINE_H + 4, MaterialSurface.FIELD_RADIUS, false);
        timeline.render(g, font, s, y, width, mouseX, mouseY);
        super.extractRenderState(g, mouseX, mouseY, delta);
        timeline.renderOverlay(g, font, s, leaveY, y - LEAVE_GAP, labelLeft, labelRight);
        noticeTop = TooltipPresenter.drawAbove(g, width, height, leaveY);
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

    private void jumpToTime() {
        var session = MemoryViewer.session();
        if (session != null && !session.loading && !timeline.isDragging())
            NativeUi.setScreen(minecraft, MemoryInputScreen.time(this, session));
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE && timeline.cancelDrag()) return true;
        if (event.hasControlDownWithQuirk()) {
            if (event.key() == InputConstants.KEY_S) {
                var s = MemoryViewer.session();
                if (s != null) retry(s);
                return true;
            }
            if (event.key() == InputConstants.KEY_G) {
                jumpToTime();
                return true;
            }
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
        mouseClicked(new MouseButtonEvent(ix, iy, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_RIGHT, 0)), false);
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
