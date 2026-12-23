package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiLayerCache;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * The timeline along the bottom of the screen while a clip plays: state,
 * time, speed, camera mode and the keys. Draws nothing unless a clip is open.
 *
 * <p>Static backdrop, track base and timeline marks are cached in
 * {@link UiLayerCache} rasters and text strings are memoized, keeping steady
 * frames to one live progress fill and zero per-frame string allocations.
 */
public final class MemoryViewerHud {
    /** HUD modules' default backdrop. */
    private static final int BACKDROP = 0x90000000;
    private static final int MAX_WIDTH = 340;
    static final int PAD = 6;
    /** The bar while playing: state, time and progress. */
    private static final int PLAYING_HEIGHT = PAD + 9 + 5 + 3 + PAD;
    /** Paused, it also lists the keys. */
    private static final int PAUSED_HEIGHT = PLAYING_HEIGHT + 4 + 9;
    private static final int MARKS_PAD_X = 3;
    private static final int MARKS_PAD_Y = 4;
    private static final int MARKS_H = 3 + 2 * MARKS_PAD_Y;
    private static final String EXPORT_HINT = "Esc cancels";
    private static final String PAUSED_KEYS = "Esc controls · ←/→ 5 s · ↑/↓ speed · Enter play · C camera · P players · K keyframe · −/= zoom · Z/X roll · R level · ,/. frame · I/O range · M marker · [ ] markers";

    private static UiLayerCache backdropCache;
    private static UiLayerCache marksCache;

    // Text memoization (zero per-frame string allocations when unchanged).
    private static long lastPosition = Long.MIN_VALUE;
    private static long lastDurSec = Long.MIN_VALUE;
    private static String lastState = "";
    private static String lastSpeed = "";
    private static String lastCamera = "";
    private static float lastLensFov = Float.NaN;
    private static float lastLensRoll = Float.NaN;
    private static int lastInner = -1;
    private static long lastHeaderStyle = Long.MIN_VALUE;
    private static String cachedLeftFitted = "";
    private static String cachedRight = "";
    private static int cachedRightW;
    private static MemoryExport.Display lastExport;
    private static String exportStatus, exportOutput, exportDetail;
    private static int exportInner, outputWidth, cancelWidth;
    private static long exportStyle = Long.MIN_VALUE;
    private static String cachedPausedKeys = "";
    private static int cachedHintInner = -1;
    private static String cachedMarker = "";
    private static long cachedHintStyle = Long.MIN_VALUE;

    /** The bar's height now; it only spells out the keys while paused or exporting, to cover less of the clip. */
    static int height(MemoryViewer.Session s) {
        return s.playback.paused() || MemoryExport.active() ? PAUSED_HEIGHT : PLAYING_HEIGHT;
    }

    /** Retires cached GPU textures and clears memoized strings when leaving a clip. */
    static void clearCache() {
        if (backdropCache != null) {
            backdropCache.retire();
            backdropCache = null;
        }
        if (marksCache != null) {
            marksCache.retire();
            marksCache = null;
        }
        lastPosition = Long.MIN_VALUE;
        lastDurSec = Long.MIN_VALUE;
        lastInner = -1;
        lastHeaderStyle = Long.MIN_VALUE;
        cachedHintInner = -1;
        cachedMarker = "";
        lastExport = null;
    }

    private MemoryViewerHud() {}

