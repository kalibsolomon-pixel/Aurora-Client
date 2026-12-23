package com.aurora.client.memory;

import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.TooltipPresenter;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiLayerCache;
import com.aurora.client.util.AuroraKey;
import com.aurora.client.util.AuroraTheme;
import com.aurora.client.util.KeyCombo;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * The editor's timeline in {@link MemoryViewerScreen} (ADR 0012), drawn right
 * of a column the screen fills with row names and buttons: a ruler with the
 * playhead's handle, a lane for the range, cuts and markers, one for recorded
 * voices when the clip has any, a row of keys per {@link MemoryTrack}, and a
 * strip for the zoomed view. Folded, one row holds every key.
 *
 * <p>The ruler and marker lane scrub, seeking on release. Keys are picked by
 * clicking (Ctrl or Shift for more), by dragging a box over the rows, or all
 * at once, and move, copy and go together. A key's shape says how it moves on
 * to the next: a circle eases, a diamond is steady, a square holds.
 */
final class MemoryTimelineWidget {
    private static final int SIDE_PAD = 5;
    private static final int RULER_H = 13, TRACK_H = 9, VOICE_H = 9, ROW_H = 12, OVERVIEW_H = 4;
    private static final int TRACK_Y = RULER_H + 1;
    private static final float KEY_SIZE = 6f;

    private static final float PICK_RADIUS_PX = 6f;
    private static final float UNSET_HANDLE_RADIUS_PX = 5f;
    private static final double DRAG_THRESHOLD_PX = 3.0;
    private static final double WHEEL_ZOOM_STEP = 1.35;
    private static final double WHEEL_PAN_FRACTION = 0.15;
    private static final int PILL_PAD_X = 5, PILL_PAD_Y = 2;

    enum ItemKind {
        NONE, IN_HANDLE, OUT_HANDLE, MARKER, RECORDED_MARKER, CAMERA_KEY, FOV_KEY, SPEED_KEY, TIME_KEY, SHAKE_KEY, OVERVIEW;

        MemoryTrack track() {
            return switch (this) {
                case CAMERA_KEY -> MemoryTrack.CAMERA;
                case FOV_KEY -> MemoryTrack.FOV;
                case SPEED_KEY -> MemoryTrack.SPEED;
                case TIME_KEY -> MemoryTrack.TIME;
                case SHAKE_KEY -> MemoryTrack.SHAKE;
                default -> null;
            };
        }

        static ItemKind of(MemoryTrack track) {
            return switch (track) {
                case CAMERA -> CAMERA_KEY;
                case FOV -> FOV_KEY;
                case SPEED -> SPEED_KEY;
                case TIME -> TIME_KEY;
                case SHAKE -> SHAKE_KEY;
            };
        }
    }

    private enum DragMode {
        NONE, SCRUB, ITEM, PAN, OVERVIEW_PAN, BOX
    }

    /** What the screen does for the timeline. */
    interface Host {
        void edited();
        void nameMarker(MemoryInputScreen.MarkerName marker, long offset);
        void itemMenu(ItemKind kind, int index, double mx, double my);
    }

    private static final MemoryTrack[] TRACKS = MemoryTrack.values();

    private int x, y, w;
    private boolean folded, voices;
    private float trackX, trackW;

    // Hover state (primitives only: zero per-frame allocations).
    private boolean pointerInside;
    private float pointerX;
    private ItemKind hoverKind = ItemKind.NONE;
    private int hoverIndex = -1;
    private long hoverOffsetMs = -1;
    private float hoverX;

    // Active drag state.
    private DragMode dragMode = DragMode.NONE;
    private ItemKind dragKind = ItemKind.NONE;
    private int dragIndex = -1;
    private long dragOriginalMs;
    private long dragCurrentMs;
    private boolean dragMoved;
    private boolean dragWasUnsetHandle;
    private boolean dragSnappedPlayhead;
    private boolean dragAdds;
    private double dragStartX, dragStartY, boxX, boxY;
    private double panLastX;
    private long scrubOffsetMs = -1;

    // Cached static timeline raster (ruler, range, handles, markers, voices, rows, keys).
    private UiLayerCache staticLayer;

    // Ruler labels, made anew only when the view or font changes.
    private String[] rulerText = {};
    private float[] rulerX = {};
    private double rulerStart = Double.NaN, rulerSpan = Double.NaN;
    private float rulerW;
    private int rulerStyle;

    // The recorded voices' stretches, which never change while the clip is open.
    private MemoryViewer.Session voiceSession;
    private List<long[]> microphone = List.of(), voiceChat = List.of();

    // Cached hover inputs so steady frames skip lane picking.
    private int lastHoverMouseX = Integer.MIN_VALUE;
    private int lastHoverMouseY = Integer.MIN_VALUE;
    private double lastHoverViewStart = Double.NaN;
    private double lastHoverViewSpan = Double.NaN;
    private String lastHoverEditsJson;
    private int lastHoverY = Integer.MIN_VALUE;
    private float lastHoverTrackX = Float.NaN;
    private float lastHoverTrackW = Float.NaN;

    // Cached pill text so steady hover allocates no strings.
    private ItemKind cachedPillKind;
    private int cachedPillIndex = Integer.MIN_VALUE;
    private long cachedPillMs = Long.MIN_VALUE;
    private long cachedPillExtra = Long.MIN_VALUE;
    private String cachedPillText = "";
    private String cachedPillEdits;
    private String measuredText, fittedText;
    private long lastRangeStart = Long.MIN_VALUE, lastRangeEnd = Long.MIN_VALUE;
    private String rangeLabel;
    private boolean lastPreview;
    private Font measuredFont;
    private int measuredLimit, measuredStyle, fittedWidth;

    private final Host host;

    MemoryTimelineWidget(Host host) { this.host = host; }

    /** Retires the cached timeline texture safely when the controls screen closes. */
    void retire() {
        if (staticLayer != null) {
            staticLayer.retire();
            staticLayer = null;
        }
    }

    static int height(boolean folded, boolean voices) {
        return RULER_H + 1 + TRACK_H + 2 + (voices ? VOICE_H + 1 : 0) + (folded ? 1 : TRACKS.length) * ROW_H + 2 + OVERVIEW_H;
    }

    void layout(int x, int y, int w, boolean folded, boolean voices) {
        if (this.x != x || this.y != y || this.w != w) measuredText = null;
        this.x = x;
        this.y = y;
        this.w = w;
        this.folded = folded;
        this.voices = voices;
        this.trackX = x + SIDE_PAD;
        this.trackW = Math.max(16f, w - 2f * SIDE_PAD);
    }

    int height() { return height(folded, voices); }

    int voiceY() { return TRACK_Y + TRACK_H + 2; }
    private int rowsY() { return voiceY() + (voices ? VOICE_H + 1 : 0); }
    private int overviewY() { return height() - OVERVIEW_H; }

    /** Offsets from the timeline's top, for the names and buttons beside it. */
    int rowY(MemoryTrack track) { return rowsY() + (folded ? 0 : track.ordinal() * ROW_H); }
    int laneY() { return TRACK_Y; }
    static int rowHeight() { return ROW_H; }
    static int voiceHeight() { return VOICE_H; }
    static int laneHeight() { return TRACK_H; }
    static int rulerHeight() { return RULER_H; }

    int x() { return x; }
    int y() { return y; }
    int width() { return w; }
    float trackX() { return trackX; }
    float trackW() { return trackW; }

    boolean isDragging() { return dragMode != DragMode.NONE; }

    /** Offset from clip start being scrubbed, or -1 when not scrubbing. */
    long scrubOffsetMs() { return dragMode == DragMode.SCRUB ? scrubOffsetMs : -1; }

