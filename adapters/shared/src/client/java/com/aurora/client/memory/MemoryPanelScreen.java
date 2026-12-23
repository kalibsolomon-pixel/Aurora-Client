package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.MemoryFeature;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Memory from the pause menu: start, pause or stop a recording, save a clip
 * of the last few minutes, add a marker, or open the library.
 */
public final class MemoryPanelScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int GAP = 6;
    private static final int[] LENGTHS = {0, 15, 30, 60};
    private static final int FROM_MARKER = LENGTHS.length;
    private final ButtonWidget[] choices = new ButtonWidget[FROM_MARKER + 1];
    private int selected;
    private final long openedAt;
    private boolean saving, markedAtPause;
    private final Screen parent;
    private int x, y, w, h;
    private ButtonWidget clip;
    private boolean checking;
    private boolean active, paused, playing;
    private int ticks;
    private String length, detail, recording;
    private float fraction;

    public MemoryPanelScreen(Screen parent) {
        this(parent, MemoryRecorder.BUFFER.lastTimeMs());
    }

    private MemoryPanelScreen(Screen parent, long openedAt) {
        super(Component.literal("Memory"));
        this.parent = parent;
        this.openedAt = openedAt;
    }

    /** A Memory icon in the pause menu's top-left corner while Memory is on (vanilla toasts use the top right). */
    public static void register() {
        net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof net.minecraft.client.gui.screens.PauseScreen) || !AuroraConfig.get().memoryEnabled) return;
            long pauseTime = MemoryRecorder.BUFFER.lastTimeMs();
            int size = 20;
            com.aurora.client.adapter.NativeFabric.addWidget(screen,
                    com.aurora.client.ui.component.IconButton.glyph(8, 8, size, Component.literal("Memory"),
                            () -> com.aurora.client.screen.IconCatalog.glyph("video_library"),
                            () -> NativeUi.setScreen(client, new MemoryPanelScreen(screen, pauseTime))));
        });
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override
    protected void init() {
        var frame = UiDensity.window(width, height);
        w = frame.width();
        h = Math.min(frame.height(), 222);
        x = frame.x();
        y = (height - h) / 2;
        int left = x + UiDensity.FRAME_EDGE;
        int inner = w - 2 * UiDensity.FRAME_EDGE;
        int bh = UiDensity.HEADER_BUTTON_H;
        int top = y + UiDensity.headerTop(bh);
        int done = left + inner - UiDensity.HEADER_BUTTON_W;
        int libraryW = font.width("Library") + 14 + 2 * (Button.ICON_EM + Button.ICON_GAP);
        addRenderableWidget(ButtonWidget.semantic(done - GAP - libraryW, top, libraryW, bh,
                Component.literal("Library"), "Browse your clips and recordings.",
                () -> NativeUi.setScreen(minecraft, new MemoryLibraryScreen(this))).icon(IconCatalog.glyph("video_library")));
        addRenderableWidget(ButtonWidget.semantic(done - 2 * GAP - libraryW - 24, top, 24, bh,
                Component.literal("Voice Recording"), "Record your microphone and voice chat.",
                () -> NativeUi.setScreen(minecraft, new MemoryVoiceScreen(this)))
                .iconOnly(IconCatalog.glyph(AuroraConfig.get().memoryMicrophone ? "mic" : "mic_off")));
        addRenderableWidget(ButtonWidget.semantic(done, top, UiDensity.HEADER_BUTTON_W, bh,
                Component.literal("Done"), "Back to the game menu.", this::onClose)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));

        checking = MemoryRecording.checking();
        active = MemoryRecording.active();
        paused = MemoryRecording.paused();
        playing = MemoryRecorder.playing();
        int half = (inner - GAP) / 2;
        int bottom = y + h - UiDensity.FRAME_EDGE - bh;
        int actions = bottom - 54;
        int markerW = Math.min(inner / 3, Math.max(inner / choices.length, font.width("From marker") + 20));
        int step = (inner - markerW) / FROM_MARKER;
        for (int i = 0; i < choices.length; i++) {
            int choice = i, seconds = i == FROM_MARKER ? 0 : LENGTHS[i];
            int bx = left + i * step, bw = i + 1 == choices.length ? left + inner - bx : step - GAP;
            String label = i == FROM_MARKER ? "From marker" : seconds == 0 ? "Default" : seconds + " s";
            String hint = i == FROM_MARKER ? "Save from the latest marker still in the buffer. Add a marker and play on to make footage available."
                    : seconds == 0 ? "Use the same buffer as your Save Clip key."
                    : "Save up to the last " + seconds + " seconds for this clip only.";
            choices[i] = addRenderableWidget(ButtonWidget.semantic(bx, actions - bh - GAP, bw, bh,
                    Component.literal(label), hint, () -> select(choice)));
        }
        clip = addRenderableWidget(ButtonWidget.semantic(left, actions, half, bh,
                Component.literal("Save Clip"), "Save the selected footage. Your clip key keeps its usual length.",
                this::saveClip).icon(IconCatalog.glyph("movie")));
        addRenderableWidget(ButtonWidget.semantic(left + half + GAP, actions, inner - half - GAP, bh,
                Component.literal("Add Marker"), "Mark this moment on the clip timeline.",
                () -> {
                    MemoryFeature.addMarker();
                    if (minecraft.isPaused()) markedAtPause = true;
                    refresh();
                }).icon(IconCatalog.glyph("bookmark"))).active = playing;
        addRenderableWidget(ButtonWidget.semantic(left, bottom, half, bh,
                Component.literal(MemoryRecording.checking() ? "Cancel Start" : active ? "Stop Recording" : "Start Recording"),
                checking ? "Cancel the storage check." : active ? "Stop and save this recording." : "Save a full session to disk until you stop.",
                () -> { MemoryRecording.toggle(minecraft); rebuildWidgets(); })
                .destructive(active)).active = active || playing;
        addRenderableWidget(ButtonWidget.semantic(left + half + GAP, bottom, inner - half - GAP, bh,
                Component.literal(paused ? "Resume Recording" : "Pause Recording"),
                paused ? "Continue from a new keyframe." : "Skip the paused time during playback.",
                () -> { MemoryRecording.togglePause(); rebuildWidgets(); })).active = active;
        select(selected);
    }

    private void select(int choice) {
        selected = choice;
        for (int i = 0; i < choices.length; i++) {
            boolean on = i == choice;
            choices[i].primary(on).glassStyle(on ? Button.GlassStyle.STAINED : Button.GlassStyle.NEUTRAL);
        }
        refresh();
    }

    /** Integrated servers still send housekeeping packets while the pause menu is open. */
    private long throughMs() {
        return minecraft.isPaused() ? openedAt : Long.MAX_VALUE;
    }

    private void saveClip() {
        if (saving) return;
        saving = true;
        refresh();
        MemoryClips.saveWindow(minecraft, targetMs(), selected != 0, selected == FROM_MARKER, throughMs(), markedAtPause, saved -> {
            saving = false;
            select(saved ? 0 : selected);
        });
    }

    private long targetMs() {
        return (selected == 0 || selected == FROM_MARKER ? AuroraConfig.get().memoryLengthSeconds : LENGTHS[selected]) * 1000L;
    }

    private void refresh() {
        var cfg = AuroraConfig.get();
        long target = targetMs();
        long through = throughMs();
        boolean fromMarker = selected == FROM_MARKER;
        long marked = MemoryRecorder.BUFFER.sinceMarkerMs(through);
        var preview = MemoryRecorder.BUFFER.preview(fromMarker ? Long.MAX_VALUE : target, selected != 0 && !fromMarker, through);
        for (var choice : choices) choice.active = cfg.memoryEnabled && !saving;
        choices[FROM_MARKER].active &= marked > 0;
        clip.active = !saving && cfg.memoryEnabled && (fromMarker ? marked > 0 : preview.ready() && preview.durationMs() > 0);
        fraction = fromMarker ? Math.min(1f, marked / (float) Math.max(1, preview.durationMs()))
                : Math.min(1f, preview.durationMs() / (float) Math.max(1, target));
        length = saving ? "Saving clip…"
                : fromMarker ? marked > 0 ? "From marker" + MemoryText.SEPARATOR + MemoryTimelineView.formatPrecise(marked) : "Marker unavailable"
                : (selected == 0 ? "Clip buffer" : "Next clip") + MemoryText.SEPARATOR
                    + MemoryNotices.duration(preview.durationMs()) + " available";
        detail = !cfg.memoryEnabled ? "Turn on Memory in Aurora settings."
                : MemoryRecorder.waitingForNextSession() ? "Clips start when you next join a world."
                : fromMarker ? marked > 0 ? "Highlighted footage" + MemoryText.SEPARATOR
                    + MemoryTimelineView.formatPrecise(preview.durationMs()) + " buffered" + MemoryText.SEPARATOR
                    + MemoryLibrary.formatSize(preview.bytes()) + " in RAM"
                    : "Add a marker and play on, or choose another length."
                : !preview.ready() ? "Preparing the first frame…"
                : (selected == 0 ? "Target " : "This save only · Up to ") + MemoryNotices.duration(target) + MemoryText.SEPARATOR
                    + MemoryLibrary.formatSize(preview.bytes()) + " of " + cfg.memoryBufferMb + " MB RAM";
        if (MemoryRecording.checking()) recording = "Checking storage";
        else if (MemoryRecording.preparing()) {
            recording = (MemoryCapture.waitingForFrame() ? "Finishing previous frame " : "Preparing ")
                    + MemoryCapture.preparationPercent() + "%"
                    + (minecraft.isPaused() ? MemoryText.SEPARATOR + "Return to the game to continue" : "");
        } else {
            recording = active ? (paused ? "Paused" : "Recording") + MemoryText.SEPARATOR
                    + MemoryNotices.elapsed(MemoryRecording.elapsedMs()) : "Full recording";
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (minecraft != null && minecraft.level == null) { onClose(); return; }
        if (checking != MemoryRecording.checking() || active != MemoryRecording.active() || paused != MemoryRecording.paused()
                || playing != MemoryRecorder.playing()) rebuildWidgets();
        else if (++ticks % 5 == 0) refresh();
    }

    @Override public Component getNarrationMessage() {
        return Component.literal("Memory. " + length + ". " + detail + ". " + recording);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        int left = x + UiDensity.FRAME_EDGE, inner = w - 2 * UiDensity.FRAME_EDGE;
        int ink = ThemeManager.color(ThemeToken.ON_SURFACE);
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);
        g.text(font, AuroraFontRenderer.role(title.getString(), AuroraFontRenderer.Role.TITLE), x + UiDensity.TITLE_X,
                AuroraFontRenderer.roleTextY(font, y + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                ink, false);
        int top = y + UiDensity.HEADER + 8;
        int bottom = y + h - UiDensity.FRAME_EDGE - UiDensity.HEADER_BUTTON_H;
        int boxH = bottom - 54 - UiDensity.HEADER_BUTTON_H - 2 * GAP - top;
        MaterialSurface.inset(g, left, top, inner, boxH, MaterialSurface.FIELD_RADIUS, false);
        int tx = left + 8, tw = inner - 16;
        var heading = AuroraFontRenderer.Role.HEADING;
        g.text(font, AuroraFontRenderer.role(AuroraFontRenderer.ellipsizeRole(font, length, tw, heading), heading),
                tx, top + 7, ink, false);
        int bar = top + boxH / 2 - 2;
        RenderUtil.drawRoundedRectAA(g, tx, bar, tw, 4, AuroraTheme.RADIUS_SMALL, ThemeManager.withAlpha(ink, 0x30));
        if (fraction > 0) {
            float span = Math.max(1, tw * fraction);
            float start = selected == FROM_MARKER ? tx + tw - span : tx;
            RenderUtil.drawRoundedRectAA(g, start, bar, span, 4, AuroraTheme.RADIUS_SMALL, ThemeManager.color(ThemeToken.ACCENT));
            if (selected == FROM_MARKER) {
                float flag = Math.clamp(start, tx + 1f, tx + tw - 2f);
                RenderUtil.drawRoundedRectAA(g, flag - 1, bar - 4, 2, 11, AuroraTheme.RADIUS_SMALL, ink);
                RenderUtil.drawRoundedRectAA(g, flag - 3, bar - 4, 6, 2, AuroraTheme.RADIUS_SMALL, ink);
            }
        }
        g.text(font, AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, detail, tw)), tx,
                AuroraFontRenderer.captionY(font, top + boxH - 15, -1),
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        int rx = x + UiDensity.TITLE_X;
        if (active) {
            RenderUtil.drawRoundedRectAA(g, rx, bottom - 14, 6, 6, AuroraTheme.RADIUS_SMALL,
                    ThemeManager.color(paused || MemoryRecording.preparing() ? ThemeToken.SEMANTIC_WARNING : ThemeToken.SEMANTIC_ERROR));
            rx += 11;
        }
        var role = AuroraFontRenderer.Role.HEADING;
        g.text(font, AuroraFontRenderer.role(AuroraFontRenderer.ellipsizeRole(font, recording,
                left + inner - rx, role), role), rx, bottom - 16, ink, false);
        super.extractRenderState(g, mx, my, delta);
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }

    @Override public boolean isPauseScreen() { return true; }
}