    public static void renderHud(GuiGraphicsExtractor graphics) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.listener == null) return;
        Minecraft mc = Minecraft.getInstance();
        guides(graphics, mc);
        if (NativeUi.screen(mc) != null) return;
        boolean wasDrawingHud = AuroraFontRenderer.isDrawingHud();
        AuroraFontRenderer.setDrawingHud(true);
        try {
            render(graphics, mc, mc.font, s, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
        } finally {
            AuroraFontRenderer.setDrawingHud(wasDrawingHud);
        }
    }

    /**
     * Framing guides, laid out inside the picture an export would make. Part
     * of the interface, so drawn after an export reads its frame and never in
     * a video.
     */
    private static void guides(GuiGraphicsExtractor g, Minecraft mc) {
        boolean thirds = MemoryVisuals.shows(MemoryVisuals.Guide.THIRDS), center = MemoryVisuals.shows(MemoryVisuals.Guide.CENTER);
        boolean frame = MemoryVisuals.shows(MemoryVisuals.Guide.EXPORT_FRAME);
        if (!thirds && !center && !frame) return;
        int screenW = mc.getWindow().getGuiScaledWidth(), screenH = mc.getWindow().getGuiScaledHeight();
        int x = 0, y = 0, w = screenW, h = screenH;
        if (frame) {
            double aspect = MemoryPathPreview.exportAspect(mc);
            // The picture keeps its height in the world, so a narrower video loses its sides and a wider one gains them.
            w = Math.min(screenW, (int) Math.round(screenH * aspect));
            h = Math.min(screenH, (int) Math.round(screenW / aspect));
            x = (screenW - w) / 2;
            y = (screenH - h) / 2;
            int shade = 0x90000000, edge = 0xB0FFFFFF;
            if (x > 0) {
                RenderUtil.fillLogical(g, 0, 0, x, screenH, shade);
                RenderUtil.fillLogical(g, x + w, 0, screenW, screenH, shade);
                RenderUtil.fillLogical(g, x - 1, 0, x, screenH, edge);
                RenderUtil.fillLogical(g, x + w, 0, x + w + 1, screenH, edge);
            }
            if (y > 0) {
                RenderUtil.fillLogical(g, 0, 0, screenW, y, shade);
                RenderUtil.fillLogical(g, 0, y + h, screenW, screenH, shade);
                RenderUtil.fillLogical(g, 0, y - 1, screenW, y, edge);
                RenderUtil.fillLogical(g, 0, y + h, screenW, y + h + 1, edge);
            }
        }
        int line = 0x55FFFFFF;
        if (thirds) for (int i = 1; i <= 2; i++) {
            int lx = x + w * i / 3, ly = y + h * i / 3;
            RenderUtil.fillLogical(g, lx, y, lx + 1, y + h, line);
            RenderUtil.fillLogical(g, x, ly, x + w, ly + 1, line);
        }
        if (center) {
            int cx = screenW / 2, cy = screenH / 2;
            RenderUtil.fillLogical(g, cx - 6, cy, cx + 7, cy + 1, 0x99FFFFFF);
            RenderUtil.fillLogical(g, cx, cy - 6, cx + 1, cy + 7, 0x99FFFFFF);
        }
    }

    private static void render(GuiGraphicsExtractor g, Minecraft mc, Font font, MemoryViewer.Session s, int screenW, int screenH) {
        int w = Math.min(MAX_WIDTH, screenW - 2 * PAD);
        int h = height(s);
        int x = (screenW - w) / 2;
        int y = screenH - h - PAD;
        int inner = w - 2 * PAD;
        float scale = mc.getWindow().getGuiScale();
        long themeGen = ThemeManager.generation();

        // Cached backdrop + track base (0 live fills on steady frames).
        if (backdropCache == null) backdropCache = new UiLayerCache();
        int physW = Math.max(1, Math.round(w * scale));
        int physH = Math.max(1, Math.round(h * scale));
        backdropCache.ensureSize(physW, physH);
        long backdropVer = themeGen * 31L + w * 131L + h * 17L + Float.floatToRawIntBits(scale);
        if (!backdropCache.isCurrent(backdropVer)) {
            backdropCache.clear();
            RenderUtil.RectSink prev = RenderUtil.beginCapture(backdropCache.sink());
            try {
                RenderUtil.drawRoundedRectAA(g, 0, 0, w, h, AuroraTheme.RADIUS_SMALL, BACKDROP);
                RenderUtil.drawRoundedRectAA(g, PAD, PAD + 9 + 5, inner, 3, AuroraTheme.RADIUS,
                        ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT));
            } finally {
                RenderUtil.endCapture(prev);
            }
            backdropCache.commit(backdropVer);
        }
        backdropCache.blitAt(g, x, y, w, h);

        int text = ThemeManager.color(ThemeToken.ON_SURFACE);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);

        if (MemoryExport.active()) {
            var display = MemoryExport.display(s);
            if (display != null) renderExport(g, font, display, x + PAD, y + PAD, inner, text, secondary);
            return;
        }
        String state = s.loading ? "Loading" : s.playback.paused() ? "Paused" : s.preview != null ? "Preview" : "Playing";
        long posMs = s.positionFromStart();
        long durMs = s.timeline.durationMs();
        boolean precise = s.playback.paused() || s.preview != null;
        long positionKey = precise ? posMs / 10L : Math.max(0L, (posMs + 500L) / 1000L);
        long durSec = Math.max(0L, (durMs + 500L) / 1000L);
        String speed = s.playback.speedLabel();
        String camera = MemoryCamera.label(mc, s);
        float lensFov = s.lensFov;
        float lensRoll = s.lensRoll;

        long headerStyle = AuroraFontRenderer.metricsKey();
        if (positionKey != lastPosition || durSec != lastDurSec || inner != lastInner
                || headerStyle != lastHeaderStyle
                || !state.equals(lastState) || !speed.equals(lastSpeed) || !camera.equals(lastCamera)
                || lensFov != lastLensFov || lensRoll != lastLensRoll) {
            lastPosition = positionKey;
            lastDurSec = durSec;
            lastInner = inner;
            lastHeaderStyle = headerStyle;
            lastState = state;
            lastSpeed = speed;
            lastCamera = camera;
            lastLensFov = lensFov;
            lastLensRoll = lensRoll;

            String lens = MemoryCamera.lensLabel(s);
            cachedRight = speed + "  " + camera + (lens.isEmpty() ? "" : "  " + lens);
            cachedRightW = font.width(cachedRight);
            int room = Math.max(0, inner - cachedRightW - 8);
            String prefix = state + MemoryText.SEPARATOR;
            String left = prefix + MemoryText.playbackTime(font, posMs, durMs, precise, room - font.width(prefix));
            cachedLeftFitted = MemoryText.fitParts(font, left, room);
        }

        g.text(font, cachedLeftFitted, x + PAD, y + PAD, text, false);
        g.text(font, cachedRight, x + w - PAD - cachedRightW, y + PAD, secondary, false);

        int trackY = y + PAD + 9 + 5;
        float progress = durMs <= 0 ? 1f : Math.max(0f, Math.min(1f, (float) posMs / durMs));
        if (progress > 0) {
            RenderUtil.drawRoundedRectAA(g, x + PAD, trackY, inner * progress, 3, AuroraTheme.RADIUS,
                    ThemeManager.color(ThemeToken.ACCENT));
        }

        // Cached timeline marks (range band, cuts, keys, markers) -> 1 blit instead of O(n) fills.
        if (hasAnyMarks(s)) {
            int marksLogicalW = inner + 2 * MARKS_PAD_X;
            if (marksCache == null) marksCache = new UiLayerCache();
            marksCache.ensureSize(Math.max(1, Math.round(marksLogicalW * scale)), Math.max(1, Math.round(MARKS_H * scale)));
            long marksVer = marksVersion(s, inner, themeGen, scale);
            if (!marksCache.isCurrent(marksVer)) {
                marksCache.clear();
                RenderUtil.RectSink prev = RenderUtil.beginCapture(marksCache.sink());
                try {
                    MemoryTimelineMarks.draw(g, s, MARKS_PAD_X, MARKS_PAD_Y, inner, 3, 2);
                } finally {
                    RenderUtil.endCapture(prev);
                }
                marksCache.commit(marksVer);
            }
            marksCache.blitAt(g, x + PAD - MARKS_PAD_X, trackY - MARKS_PAD_Y, marksLogicalW, MARKS_H);
        }

        if (s.playback.paused()) {
            String marker = s.pausedMarker();
            long style = AuroraFontRenderer.metricsKey();
            if (cachedHintInner != inner || !marker.equals(cachedMarker) || cachedHintStyle != style) {
                cachedMarker = marker;
                cachedHintInner = inner;
                cachedHintStyle = style;
                String hint = marker.isEmpty() ? PAUSED_KEYS
                        : marker + MemoryText.SEPARATOR + "[ ] markers · Esc controls · Enter play";
                cachedPausedKeys = MemoryText.fitParts(font, hint, inner);
            }
            g.text(font, cachedPausedKeys, x + PAD, trackY + 3 + 4, secondary, false);
        }
    }

    private static void renderExport(GuiGraphicsExtractor g, Font font, MemoryExport.Display display,
                                     int x, int y, int inner, int text, int secondary) {
        long style = AuroraFontRenderer.metricsKey();
        if (lastExport != display || exportInner != inner || exportStyle != style) {
            lastExport = display;
            exportInner = inner;
            exportStyle = style;
            exportStatus = MemoryText.fitParts(font, display.status(), inner);
            int room = inner - font.width(exportStatus) - 8;
            exportOutput = room > 0 ? MemoryText.fitParts(font, display.output(), room) : "";
            outputWidth = font.width(exportOutput);
            cancelWidth = display.cancellable() ? font.width(EXPORT_HINT) : 0;
            exportDetail = MemoryText.fitParts(font, display.detail(), Math.max(0, inner - cancelWidth - 8));
        }
        g.text(font, exportStatus, x, y, text, false);
        g.text(font, exportOutput, x + inner - outputWidth, y, secondary, false);
        int track = y + 14;
        if (display.progress() > 0)
            RenderUtil.drawRoundedRectAA(g, x, track, inner * display.progress(), 3, AuroraTheme.RADIUS,
                    ThemeManager.color(ThemeToken.ACCENT));
        g.text(font, exportDetail, x, track + 7, secondary, false);
        if (cancelWidth > 0) g.text(font, EXPORT_HINT, x + inner - cancelWidth, track + 7, text, false);
    }

    private static boolean hasAnyMarks(MemoryViewer.Session s) {
        return s.edits.inMs >= 0 || s.edits.outMs >= 0
                || !s.timeline.gaps().isEmpty()
                || !s.timeline.markers().isEmpty()
                || !s.edits.markers.isEmpty()
                || java.util.Arrays.stream(MemoryTrack.values()).anyMatch(track -> s.edits.keyCount(track) > 0);
    }

    private static long marksVersion(MemoryViewer.Session s, int inner, long themeGen, float scale) {
        long h = themeGen;
        h = h * 31L + inner;
        h = h * 31L + Float.floatToRawIntBits(scale);
        h = h * 31L + System.identityHashCode(s);
        h = h * 31L + System.identityHashCode(s.editsJson);
        h = h * 31L + s.timeline.gaps().size();
        h = h * 31L + s.timeline.markers().size();
        return h;
    }
}