    /** Cancels an active drag without committing edits or seeking (Esc). */
    boolean cancelDrag() {
        if (dragMode == DragMode.NONE) return false;
        clearDrag();
        return true;
    }

    boolean hit(double mx, double my) {
        return mx >= x && mx < x + w && my >= y - 1 && my <= y + height() + 1;
    }

    /** Screen Y center for a given lane kind, used by picking, rendering and the acceptance probe. */
    float laneCenterY(ItemKind kind) {
        if (kind.track() != null) return y + rowY(kind.track()) + ROW_H * 0.5f;
        return switch (kind) {
            case IN_HANDLE, OUT_HANDLE -> y + TRACK_Y + TRACK_H * 0.75f;
            case OVERVIEW -> y + overviewY() + OVERVIEW_H * 0.5f;
            default -> y + TRACK_Y + TRACK_H * 0.5f;
        };
    }

    // ---- Rendering ----

    void render(GuiGraphicsExtractor g, Font font, MemoryViewer.Session s, int panelTop, int screenW, int mouseX, int mouseY) {
        MemoryTimelineView view = s.timelineView;
        view.syncDuration(s.timeline.durationMs());
        long startMs = s.timeline.startMs();
        long durationMs = Math.max(1L, s.timeline.durationMs());

        pointerInside = hit(mouseX, mouseY);
        pointerX = clampF(mouseX, trackX, trackX + trackW);
        if (dragMode == DragMode.NONE) {
            if (mouseX != lastHoverMouseX || mouseY != lastHoverMouseY
                    || view.viewStartMs() != lastHoverViewStart || view.viewSpanMs() != lastHoverViewSpan
                    || s.editsJson != lastHoverEditsJson || y != lastHoverY
                    || trackX != lastHoverTrackX || trackW != lastHoverTrackW) {
                lastHoverMouseX = mouseX;
                lastHoverMouseY = mouseY;
                lastHoverViewStart = view.viewStartMs();
                lastHoverViewSpan = view.viewSpanMs();
                lastHoverEditsJson = s.editsJson;
                lastHoverY = y;
                lastHoverTrackX = trackX;
                lastHoverTrackW = trackW;
                updateHover(s, mouseX, mouseY);
            }
        }

        float scale = MenuScaleContext.activeScale();
        int height = height();
        if (voiceSession != s) {
            voiceSession = s;
            microphone = s.voice.spans(MemoryVoice.Source.MICROPHONE, 400);
            voiceChat = s.voice.spans(MemoryVoice.Source.VOICE_CHAT, 400);
        }
        // Everything that stays put between edits. The capture sink rasterizes in menu pixels,
        // which can differ from the HUD scale.
        if (staticLayer == null) staticLayer = new UiLayerCache();
        staticLayer.ensureSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(height * scale)));
        long ver = staticLayerVersion(s, view, scale);
        if (!staticLayer.isCurrent(ver)) {
            staticLayer.clear();
            int savedX = x, savedY = y;
            float savedTrackX = trackX;
            x = 0;
            y = 0;
            trackX = SIDE_PAD;
            RenderUtil.RectSink prev = RenderUtil.beginCapture(staticLayer.sink());
            try {
                renderRulerStatic(g, view);
                renderScrubLaneStatic(g, s, view, startMs);
                if (voices) renderVoices(g, view, startMs);
                renderRows(g, s, view, startMs, scale);
                renderOverviewStatic(g, s, view, startMs, durationMs);
            } finally {
                RenderUtil.endCapture(prev);
                x = savedX;
                y = savedY;
                trackX = savedTrackX;
            }
            staticLayer.commit(ver);
        }
        staticLayer.blitAt(g, x, y, w, height);
        renderRulerText(g, font, view);

        if (view.isZoomed()) {
            float phFrac = clampF((float) s.positionFromStart() / durationMs, 0f, 1f);
            RenderUtil.drawRoundedRectAA(g, trackX + trackW * phFrac - 0.5f, y + overviewY(), 1f, OVERVIEW_H,
                    AuroraTheme.RADIUS, ThemeManager.color(ThemeToken.ON_SURFACE));
        }
        renderPlayheadAndCrosshair(g, s, view);
        if (dragMode == DragMode.BOX && dragMoved) {
            float left = (float) Math.min(dragStartX, boxX), top = (float) Math.min(dragStartY, boxY);
            float bw = (float) Math.abs(boxX - dragStartX), bh = (float) Math.abs(boxY - dragStartY);
            int accent = ThemeManager.color(ThemeToken.ACCENT);
            RenderUtil.drawRoundedRectAA(g, left, top, bw, bh, AuroraTheme.RADIUS, ThemeManager.withAlpha(accent, 0x38));
            RenderUtil.drawRoundedOutlineAA(g, left, top, bw, bh, AuroraTheme.RADIUS, 0.75f, accent);
        }
    }

    private long staticLayerVersion(MemoryViewer.Session s, MemoryTimelineView view, float scale) {
        long h = ThemeManager.generation();
        h = h * 31L + w * 4L + (folded ? 1 : 0) + (voices ? 2 : 0);
        s.selection();
        h = h * 31L + s.selectionVersion;
        h = h * 31L + Float.floatToRawIntBits(scale);
        h = h * 31L + Double.doubleToRawLongBits(view.viewStartMs());
        h = h * 31L + Double.doubleToRawLongBits(view.viewSpanMs());
        h = h * 31L + System.identityHashCode(s);
        h = h * 31L + System.identityHashCode(s.editsJson);
        h = h * 31L + s.timeline.gaps().size();
        h = h * 31L + s.timeline.markers().size();
        h = h * 31L + hoverKind.ordinal();
        h = h * 31L + hoverIndex;
        h = h * 31L + dragMode.ordinal();
        if (dragMode == DragMode.ITEM) {
            h = h * 31L + dragKind.ordinal();
            h = h * 31L + dragIndex;
            h = h * 31L + dragCurrentMs;
            h = h * 31L + (dragMoved ? 1 : 0);
        }
        return h;
    }

    /** Draws the floating hover/drag pill above the panel; call after screen buttons and before {@link TooltipPresenter#draw}. */
    void renderOverlay(GuiGraphicsExtractor g, Font font, MemoryViewer.Session s,
                       int rowTop, int rowBottom, int left, int right) {
        renderFloatingLabel(g, font, s, s.timelineView, s.timeline.startMs(), rowTop, rowBottom, left, right);
    }

    private void renderRulerStatic(GuiGraphicsExtractor g, MemoryTimelineView view) {
        int major = ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED), minor = ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT);
        double step = view.rulerStepMs(trackW) / 5.0;
        for (long i = (long) Math.ceil(view.viewStartMs() / step); i * step <= view.viewEndMs(); i++) {
            float tx = view.msToX(Math.round(i * step), trackX, trackW);
            boolean tall = i % 5 == 0;
            float th = tall ? 4 : 2;
            RenderUtil.drawRoundedRectAA(g, tx - 0.5f, y + RULER_H - th, 1f, th, AuroraTheme.RADIUS, tall ? major : minor);
        }
    }

    private void renderRulerText(GuiGraphicsExtractor g, Font font, MemoryTimelineView view) {
        int style = AuroraFontRenderer.styleKey();
        if (view.viewStartMs() != rulerStart || view.viewSpanMs() != rulerSpan || trackW != rulerW || style != rulerStyle) {
            rulerStart = view.viewStartMs();
            rulerSpan = view.viewSpanMs();
            rulerW = trackW;
            rulerStyle = style;
            long step = view.rulerStepMs(trackW);
            var text = new java.util.ArrayList<String>();
            var at = new java.util.ArrayList<Float>();
            float right = Float.NEGATIVE_INFINITY;
            for (long i = (long) Math.ceil(rulerStart / step); i * step <= view.viewEndMs(); i++) {
                long ms = i * step;
                String label = step % 1000 == 0 ? MemoryNotices.duration(ms) : MemoryTimelineView.formatPrecise(ms);
                float half = AuroraFontRenderer.captionWidth(font, label) / 2f;
                float left = clampF(view.msToX(ms, 0, trackW) - half, -SIDE_PAD + 1, trackW + SIDE_PAD - 1 - 2 * half);
                if (left < right + 5) continue;
                right = left + 2 * half;
                text.add(label);
                at.add(left);
            }
            rulerText = text.toArray(String[]::new);
            rulerX = new float[rulerText.length];
            for (int i = 0; i < rulerX.length; i++) rulerX[i] = at.get(i);
        }
        int ink = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        for (int i = 0; i < rulerText.length; i++)
            g.text(font, AuroraFontRenderer.caption(rulerText[i]), Math.round(trackX + rulerX[i]), y, ink, false);
    }

    private void renderOverviewStatic(GuiGraphicsExtractor g, MemoryViewer.Session s, MemoryTimelineView view,
                                      long startMs, long durationMs) {
        if (!view.isZoomed()) return;
        float oy = y + overviewY();
        RenderUtil.drawRoundedRectAA(g, trackX, oy, trackW, OVERVIEW_H, AuroraTheme.RADIUS,
                ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT), 0x80));
        if (s.edits.inMs >= 0 || s.edits.outMs >= 0) {
            float inFrac = clampF((float) (effectiveInMs(s) - startMs) / durationMs, 0f, 1f);
            float outFrac = clampF((float) (effectiveOutMs(s) - startMs) / durationMs, 0f, 1f);
            if (outFrac > inFrac) {
                RenderUtil.drawRoundedRectAA(g, trackX + trackW * inFrac, oy,
                        Math.max(1f, trackW * (outFrac - inFrac)), OVERVIEW_H, AuroraTheme.RADIUS,
                        MemoryTimelineMarks.rangeBandColor());
            }
        }
        float winX = trackX + trackW * view.overviewStartFraction();
        float winW = Math.max(6f, trackW * view.overviewSpanFraction());
        if (winX + winW > trackX + trackW) winX = trackX + trackW - winW;
        boolean active = dragMode == DragMode.OVERVIEW_PAN || hoverKind == ItemKind.OVERVIEW;
        RenderUtil.drawRoundedRectAA(g, winX, oy, winW, OVERVIEW_H, AuroraTheme.RADIUS, active
                ? ThemeManager.color(ThemeToken.ACCENT_HOVER)
                : ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ACCENT), 0xCC));
    }

    /** Speech in the clip: the player's own above, voice chat below. */
    private void renderVoices(GuiGraphicsExtractor g, MemoryTimelineView view, long startMs) {
        float top = y + voiceY(), half = (VOICE_H - 1) / 2f;
        RenderUtil.drawRoundedRectAA(g, trackX, top, trackW, VOICE_H, AuroraTheme.RADIUS, ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT), 0x30));
        spans(g, view, startMs, microphone, top, half, ThemeManager.color(ThemeToken.SEMANTIC_SUCCESS));
        spans(g, view, startMs, voiceChat, top + half + 1, half, ThemeManager.color(ThemeToken.ACCENT_MARKER));
    }

    private void spans(GuiGraphicsExtractor g, MemoryTimelineView view, long startMs, List<long[]> spans, float top, float h, int color) {
        float drawn = Float.NEGATIVE_INFINITY;
        for (long[] span : spans) {
            float a = Math.max(trackX, view.msToX(span[0] - startMs, trackX, trackW));
            float b = Math.min(trackX + trackW, Math.max(a + 1, view.msToX(span[1] - startMs, trackX, trackW)));
            // Zoomed out, stretches that share a pixel are drawn once.
            if (b <= a || b <= drawn + 0.5f) continue;
            RenderUtil.drawRoundedRectAA(g, a, top, b - a, h, AuroraTheme.RADIUS, color);
            drawn = b;
        }
    }

    private void renderScrubLaneStatic(GuiGraphicsExtractor g, MemoryViewer.Session s, MemoryTimelineView view,
                                       long startMs) {
        float ty = y + TRACK_Y;
        RenderUtil.drawRoundedRectAA(g, trackX, ty, trackW, TRACK_H, AuroraTheme.RADIUS, ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT), 0x40));

        // In/Out range band (live preview while dragging a handle), down through the keys it plays.
        long effIn = effectiveInMs(s);
        long effOut = effectiveOutMs(s);
        boolean hasRange = s.edits.inMs >= 0 || s.edits.outMs >= 0
                || (dragMode == DragMode.ITEM && (dragKind == ItemKind.IN_HANDLE || dragKind == ItemKind.OUT_HANDLE) && dragMoved);
        if (hasRange) {
            float left = clampF(view.msToX(effIn - startMs, trackX, trackW), trackX, trackX + trackW);
            float right = clampF(view.msToX(effOut - startMs, trackX, trackW), trackX, trackX + trackW);
            if (right > left) {
                RenderUtil.drawRoundedRectAA(g, left, ty, Math.max(1f, right - left), TRACK_H, AuroraTheme.RADIUS,
                        MemoryTimelineMarks.rangeBandColor());
                RenderUtil.drawRoundedRectAA(g, left, y + rowsY(), Math.max(1f, right - left), overviewY() - 2 - rowsY(), AuroraTheme.RADIUS,
                        ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ACCENT), 0x1C));
            }
        }

        // Start by the end of the gap, so zooming into its middle still paints the band.
        long minVis = startMs + (long) Math.floor(view.viewStartMs()) - 1000L;
        long maxVis = startMs + (long) Math.ceil(view.viewEndMs()) + 1000L;
        var gaps = s.timeline.gaps();
        for (int i = s.timeline.firstGapAfter(minVis); i < gaps.size(); i++) {
            var gap = gaps.get(i);
            if (gap.beforeMs() > maxVis) break;
            MemoryTimelineMarks.gap(g, view.msToX(gap.beforeMs() - startMs, trackX, trackW),
                    view.msToX(gap.afterMs() - startMs, trackX, trackW), ty, TRACK_H, trackX, trackX + trackW);
        }

        // Paint brackets first so markers at the clip edges are visible inside the handles.
        drawRangeHandle(g, view, effIn - startMs, true,
                s.edits.inMs >= 0 || (dragMode == DragMode.ITEM && dragKind == ItemKind.IN_HANDLE && dragMoved),
                (dragMode == DragMode.ITEM && dragKind == ItemKind.IN_HANDLE)
                        || (dragMode == DragMode.NONE && hoverKind == ItemKind.IN_HANDLE));
        drawRangeHandle(g, view, effOut - startMs, false,
                s.edits.outMs >= 0 || (dragMode == DragMode.ITEM && dragKind == ItemKind.OUT_HANDLE && dragMoved),
                (dragMode == DragMode.ITEM && dragKind == ItemKind.OUT_HANDLE)
                        || (dragMode == DragMode.NONE && hoverKind == ItemKind.OUT_HANDLE));

        // Recorded markers (fixed, calmer alpha).
        int recColor = MemoryTimelineMarks.recordedMarkerColor();
        var recMarkers = s.timeline.markers();
        float lastCue = Float.NEGATIVE_INFINITY;
        for (int i = MemoryEdits.bound(recMarkers, minVis, false, MemoryTimeline.Marker::timeMs); i < recMarkers.size(); i++) {
            long t = recMarkers.get(i).timeMs();
            if (t > maxVis) break;
            float mx = view.msToX(t - startMs, trackX, trackW);
            if (mx < trackX - 1f || mx > trackX + trackW + 1f) continue;
            boolean hov = hoverKind == ItemKind.RECORDED_MARKER && hoverIndex == i;
            var flag = recMarkers.get(i);
            if (flag.cue() != MemoryTimeline.Cue.RECORDED) {
                if (!hov && mx - lastCue < 2) continue;
                lastCue = mx;
            }
            boolean onHandle = t == effIn || t == effOut;
            float inset = onHandle ? 1.5f : 0f;
            RenderUtil.drawRoundedRectAA(g, mx - 1f, ty + inset, 2f, TRACK_H - 2 * inset, AuroraTheme.RADIUS,
                    hov ? ThemeManager.color(ThemeToken.ON_SURFACE)
                            : MemoryTimelineMarks.cueColor(flag, onHandle ? MemoryTimelineMarks.markerColor() : recColor));
        }

        // Added markers (draggable, bright warning color + top flag).
        int markerColor = MemoryTimelineMarks.markerColor();
        int accentOutline = ThemeManager.color(ThemeToken.ON_SURFACE);
        int first = MemoryEdits.bound(s.edits.markers, minVis, false, m -> m.timeMs);
        for (int i = first; i < s.edits.markers.size(); i++) {
            if (s.edits.markers.get(i).timeMs > maxVis) break;
            boolean draggingThis = dragMode == DragMode.ITEM && dragKind == ItemKind.MARKER && dragIndex == i;
            long t = draggingThis ? dragCurrentMs : s.edits.markers.get(i).timeMs;
            float mx = view.msToX(t - startMs, trackX, trackW);
            if (mx < trackX - 2f || mx > trackX + trackW + 2f) continue;
            boolean hot = draggingThis || (dragMode == DragMode.NONE && hoverKind == ItemKind.MARKER && hoverIndex == i);
            if (hot) {
                RenderUtil.drawRoundedRectAA(g, mx - 2.5f, ty - 1f, 5f, TRACK_H + 2f, AuroraTheme.RADIUS, accentOutline);
            }
            RenderUtil.drawRoundedRectAA(g, mx - 1f, ty, 2f, TRACK_H, AuroraTheme.RADIUS, markerColor);
            // Leave the colored ends visible under the playhead at exactly the same time.
            RenderUtil.drawRoundedRectAA(g, mx - 3.5f, ty + 1f, 7f, 2f, AuroraTheme.RADIUS, markerColor);
        }
    }

    private void drawRangeHandle(GuiGraphicsExtractor g, MemoryTimelineView view, long offsetMs,
                                 boolean isIn, boolean isSet, boolean hot) {
        float hx = view.msToX(offsetMs, trackX, trackW);
        if (hx < trackX - 3f || hx > trackX + trackW + 3f) return;
        float ty = y + TRACK_Y;
        int color = hot
                ? ThemeManager.color(ThemeToken.ON_SURFACE)
                : isSet ? ThemeManager.color(ThemeToken.ACCENT) : ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED);
        float barX = hx - 1f;
        float lipW = isSet || hot ? 2f : 1.5f;
        float lipX = isIn ? hx + 1f : hx - 1f - lipW;
        RenderUtil.drawRoundedRectAA(g, barX, ty, 2f, TRACK_H, AuroraTheme.RADIUS, color);
        RenderUtil.drawRoundedRectAA(g, lipX, ty, lipW, 1.5f, AuroraTheme.RADIUS, color);
        RenderUtil.drawRoundedRectAA(g, lipX, ty + TRACK_H - 1.5f, lipW, 1.5f, AuroraTheme.RADIUS, color);
    }

    private void renderRows(GuiGraphicsExtractor g, MemoryViewer.Session s, MemoryTimelineView view, long startMs, float scale) {
        int faint = ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT);
        for (int i = 0; i < (folded ? 1 : TRACKS.length); i++) {
            float top = y + rowsY() + i * ROW_H;
            if (i % 2 == 0) RenderUtil.drawRoundedRectAA(g, trackX - SIDE_PAD + 1, top, trackW + 2 * SIDE_PAD - 2, ROW_H, AuroraTheme.RADIUS, ThemeManager.withAlpha(faint, 0x1C));
        }
        var picked = s.selection();
        for (MemoryTrack track : TRACKS) drawKeys(g, s, view, startMs, track, picked, scale);
    }

    private void drawKeys(GuiGraphicsExtractor g, MemoryViewer.Session s, MemoryTimelineView view, long startMs, MemoryTrack track,
                          java.util.Set<MemoryEdits.KeyRef> picked, float scale) {
        int count = s.edits.keyCount(track);
        if (count == 0) return;
        ItemKind kind = ItemKind.of(track);
        float cy = laneCenterY(kind), left = trackX - KEY_SIZE, right = trackX + trackW + KEY_SIZE;
        int color = MemoryTimelineMarks.keyColor(track);
        if (!s.edits.enabled(track)) color = ThemeManager.withAlpha(color, 0x50);
        // The stretch the keys drive.
        float from = clampF(view.msToX(s.edits.keyTime(track, 0) - startMs, trackX, trackW), trackX, trackX + trackW);
        float to = clampF(view.msToX(s.edits.keyTime(track, count - 1) - startMs, trackX, trackW), trackX, trackX + trackW);
        if (!folded && to > from) RenderUtil.drawRoundedRectAA(g, from, cy - 0.5f, to - from, 1f, AuroraTheme.RADIUS, ThemeManager.withAlpha(color, (color >>> 24) / 2));

        boolean dragging = dragMode == DragMode.ITEM && dragMoved && dragKind.track() != null;
        long delta = dragging ? clampedDelta(s) : 0;
        int hot = dragMode == DragMode.NONE && hoverKind == kind ? hoverIndex : -1;
        float last = Float.NEGATIVE_INFINITY;
        long earliest = startMs + view.xToMs(left, trackX, trackW) - 1000;
        int first = track == MemoryTrack.CAMERA ? MemoryEdits.bound(s.edits.camera, earliest, false, k -> k.timeMs)
                : MemoryEdits.bound(s.edits.keys(track), earliest, false, k -> k.timeMs);
        for (int i = dragging ? 0 : first; i < count; i++) {
            boolean chosen = !picked.isEmpty() && picked.contains(new MemoryEdits.KeyRef(track, i));
            float kx = view.msToX(s.edits.keyTime(track, i) + (chosen ? delta : 0) - startMs, trackX, trackW);
            if (kx > right && !dragging) break;
            // At low zoom, keys that share a pixel are drawn once unless they stand out.
            if (kx < left || kx > right || !chosen && i != hot && Math.abs(kx - last) < 0.5f) continue;
            if (!chosen) last = kx;
            shape(g, kx, cy, scale, s.edits.interpolation(track, i), color, chosen || i == hot, chosen);
        }
    }

    private void shape(GuiGraphicsExtractor g, float cx, float cy, float scale, MemoryCameraPath.Interpolation easing, int color, boolean ring, boolean chosen) {
        if (ring) mark(g, cx, cy, KEY_SIZE + 2.5f, scale, easing, ThemeManager.color(chosen ? ThemeToken.ON_SURFACE : ThemeToken.ON_BACKGROUND_SECONDARY));
        // A dark rim keeps neighbours and pale keys apart.
        mark(g, cx, cy, KEY_SIZE + 1f, scale, easing, 0xC0101218);
        mark(g, cx, cy, KEY_SIZE, scale, easing, color);
        if (easing == MemoryCameraPath.Interpolation.HERMITE) mark(g, cx, cy, KEY_SIZE - 4f, scale, easing, 0xC0101218);
    }

    /** A key's outline in whole screen pixels: circle, diamond or square. */
    private void mark(GuiGraphicsExtractor g, float cx, float cy, float size, float scale, MemoryCameraPath.Interpolation easing, int color) {
        if (easing == MemoryCameraPath.Interpolation.LINEAR) {
            int px = Math.round(cx * scale), py = Math.round(cy * scale), r = Math.max(1, Math.round(size * scale * 0.56f));
            for (int d = -r; d <= r; d++) staticLayer.sink().rect(px - r + Math.abs(d), py + d, px + r - Math.abs(d) + 1, py + d + 1, color);
            return;
        }
        float edge = easing == MemoryCameraPath.Interpolation.HOLD ? size * 0.88f : size;
        RenderUtil.drawRoundedRectAA(g, cx - edge / 2, cy - edge / 2, edge, edge,
                easing == MemoryCameraPath.Interpolation.HOLD ? 0.5f : edge / 2, color);
    }

    /** How far the picked keys may move with the pointer before the first or last would leave the clip. */
    private long clampedDelta(MemoryViewer.Session s) {
        long first = Long.MAX_VALUE, last = Long.MIN_VALUE;
        for (var ref : s.selection()) {
            long at = s.edits.keyTime(ref.track(), ref.index());
            first = Math.min(first, at);
            last = Math.max(last, at);
        }
        if (first > last) return 0;
        return Math.clamp(dragCurrentMs - dragOriginalMs, Math.min(0, s.timeline.startMs() - first), Math.max(0, s.timeline.endMs() - last));
    }

    private void renderPlayheadAndCrosshair(GuiGraphicsExtractor g, MemoryViewer.Session s, MemoryTimelineView view) {
        float bottom = y + overviewY() - 2;
        if (dragMode == DragMode.NONE && pointerInside) {
            int cross = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED), 0x80);
            RenderUtil.drawRoundedRectAA(g, pointerX - 0.5f, y + TRACK_Y, 1f, bottom - y - TRACK_Y, AuroraTheme.RADIUS, cross);
        }

        long playOffset = dragMode == DragMode.SCRUB && scrubOffsetMs >= 0 ? scrubOffsetMs : s.positionFromStart();
        float px = view.msToX(playOffset, trackX, trackW);
        if (px >= trackX - 1f && px <= trackX + trackW + 1f) {
            int color = ThemeManager.color(dragMode == DragMode.ITEM && dragSnappedPlayhead ? ThemeToken.ACCENT : ThemeToken.ON_SURFACE);
            float tip = y + TRACK_Y + 1;
            RenderUtil.drawTriangleAA(g, px - 4f, tip - 6, px + 4f, tip - 6, px, tip, color);
            RenderUtil.drawRoundedRectAA(g, px - 0.75f, tip - 2, 1.5f, bottom - tip + 2, AuroraTheme.RADIUS, color);
        }
    }

    private void renderFloatingLabel(GuiGraphicsExtractor g, Font font, MemoryViewer.Session s,
                                     MemoryTimelineView view, long startMs, int rowTop, int rowBottom, int left, int right) {
        boolean selection = !pointerInside && dragMode == DragMode.NONE;
        String paused = selection ? s.pausedMarker() : "";
        String warning = selection ? switch (s.editStore.status()) {
            case DAMAGED -> "Damaged edits · Backup on first change";
            case UNREADABLE -> "Could not read saved edits";
            case FAILED -> "Edits not saved · Ctrl+S to retry";
            case CONFLICT -> "Edits changed on disk · Save paused";
            default -> "";
        } : "";
        if (selection && warning.isEmpty() && paused.isEmpty() && s.edits.inMs < 0 && s.edits.outMs < 0) return;
        if (!selection) TooltipPresenter.suppressFrame();

        String text;
        float anchorX;
        if (selection || (dragMode == DragMode.ITEM
                && (dragKind == ItemKind.IN_HANDLE || dragKind == ItemKind.OUT_HANDLE))) {
            text = !warning.isEmpty() ? warning : paused.isEmpty() ? rangeLabel(s) : paused;
            anchorX = (left + right) * 0.5f;
        } else if (dragMode == DragMode.BOX) {
            return;
        } else if (dragMode == DragMode.ITEM) {
            text = formatItemLabel(s, dragKind, dragIndex, dragCurrentMs - startMs);
            anchorX = clampF(view.msToX(dragCurrentMs - startMs, trackX, trackW), trackX, trackX + trackW);
        } else if (dragMode == DragMode.SCRUB && scrubOffsetMs >= 0) {
            text = formatPlainTime(ItemKind.NONE, -2, scrubOffsetMs);
            anchorX = clampF(view.msToX(scrubOffsetMs, trackX, trackW), trackX, trackX + trackW);
        } else if (dragMode == DragMode.PAN || dragMode == DragMode.OVERVIEW_PAN) {
            text = formatPanWindow(view);
            anchorX = trackX + trackW * 0.5f;
        } else if (hoverKind != ItemKind.NONE) {
            text = hoverKind == ItemKind.OVERVIEW
                    ? formatPanWindow(view)
                    : formatItemLabel(s, hoverKind, hoverIndex, hoverOffsetMs);
            anchorX = clampF(hoverX, trackX, trackX + trackW);
        } else {
            long cursorMs = view.xToMs(pointerX, trackX, trackW);
            var gap = s.timeline.gapAt(startMs + cursorMs);
            text = gap == null ? formatPlainTime(ItemKind.NONE, -1, cursorMs) : formatGap(gap, startMs);
            anchorX = pointerX;
        }
        if (text.isEmpty()) return;

        // Use the gap between Options and Leave Clip. Wide labels get their own row.
        int pillH = font.lineHeight + 2 * PILL_PAD_Y;
        boolean roomAbove = rowTop >= pillH + 5;
        int limit = (roomAbove ? Math.max(w, right - left) : right - left) - 2 * PILL_PAD_X;
        if (limit <= 0) return;
        int style = AuroraFontRenderer.styleKey();
        if (text != measuredText || font != measuredFont || limit != measuredLimit || style != measuredStyle) {
            measuredStyle = style;
            measuredText = text;
            measuredFont = font;
            measuredLimit = limit;
            fittedText = font.width(text) > limit ? AuroraFontRenderer.ellipsize(font, text, limit, 1) : text;
            fittedWidth = font.width(fittedText);
        }
        if (fittedText.isEmpty()) return;
        int pillW = fittedWidth + 2 * PILL_PAD_X;
        int py = rowTop + (rowBottom - rowTop - pillH) / 2;
        if (roomAbove && pillW > right - left) {
            left = x;
            right = x + w;
            py = rowTop - pillH - 3;
        }
        int px = Math.max(left, Math.min(right - pillW, Math.round(anchorX - pillW * 0.5f)));

        g.nextStratum();
        // The timeline floats over the world. Keep this tooltip legible against sky and snow.
        MaterialSurface.floating(g, px, py, pillW, pillH, AuroraTheme.RADIUS_SMALL, 1f);
        int textY = py + (pillH - font.lineHeight) / 2;
        g.text(font, fittedText, px + PILL_PAD_X, textY, MaterialSurface.color(ThemeToken.ON_SURFACE), false);
    }

    private String rangeLabel(MemoryViewer.Session s) {
        long from = effectiveInMs(s), to = effectiveOutMs(s);
        boolean preview = s.preview != null && dragMode == DragMode.NONE;
        if (rangeLabel == null || from != lastRangeStart || to != lastRangeEnd || preview != lastPreview) {
            lastPreview = preview;
            lastRangeStart = from;
            lastRangeEnd = to;
            long start = s.timeline.startMs();
            long footage = s.timeline.footageMs(from, to);
            rangeLabel = MemoryTimelineView.formatPrecise(from - start) + "–"
                    + MemoryTimelineView.formatPrecise(to - start) + MemoryText.SEPARATOR
                    + (footage == 0 ? "No footage" : MemoryTimelineView.formatPrecise(footage)
                    + (preview ? " preview" : " selected"));
        }
        return rangeLabel;
    }

    private String formatGap(MemoryTimeline.Gap gap, long startMs) {
        long from = gap.beforeMs() - startMs, to = gap.afterMs() - startMs;
        if (cachedPillIndex != -3 || cachedPillMs != from || cachedPillExtra != to) {
            cachedPillKind = ItemKind.NONE;
            cachedPillIndex = -3;
            cachedPillMs = from;
            cachedPillExtra = to;
            cachedPillText = "Recording paused · " + MemoryTimelineView.formatPrecise(from)
                    + "–" + MemoryTimelineView.formatPrecise(to);
        }
        return cachedPillText;
    }

    private String formatPlainTime(ItemKind kind, int tag, long offsetMs) {
        if (cachedPillKind == kind && cachedPillIndex == tag && cachedPillMs == offsetMs && cachedPillExtra == 0L) {
            return cachedPillText;
        }
        cachedPillKind = kind;
        cachedPillIndex = tag;
        cachedPillMs = offsetMs;
        cachedPillExtra = 0L;
        cachedPillText = MemoryTimelineView.formatPrecise(offsetMs);
        return cachedPillText;
    }

    private String formatPanWindow(MemoryTimelineView view) {
        long a = Math.round(view.viewStartMs());
        long b = Math.round(view.viewEndMs());
        if (cachedPillKind == ItemKind.OVERVIEW && cachedPillMs == a && cachedPillExtra == b) {
            return cachedPillText;
        }
        cachedPillKind = ItemKind.OVERVIEW;
        cachedPillIndex = -1;
        cachedPillMs = a;
        cachedPillExtra = b;
        String zoom = view.formatZoom();
        cachedPillText = "View " + MemoryNotices.duration(a) + "–" + MemoryNotices.duration(b)
                + (zoom.isEmpty() ? "" : MemoryText.SEPARATOR + zoom);
        return cachedPillText;
    }

    private String formatItemLabel(MemoryViewer.Session s, ItemKind kind, int index, long offsetMs) {
        if (cachedPillKind == kind && cachedPillIndex == index && cachedPillMs == offsetMs && cachedPillEdits == s.editsJson)
            return cachedPillText;
        cachedPillKind = kind;
        cachedPillEdits = s.editsJson;
        cachedPillIndex = index;
        cachedPillMs = offsetMs;
        String time = MemoryTimelineView.formatPrecise(offsetMs);
        cachedPillText = switch (kind) {
            case IN_HANDLE -> "In" + MemoryText.SEPARATOR + time;
            case OUT_HANDLE -> "Out" + MemoryText.SEPARATOR + time;
            case CAMERA_KEY, FOV_KEY, SPEED_KEY, TIME_KEY, SHAKE_KEY -> {
                MemoryTrack track = kind.track();
                boolean known = index >= 0 && index < s.edits.keyCount(track);
                String value = known && track != MemoryTrack.CAMERA
                        ? " " + MemoryKeys.valueLabel(track, s.edits.keys(track).get(index).value) : "";
                yield track.label + value + MemoryText.SEPARATOR + time
                        + (known ? MemoryText.SEPARATOR + s.edits.interpolation(track, index).label : "");
            }
            case MARKER -> {
                String label = index >= 0 && index < s.edits.markers.size() ? s.edits.markers.get(index).displayName() : "";
                yield time + MemoryText.SEPARATOR + (label.isEmpty() ? "Double-click to name marker" : label);
            }
            case RECORDED_MARKER -> {
                var flag = index >= 0 && index < s.timeline.markers().size() ? s.timeline.markers().get(index) : null;
                if (flag != null && flag.cue() != MemoryTimeline.Cue.RECORDED)
                    yield "Pulsar" + MemoryText.SEPARATOR + flag.label() + MemoryText.SEPARATOR + time;
                String label = flag == null ? "" : s.edits.recordedName(flag);
                if (label.isEmpty() && flag != null && flag.label() != null && !"Marker".equals(flag.label()))
                    label = flag.label();
                yield time + MemoryText.SEPARATOR + (label.isBlank() ? "Recorded marker" : label);
            }
            default -> time;
        };
        return cachedPillText;
    }

    // ---- Picking (zero allocation) ----

    private void updateHover(MemoryViewer.Session s, double mx, double my) {
        hoverKind = ItemKind.NONE;
        hoverIndex = -1;
        hoverOffsetMs = -1;
        hoverX = (float) mx;
        if (!hit(mx, my)) return;

        MemoryTimelineView view = s.timelineView;
        long startMs = s.timeline.startMs();
        double relY = my - y;

        if (relY >= overviewY() - 1) {
            if (view.isZoomed()) {
                hoverKind = ItemKind.OVERVIEW;
                hoverX = clampF((float) mx, trackX, trackX + trackW);
            }
            return;
        }
        if (relY < TRACK_Y) return;
        if (relY < TRACK_Y + TRACK_H + 1) {
            pickScrubLane(s, view, startMs, mx, relY > TRACK_Y + TRACK_H / 2f);
            return;
        }
        if (relY < rowsY()) return;
        if (!folded) {
            pickKey(s, TRACKS[Math.min(TRACKS.length - 1, (int) (relY - rowsY()) / ROW_H)], view, startMs, mx);
            return;
        }
        for (MemoryTrack track : TRACKS) pickKey(s, track, view, startMs, mx);
    }

    /** Takes the row's nearest key in reach, unless one already found is closer. */
    private void pickKey(MemoryViewer.Session s, MemoryTrack track, MemoryTimelineView view, long startMs, double mx) {
        int i = track == MemoryTrack.CAMERA
                ? view.keyAtX(s.edits.camera, k -> k.timeMs, startMs, trackX, trackW, (float) mx, PICK_RADIUS_PX)
                : view.keyAtX(s.edits.keys(track), k -> k.timeMs, startMs, trackX, trackW, (float) mx, PICK_RADIUS_PX);
        if (i < 0) return;
        long offset = s.edits.keyTime(track, i) - startMs;
        float kx = view.msToX(offset, trackX, trackW);
        if (hoverKind.track() != null && Math.abs(kx - mx) >= Math.abs(hoverX - mx)) return;
        hoverKind = ItemKind.of(track);
        hoverIndex = i;
        hoverOffsetMs = offset;
        hoverX = kx;
    }

    private void pickScrubLane(MemoryViewer.Session s, MemoryTimelineView view, long startMs, double mx,
                               boolean lowerHalf) {
        float bestDist = Float.MAX_VALUE;
        int bestPriority = -1;

        // A marker and a handle can share the exact same time. Grab the lower lip to move the handle.
        long min = startMs + view.xToMs(mx - PICK_RADIUS_PX, trackX, trackW) - 1;
        long max = startMs + view.xToMs(mx + PICK_RADIUS_PX, trackX, trackW) + 1;
        int first = MemoryEdits.bound(s.edits.markers, min, false, m -> m.timeMs);
        for (int i = first; i < s.edits.markers.size(); i++) {
            if (s.edits.markers.get(i).timeMs > max) break;
            long off = s.edits.markers.get(i).timeMs - startMs;
            float ix = view.msToX(off, trackX, trackW);
            float d = Math.abs((float) mx - ix);
            if (d <= PICK_RADIUS_PX && (d < bestDist - 0.01f || (Math.abs(d - bestDist) <= 0.01f && 3 > bestPriority))) {
                bestDist = d;
                bestPriority = 3;
                hoverKind = ItemKind.MARKER;
                hoverIndex = i;
                hoverOffsetMs = off;
                hoverX = ix;
            }
        }

        // In handle.
        long inOff = effectiveInMs(s) - startMs;
        float inX = view.msToX(inOff, trackX, trackW);
        float inRadius = s.edits.inMs >= 0 ? PICK_RADIUS_PX : UNSET_HANDLE_RADIUS_PX;
        int inPrio = lowerHalf ? 4 : 0;
        float inDist = Math.abs((float) mx - inX);
        if (inDist <= inRadius && (inDist < bestDist - 0.01f || (Math.abs(inDist - bestDist) <= 0.01f && inPrio > bestPriority))) {
            bestDist = inDist;
            bestPriority = inPrio;
            hoverKind = ItemKind.IN_HANDLE;
            hoverIndex = -1;
            hoverOffsetMs = inOff;
            hoverX = inX;
        }

        // Out handle.
        long outOff = effectiveOutMs(s) - startMs;
        float outX = view.msToX(outOff, trackX, trackW);
        float outRadius = s.edits.outMs >= 0 ? PICK_RADIUS_PX : UNSET_HANDLE_RADIUS_PX;
        int outPrio = lowerHalf ? 4 : 0;
        float outDist = Math.abs((float) mx - outX);
        if (outDist <= outRadius && (outDist < bestDist - 0.01f || (Math.abs(outDist - bestDist) <= 0.01f && outPrio > bestPriority))) {
            bestDist = outDist;
            bestPriority = outPrio;
            hoverKind = ItemKind.OUT_HANDLE;
            hoverIndex = -1;
            hoverOffsetMs = outOff;
            hoverX = outX;
        }

        // Recorded markers (hoverable for inspection, fixed on drag/remove).
        var recorded = s.timeline.markers();
        for (int i = MemoryEdits.bound(recorded, min, false, MemoryTimeline.Marker::timeMs); i < recorded.size(); i++) {
            long time = recorded.get(i).timeMs();
            if (time > max) break;
            long off = time - startMs;
            float ix = view.msToX(off, trackX, trackW);
            float d = Math.abs((float) mx - ix);
            if (d <= PICK_RADIUS_PX && (d < bestDist - 0.01f || (Math.abs(d - bestDist) <= 0.01f && 1 > bestPriority))) {
                bestDist = d;
                bestPriority = 1;
                hoverKind = ItemKind.RECORDED_MARKER;
                hoverIndex = i;
                hoverOffsetMs = off;
                hoverX = ix;
            }
        }
    }

    // ---- Input events ----

    boolean mouseScrolled(MemoryViewer.Session s, Minecraft mc, double mx, double my, double horizontal, double vertical) {
        if (!hit(mx, my)) return false;
        MemoryTimelineView view = s.timelineView;
        view.syncDuration(s.timeline.durationMs());
        boolean shift = (mc != null && mc.hasShiftDown()) || (AuroraKey.heldModifiers() & KeyCombo.SHIFT) != 0;
        if (shift || (horizontal != 0.0 && vertical == 0.0)) {
            double delta = horizontal != 0.0 ? horizontal : vertical;
            view.panByMs(-delta * view.viewSpanMs() * WHEEL_PAN_FRACTION);
            return true;
        }
        if (vertical != 0.0) {
            double frac = clampD((mx - trackX) / trackW, 0.0, 1.0);
            view.zoomAt(frac, Math.pow(WHEEL_ZOOM_STEP, vertical));
            return true;
        }
        return false;
    }

    boolean mouseClicked(MemoryViewer.Session s, Minecraft mc, double mx, double my, int button, boolean twice, boolean adds) {
        if (!hit(mx, my)) return false;
        MemoryTimelineView view = s.timelineView;
        view.syncDuration(s.timeline.durationMs());
        updateHover(s, mx, my);
        dragStartX = panLastX = boxX = mx;
        dragStartY = boxY = my;
        dragMoved = false;
        dragAdds = adds;
        MemoryTrack track = hoverKind.track();
        var ref = track == null ? null : new MemoryEdits.KeyRef(track, hoverIndex);

        if (button == InputConstants.MOUSE_BUTTON_MIDDLE) {
            if (view.isZoomed()) dragMode = DragMode.PAN;
            return true;
        }
        if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
            // On something, its menu; elsewhere, drag the view along.
            if (ref != null && !s.selection().contains(ref)) s.select(List.of(ref));
            if (ref != null || hoverKind == ItemKind.MARKER || hoverKind == ItemKind.RECORDED_MARKER) host.itemMenu(hoverKind, hoverIndex, mx, my);
            else if (view.isZoomed()) dragMode = DragMode.PAN;
            return true;
        }
        if (button != InputConstants.MOUSE_BUTTON_LEFT) return false;

        if (hoverKind == ItemKind.OVERVIEW && view.isZoomed()) {
            dragMode = DragMode.OVERVIEW_PAN;
            view.panOverviewTo(clampD((mx - trackX) / trackW, 0.0, 1.0));
            return true;
        }
        if (twice && !adds) {
            if (ref != null) {
                MemoryViewer.seek(mc, s.timeline.startMs() + hoverOffsetMs);
                return true;
            }
            if (hoverKind == ItemKind.MARKER) {
                host.nameMarker(MemoryInputScreen.MarkerName.added(s.edits.markers.get(hoverIndex)), hoverOffsetMs);
                return true;
            }
        }
        if (ref != null && adds) {
            var picked = new java.util.LinkedHashSet<>(s.selection());
            if (!picked.remove(ref)) picked.add(ref);
            s.select(picked);
            if (!picked.contains(ref)) return true;
        } else if (ref != null && !s.selection().contains(ref)) s.select(List.of(ref));

        if (ref != null || hoverKind == ItemKind.MARKER || hoverKind == ItemKind.IN_HANDLE || hoverKind == ItemKind.OUT_HANDLE) {
            dragMode = DragMode.ITEM;
            dragKind = hoverKind;
            dragIndex = hoverIndex;
            dragOriginalMs = s.timeline.startMs() + hoverOffsetMs;
            dragCurrentMs = dragOriginalMs;
            dragSnappedPlayhead = false;
            dragWasUnsetHandle = (hoverKind == ItemKind.IN_HANDLE && s.edits.inMs < 0)
                    || (hoverKind == ItemKind.OUT_HANDLE && s.edits.outMs < 0);
            return true;
        }
        if (my - y >= rowsY()) {
            dragMode = DragMode.BOX;
            return true;
        }
        dragMode = DragMode.SCRUB;
        scrubOffsetMs = hoverKind == ItemKind.RECORDED_MARKER ? hoverOffsetMs : scrubTime(s, mx);
        return true;
    }

    private long scrubTime(MemoryViewer.Session s, double mx) {
        long start = s.timeline.startMs();
        long cursor = start + s.timelineView.xToMs(mx, trackX, trackW);
        return s.timeline.nearestPlayable(cursor, start, s.timeline.endMs()) - start;
    }

    boolean mouseDragged(MemoryViewer.Session s, double mx, double my, int button) {
        if (dragMode == DragMode.NONE) return false;
        MemoryTimelineView view = s.timelineView;
        view.syncDuration(s.timeline.durationMs());
        long startMs = s.timeline.startMs();
        long durationMs = Math.max(1L, s.timeline.durationMs());

        switch (dragMode) {
            case PAN -> {
                view.panByPixels(mx - panLastX, trackW);
                panLastX = mx;
                return true;
            }
            case OVERVIEW_PAN -> {
                view.panOverviewTo(clampD((mx - trackX) / trackW, 0.0, 1.0));
                return true;
            }
            case SCRUB -> {
                scrubOffsetMs = scrubTime(s, mx);
                return true;
            }
            case BOX -> {
                dragMoved |= Math.abs(mx - dragStartX) >= DRAG_THRESHOLD_PX || Math.abs(my - dragStartY) >= DRAG_THRESHOLD_PX;
                boxX = clampD(mx, x, x + w);
                boxY = clampD(my, y + rowsY(), y + overviewY() - 2);
                return true;
            }
            case ITEM -> {
                if (!dragMoved && Math.abs(mx - dragStartX) >= DRAG_THRESHOLD_PX) dragMoved = true;
                if (!dragMoved) return true;
                long rawOffset = view.xToMs(mx, trackX, trackW);
                long minOff = 0L;
                long maxOff = durationMs;
                if (dragKind == ItemKind.IN_HANDLE) {
                    long outOff = s.edits.outMs >= 0 ? s.edits.outMs - startMs : durationMs;
                    maxOff = Math.max(0L, outOff - MemoryTimelineView.TICK_MS);
                } else if (dragKind == ItemKind.OUT_HANDLE) {
                    long inOff = s.edits.inMs >= 0 ? s.edits.inMs - startMs : 0L;
                    minOff = Math.min(durationMs, inOff + MemoryTimelineView.TICK_MS);
                }
                long playOff = s.positionFromStart();
                long snapped = view.snap(rawOffset, playOff, trackX, trackW, minOff, maxOff);
                dragSnappedPlayhead = view.isSnappedToPlayhead(rawOffset, playOff, trackX, trackW, minOff, maxOff);
                dragCurrentMs = s.timeline.nearestPlayable(startMs + snapped, startMs + minOff, startMs + maxOff);
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    boolean mouseReleased(MemoryViewer.Session s, Minecraft mc, double mx, double my, int button) {
        if (dragMode == DragMode.NONE) return false;
        DragMode mode = dragMode;
        ItemKind kind = dragKind;
        int index = dragIndex;
        long origMs = dragOriginalMs;
        long currMs = dragCurrentMs;
        boolean moved = dragMoved;
        boolean unsetHandle = dragWasUnsetHandle;
        long scrub = scrubOffsetMs;
        long delta = kind.track() != null && moved ? clampedDelta(s) : 0;
        boolean adds = dragAdds;
        clearDrag();

        if (mode == DragMode.BOX) {
            if (moved) selectBox(s, adds);
            else if (!s.selection().isEmpty()) s.select(List.of());
            else MemoryViewer.seek(mc, s.timeline.startMs() + scrubTime(s, mx));
            return true;
        }

        if (mode == DragMode.SCRUB && scrub >= 0) {
            MemoryViewer.seek(mc, s.timeline.startMs() + scrub);
            return true;
        }
        if (mode == DragMode.ITEM) {
            if (!moved) {
                if (unsetHandle) MemoryViewer.seek(mc, origMs);
                else if (kind.track() != null && !adds) s.select(List.of(new MemoryEdits.KeyRef(kind.track(), index)));
                return true;
            }
            if (kind.track() != null) {
                if (delta != 0) {
                    MemoryKeys.shift(s, s.selection(), delta);
                    host.edited();
                }
                return true;
            }
            if (currMs != origMs || unsetHandle) {
                switch (kind) {
                    case MARKER -> MemoryViewer.moveMarker(index, currMs);
                    case IN_HANDLE -> MemoryViewer.moveIn(currMs);
                    case OUT_HANDLE -> MemoryViewer.moveOut(currMs);
                    default -> { }
                }
                host.edited();
            }
            return true;
        }
        return true;
    }

    private void clearDrag() {
        dragMode = DragMode.NONE;
        dragKind = ItemKind.NONE;
        dragIndex = -1;
        dragMoved = false;
        dragWasUnsetHandle = false;
        dragSnappedPlayhead = false;
        scrubOffsetMs = -1;
    }

    private void selectBox(MemoryViewer.Session s, boolean adds) {
        double left = Math.min(dragStartX, boxX), right = Math.max(dragStartX, boxX);
        double top = Math.min(dragStartY, boxY), bottom = Math.max(dragStartY, boxY);
        var picked = new java.util.LinkedHashSet<MemoryEdits.KeyRef>();
        if (adds) picked.addAll(s.selection());
        for (MemoryTrack track : TRACKS) {
            float cy = laneCenterY(ItemKind.of(track));
            if (cy + KEY_SIZE / 2 < top || cy - KEY_SIZE / 2 > bottom) continue;
            for (int i = 0; i < s.edits.keyCount(track); i++) {
                float kx = s.timelineView.msToX(s.edits.keyTime(track, i) - s.timeline.startMs(), trackX, trackW);
                if (kx + KEY_SIZE / 2 >= left && kx - KEY_SIZE / 2 <= right) picked.add(new MemoryEdits.KeyRef(track, i));
            }
        }
        s.select(picked);
    }

    private long effectiveInMs(MemoryViewer.Session s) {
        if (dragMode == DragMode.ITEM && dragKind == ItemKind.IN_HANDLE && dragMoved) return dragCurrentMs;
        return s.edits.inMs >= 0 ? s.edits.inMs : s.timeline.startMs();
    }

    private long effectiveOutMs(MemoryViewer.Session s) {
        if (dragMode == DragMode.ITEM && dragKind == ItemKind.OUT_HANDLE && dragMoved) return dragCurrentMs;
        return s.edits.outMs >= 0 ? s.edits.outMs : s.timeline.endMs();
    }

    // ---- Probe coordinate helpers ----

    static ItemKind parseKind(String name) {
        return switch (name.toLowerCase(java.util.Locale.ROOT)) {
            case "camera", "keyframe", "camera-key" -> ItemKind.CAMERA_KEY;
            case "speed", "speed-key" -> ItemKind.SPEED_KEY;
            case "time", "time-key" -> ItemKind.TIME_KEY;
            case "fov", "fov-key" -> ItemKind.FOV_KEY;
            case "shake", "shake-key" -> ItemKind.SHAKE_KEY;
            case "marker" -> ItemKind.MARKER;
            case "recorded", "recorded-marker" -> ItemKind.RECORDED_MARKER;
            case "in", "in-handle" -> ItemKind.IN_HANDLE;
            case "out", "out-handle" -> ItemKind.OUT_HANDLE;
            case "overview" -> ItemKind.OVERVIEW;
            default -> ItemKind.NONE;
        };
    }

    /** Locates an item near {@code approxOffsetMs} (within 2.5 s) and returns its clip-relative offset, or {@code approxOffsetMs} for scrub/pan. */
    long resolveItemOffsetMs(MemoryViewer.Session s, ItemKind kind, long approxOffsetMs) {
        long startMs = s.timeline.startMs();
        long target = startMs + approxOffsetMs;
        long best = approxOffsetMs;
        long bestDiff = 2_500L;
        switch (kind) {
            case IN_HANDLE -> { return (s.edits.inMs >= 0 ? s.edits.inMs : startMs) - startMs; }
            case OUT_HANDLE -> { return (s.edits.outMs >= 0 ? s.edits.outMs : s.timeline.endMs()) - startMs; }
            case CAMERA_KEY, FOV_KEY, SPEED_KEY, TIME_KEY, SHAKE_KEY -> {
                for (int i = 0; i < s.edits.keyCount(kind.track()); i++) {
                    long at = s.edits.keyTime(kind.track(), i), d = Math.abs(at - target);
                    if (d <= bestDiff) { bestDiff = d; best = at - startMs; }
                }
            }
            case MARKER -> {
                for (MemoryEdits.Marker m : s.edits.markers) {
                    long d = Math.abs(m.timeMs - target);
                    if (d <= bestDiff) { bestDiff = d; best = m.timeMs - startMs; }
                }
            }
            case RECORDED_MARKER -> {
                for (MemoryTimeline.Marker m : s.timeline.markers()) {
                    long d = Math.abs(m.timeMs() - target);
                    if (d <= bestDiff) { bestDiff = d; best = m.timeMs() - startMs; }
                }
            }
            default -> { }
        }
        return best;
    }

    private static float clampF(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
    private static double clampD(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
