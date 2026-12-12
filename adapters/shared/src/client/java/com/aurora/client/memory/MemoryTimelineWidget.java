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
import java.util.function.ToLongFunction;

/**
 * Compact multi-lane editor timeline for {@link MemoryViewerScreen} (ADR 0012):
 * zoomable (wheel centred on cursor down to ~5 s), pannable (right/middle drag,
 * Shift+wheel, or overview strip), with scrub-on-release and draggable camera,
 * speed and time keys, added markers, and in/out range handles.
 *
 * <p>Total height is 30 px (+18 px over the old 12 px slider): a 3 px overview
 * and ruler strip, an 8 px scrub/range/marker lane, and three dedicated key
 * lanes (5 px camera, 4 px speed, 4 px time) so items at the same timestamp
 * stay individually pickable without crowding the clip behind the strip.
 */
final class MemoryTimelineWidget {
    static final int HEIGHT = 30;

    private static final int SIDE_PAD = 4;
    private static final int OVERVIEW_Y = 0, OVERVIEW_H = 3;
    private static final int TRACK_Y = 5, TRACK_H = 8;
    private static final int BAR_Y = 7, BAR_H = 4;
    private static final int CAMERA_Y = 15, CAMERA_H = 5;
    private static final int SPEED_Y = 21, SPEED_H = 4;
    private static final int TIME_Y = 26, TIME_H = 4;

    private static final float PICK_RADIUS_PX = 6f;
    private static final float UNSET_HANDLE_RADIUS_PX = 5f;
    private static final double DRAG_THRESHOLD_PX = 3.0;
    private static final double WHEEL_ZOOM_STEP = 1.35;
    private static final double WHEEL_PAN_FRACTION = 0.15;
    private static final int PILL_PAD_X = 5, PILL_PAD_Y = 2;

    enum ItemKind {
        NONE, IN_HANDLE, OUT_HANDLE, MARKER, RECORDED_MARKER, CAMERA_KEY, SPEED_KEY, TIME_KEY, OVERVIEW
    }

    private enum DragMode {
        NONE, SCRUB, ITEM, PAN, OVERVIEW_PAN
    }

    private int x, y, w;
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
    private double dragStartX;
    private double panLastX;
    private long scrubOffsetMs = -1;

    // Cached static timeline raster (ruler/overview, range, handles, markers, rails, keys).
    private UiLayerCache staticLayer;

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

    private final Runnable onEditsMutated;

    private final java.util.function.ObjLongConsumer<MemoryInputScreen.MarkerName> onMarkerClick;

    MemoryTimelineWidget(Runnable onEditsMutated, java.util.function.ObjLongConsumer<MemoryInputScreen.MarkerName> onMarkerClick) {
        this.onEditsMutated = onEditsMutated;
        this.onMarkerClick = onMarkerClick;
    }

    /** Retires the cached timeline texture safely when the controls screen closes. */
    void retire() {
        if (staticLayer != null) {
            staticLayer.retire();
            staticLayer = null;
        }
    }

    void layout(int x, int y, int w) {
        if (this.x != x || this.y != y || this.w != w) measuredText = null;
        this.x = x;
        this.y = y;
        this.w = w;
        this.trackX = x + SIDE_PAD;
        this.trackW = Math.max(16f, w - 2f * SIDE_PAD);
    }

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
        return mx >= x && mx < x + w && my >= y - 1 && my <= y + HEIGHT + 1;
    }

    /** Screen Y center for a given lane kind, used by picking, rendering and the acceptance probe. */
    float laneCenterY(ItemKind kind) {
        return switch (kind) {
            case IN_HANDLE, OUT_HANDLE -> y + TRACK_Y + TRACK_H * 0.75f;
            case OVERVIEW -> y + OVERVIEW_Y + OVERVIEW_H * 0.5f;
            case CAMERA_KEY -> y + CAMERA_Y + CAMERA_H * 0.5f;
            case SPEED_KEY -> y + SPEED_Y + SPEED_H * 0.5f;
            case TIME_KEY -> y + TIME_Y + TIME_H * 0.5f;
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

        // Dynamic scrub track base + progress bar (drawn underneath the cached marks/handles layer).
        float by = y + BAR_Y;
        RenderUtil.drawRoundedRectAA(g, trackX, by, trackW, BAR_H, AuroraTheme.RADIUS,
                ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT));
        long playOffset = dragMode == DragMode.SCRUB && scrubOffsetMs >= 0 ? scrubOffsetMs : s.positionFromStart();
        float fillRight = clampF(view.msToX(playOffset, trackX, trackW), trackX, trackX + trackW);
        if (fillRight > trackX) {
            RenderUtil.drawRoundedRectAA(g, trackX, by, fillRight - trackX, BAR_H, AuroraTheme.RADIUS,
                    ThemeManager.color(ThemeToken.ACCENT));
        }

        // Cached static timeline geometry (overview/ruler, range, cuts, markers, handles, key lanes).
        // The capture sink rasterizes in menu pixels, which can differ from the HUD scale.
        float scale = MenuScaleContext.activeScale();
        int physW = Math.max(1, Math.round(w * scale));
        int physH = Math.max(1, Math.round(HEIGHT * scale));
        if (staticLayer == null) staticLayer = new UiLayerCache();
        staticLayer.ensureSize(physW, physH);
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
                renderOverviewOrRulerStatic(g, s, view, startMs, durationMs);
                renderScrubLaneStatic(g, s, view, startMs);
                renderKeyLanes(g, s, view, startMs);
            } finally {
                RenderUtil.endCapture(prev);
                x = savedX;
                y = savedY;
                trackX = savedTrackX;
            }
            staticLayer.commit(ver);
        }
        staticLayer.blitAt(g, x, y, w, HEIGHT);

        // Dynamic playhead tick in overview (when zoomed), crosshair and playhead line.
        if (view.isZoomed()) {
            float phFrac = clampF((float) s.positionFromStart() / durationMs, 0f, 1f);
            RenderUtil.drawRoundedRectAA(g, trackX + trackW * phFrac - 0.5f, y + OVERVIEW_Y, 1f, OVERVIEW_H,
                    AuroraTheme.RADIUS, ThemeManager.color(ThemeToken.ON_SURFACE));
        }
        renderPlayheadAndCrosshair(g, s, view);
    }

    private long staticLayerVersion(MemoryViewer.Session s, MemoryTimelineView view, float scale) {
        long h = ThemeManager.generation();
        h = h * 31L + w;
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

    private void renderOverviewOrRulerStatic(GuiGraphicsExtractor g, MemoryViewer.Session s, MemoryTimelineView view,
                                             long startMs, long durationMs) {
        float oy = y + OVERVIEW_Y;
        if (view.isZoomed()) {
            int trackBg = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT), 0x80);
            RenderUtil.drawRoundedRectAA(g, trackX, oy, trackW, OVERVIEW_H, AuroraTheme.RADIUS, trackBg);
            // Tiny in/out range preview inside the overview.
            if (s.edits.inMs >= 0 || s.edits.outMs >= 0) {
                float inFrac = clampF((float) (effectiveInMs(s) - startMs) / durationMs, 0f, 1f);
                float outFrac = clampF((float) (effectiveOutMs(s) - startMs) / durationMs, 0f, 1f);
                if (outFrac > inFrac) {
                    RenderUtil.drawRoundedRectAA(g, trackX + trackW * inFrac, oy,
                            Math.max(1f, trackW * (outFrac - inFrac)), OVERVIEW_H, AuroraTheme.RADIUS,
                            MemoryTimelineMarks.rangeBandColor());
                }
            }
            // Visible window thumb.
            float winX = trackX + trackW * view.overviewStartFraction();
            float winW = Math.max(6f, trackW * view.overviewSpanFraction());
            if (winX + winW > trackX + trackW) winX = trackX + trackW - winW;
            boolean active = dragMode == DragMode.OVERVIEW_PAN || hoverKind == ItemKind.OVERVIEW;
            int thumbColor = active
                    ? ThemeManager.color(ThemeToken.ACCENT_HOVER)
                    : ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ACCENT), 0xCC);
            RenderUtil.drawRoundedRectAA(g, winX, oy, winW, OVERVIEW_H, AuroraTheme.RADIUS, thumbColor);
            return;
        }
        // Unzoomed: quiet ruler ticks along the top edge.
        long step = view.rulerStepMs(trackW);
        int tickColor = ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT);
        long first = ((long) Math.ceil(view.viewStartMs() / step)) * step;
        double end = view.viewEndMs();
        for (long t = first; t <= end; t += step) {
            float tx = view.msToX(t, trackX, trackW);
            if (tx < trackX - 0.5f || tx > trackX + trackW + 0.5f) continue;
            RenderUtil.drawRoundedRectAA(g, tx - 0.5f, oy + 1f, 1f, OVERVIEW_H - 1f, AuroraTheme.RADIUS, tickColor);
        }
    }

    private void renderScrubLaneStatic(GuiGraphicsExtractor g, MemoryViewer.Session s, MemoryTimelineView view,
                                       long startMs) {
        float ty = y + TRACK_Y;

        // In/Out range band (live preview while dragging a handle).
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

    private void renderKeyLanes(GuiGraphicsExtractor g, MemoryViewer.Session s, MemoryTimelineView view, long startMs) {
        int rail = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.BORDER), 0x88);
        int camColor = MemoryTimelineMarks.cameraKeyColor();
        int spdColor = MemoryTimelineMarks.speedKeyColor();
        int timColor = MemoryTimelineMarks.timeKeyColor();
        int accent = ThemeManager.color(ThemeToken.ACCENT);
        int onSurface = ThemeManager.color(ThemeToken.ON_SURFACE);

        // Left 2 px lane color tags + subtle horizontal center rails.
        RenderUtil.drawRoundedRectAA(g, x, y + CAMERA_Y + 1f, 2f, CAMERA_H - 2f, AuroraTheme.RADIUS, camColor);
        RenderUtil.drawRoundedRectAA(g, trackX, y + CAMERA_Y + CAMERA_H * 0.5f - 0.5f, trackW, 1f, AuroraTheme.RADIUS, rail);

        RenderUtil.drawRoundedRectAA(g, x, y + SPEED_Y + 0.5f, 2f, SPEED_H - 1f, AuroraTheme.RADIUS, spdColor);
        RenderUtil.drawRoundedRectAA(g, trackX, y + SPEED_Y + SPEED_H * 0.5f - 0.5f, trackW, 1f, AuroraTheme.RADIUS, rail);

        RenderUtil.drawRoundedRectAA(g, x, y + TIME_Y + 0.5f, 2f, TIME_H - 1f, AuroraTheme.RADIUS, timColor);
        RenderUtil.drawRoundedRectAA(g, trackX, y + TIME_Y + TIME_H * 0.5f - 0.5f, trackW, 1f, AuroraTheme.RADIUS, rail);

        drawKeys(g, view, startMs, s.edits.camera, k -> k.timeMs, ItemKind.CAMERA_KEY,
                y + CAMERA_Y + CAMERA_H * 0.5f, 5f, camColor, accent);
        drawKeys(g, view, startMs, s.edits.speedKeys, k -> k.timeMs, ItemKind.SPEED_KEY,
                y + SPEED_Y + SPEED_H * 0.5f, 4f, spdColor, onSurface);
        drawKeys(g, view, startMs, s.edits.timeKeys, k -> k.timeMs, ItemKind.TIME_KEY,
                y + TIME_Y + TIME_H * 0.5f, 4f, timColor, onSurface);
    }

    private <T> void drawKeys(GuiGraphicsExtractor g, MemoryTimelineView view, long startMs,
                              List<T> keys, ToLongFunction<T> time, ItemKind kind,
                              float cy, float size, int color, int outline) {
        if (keys.isEmpty()) return;
        boolean dragging = dragMode == DragMode.ITEM && dragKind == kind;
        int active = dragging ? dragIndex : dragMode == DragMode.NONE && hoverKind == kind ? hoverIndex : -1;
        float left = trackX - 3f, right = trackX + trackW + 3f;
        int i = view.firstAtX(keys, time, startMs, trackX, trackW, left);
        while (i < keys.size()) {
            float x = view.msToX(time.applyAsLong(keys.get(i)) - startMs, trackX, trackW);
            if (x > right) break;
            if (i++ == active) continue;
            drawKeyDot(g, x, cy, size, color, outline, false);
            // At low zoom, skip keys sharing the same pixel column without walking the whole cluster.
            float next = Math.round(x) + 0.5f;
            if (i < keys.size() && view.msToX(time.applyAsLong(keys.get(i)) - startMs, trackX, trackW) < next)
                i = view.firstAtX(keys, time, startMs, trackX, trackW, next);
        }
        // Keep the hover ring on top and keep a dragged key visible when its old position pans away.
        if (active >= 0 && active < keys.size()) {
            long at = dragging ? dragCurrentMs : time.applyAsLong(keys.get(active));
            float x = view.msToX(at - startMs, trackX, trackW);
            if (x >= left && x <= right) drawKeyDot(g, x, cy, size, color, outline, true);
        }
    }

    private static void drawKeyDot(GuiGraphicsExtractor g, float cx, float cy, float size,
                                   int fill, int outline, boolean hot) {
        if (hot) {
            float ring = size + 2f;
            RenderUtil.drawRoundedRectAA(g, cx - ring * 0.5f, cy - ring * 0.5f, ring, ring, AuroraTheme.RADIUS, outline);
        }
        RenderUtil.drawRoundedRectAA(g, cx - size * 0.5f, cy - size * 0.5f, size, size, AuroraTheme.RADIUS, fill);
    }

    private void renderPlayheadAndCrosshair(GuiGraphicsExtractor g, MemoryViewer.Session s, MemoryTimelineView view) {
        // Hover crosshair (subtle 1 px hairline across track and key lanes).
        if (dragMode == DragMode.NONE && pointerInside) {
            int cross = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED), 0x80);
            RenderUtil.drawRoundedRectAA(g, pointerX - 0.5f, y + TRACK_Y, 1f, HEIGHT - TRACK_Y, AuroraTheme.RADIUS, cross);
        }

        // Playhead line spanning scrub track and all key lanes.
        long playOffset = dragMode == DragMode.SCRUB && scrubOffsetMs >= 0 ? scrubOffsetMs : s.positionFromStart();
        float px = view.msToX(playOffset, trackX, trackW);
        if (px >= trackX - 1f && px <= trackX + trackW + 1f) {
            int headColor = (dragMode == DragMode.ITEM && dragSnappedPlayhead)
                    ? ThemeManager.color(ThemeToken.ACCENT)
                    : ThemeManager.color(ThemeToken.ON_SURFACE);
            RenderUtil.drawRoundedRectAA(g, px - 2.5f, y + TRACK_Y - 1f, 5f, 2f, AuroraTheme.RADIUS, headColor);
            RenderUtil.drawRoundedRectAA(g, px - 0.5f, y + TRACK_Y, 1.5f, HEIGHT - TRACK_Y, AuroraTheme.RADIUS, headColor);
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
        int limit = (roomAbove ? w : right - left) - 2 * PILL_PAD_X;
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
        long extra = itemExtraSignature(s, kind, index);
        if (cachedPillKind == kind && cachedPillIndex == index && cachedPillMs == offsetMs
                && cachedPillExtra == extra && cachedPillEdits == s.editsJson) {
            return cachedPillText;
        }
        cachedPillKind = kind;
        cachedPillEdits = s.editsJson;
        cachedPillIndex = index;
        cachedPillMs = offsetMs;
        cachedPillExtra = extra;
        String time = MemoryTimelineView.formatPrecise(offsetMs);
        cachedPillText = switch (kind) {
            case IN_HANDLE -> "In" + MemoryText.SEPARATOR + time;
            case OUT_HANDLE -> "Out" + MemoryText.SEPARATOR + time;
            case CAMERA_KEY -> "Camera key" + MemoryText.SEPARATOR + time;
            case SPEED_KEY -> {
                String spd = index >= 0 && index < s.edits.speedKeys.size()
                        ? " " + MemoryKeys.speedLabel(s.edits.speedKeys.get(index).value) : "";
                yield "Speed" + spd + MemoryText.SEPARATOR + time;
            }
            case TIME_KEY -> {
                String tod = index >= 0 && index < s.edits.timeKeys.size()
                        ? " " + MemoryVisuals.dayTimeLabel(Math.round(s.edits.timeKeys.get(index).value)) : "";
                yield "Time" + tod + MemoryText.SEPARATOR + time;
            }
            case MARKER -> {
                String label = index >= 0 && index < s.edits.markers.size() ? s.edits.markers.get(index).displayName() : "";
                yield time + MemoryText.SEPARATOR + (label.isEmpty() ? "Click to name marker" : label);
            }
            case RECORDED_MARKER -> {
                var flag = index >= 0 && index < s.timeline.markers().size() ? s.timeline.markers().get(index) : null;
                if (flag != null && flag.cue() != MemoryTimeline.Cue.RECORDED)
                    yield "Pulsar" + MemoryText.SEPARATOR + flag.label() + MemoryText.SEPARATOR + time;
                String label = flag == null ? "" : s.edits.recordedName(flag);
                if (label.isEmpty() && flag != null && flag.label() != null && !"Marker".equals(flag.label()))
                    label = flag.label();
                yield time + MemoryText.SEPARATOR + (label.isBlank() ? "Right-click to name recorded marker"
                        : label + MemoryText.SEPARATOR + "Right-click to rename");
            }
            default -> time;
        };
        return cachedPillText;
    }

    private static long itemExtraSignature(MemoryViewer.Session s, ItemKind kind, int index) {
        if (kind == ItemKind.SPEED_KEY && index >= 0 && index < s.edits.speedKeys.size()) {
            return Double.doubleToRawLongBits(s.edits.speedKeys.get(index).value);
        }
        if (kind == ItemKind.TIME_KEY && index >= 0 && index < s.edits.timeKeys.size()) {
            return Math.round(s.edits.timeKeys.get(index).value);
        }
        return 0L;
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

        if (relY < TRACK_Y - 1) {
            if (view.isZoomed()) {
                hoverKind = ItemKind.OVERVIEW;
                hoverX = clampF((float) mx, trackX, trackX + trackW);
            }
            return;
        }
        if (relY < CAMERA_Y - 1) {
            pickScrubLane(s, view, startMs, mx, relY > TRACK_Y + TRACK_H / 2f);
            return;
        }
        if (relY < SPEED_Y - 1) {
            pickKeyList(s.edits.camera, k -> k.timeMs, ItemKind.CAMERA_KEY, view, startMs, mx);
            return;
        }
        if (relY < TIME_Y - 1) {
            pickKeyList(s.edits.speedKeys, k -> k.timeMs, ItemKind.SPEED_KEY, view, startMs, mx);
            return;
        }
        pickKeyList(s.edits.timeKeys, k -> k.timeMs, ItemKind.TIME_KEY, view, startMs, mx);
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

    private <T> void pickKeyList(List<T> keys, ToLongFunction<T> time, ItemKind kind,
                                 MemoryTimelineView view, long startMs, double mx) {
        int i = view.keyAtX(keys, time, startMs, trackX, trackW, (float) mx, PICK_RADIUS_PX);
        if (i < 0) return;
        hoverKind = kind;
        hoverIndex = i;
        hoverOffsetMs = time.applyAsLong(keys.get(i)) - startMs;
        hoverX = view.msToX(hoverOffsetMs, trackX, trackW);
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

    boolean mouseClicked(MemoryViewer.Session s, double mx, double my, int button) {
        if (!hit(mx, my)) return false;
        MemoryTimelineView view = s.timelineView;
        view.syncDuration(s.timeline.durationMs());
        updateHover(s, mx, my);

        // Middle button: pan anywhere on the timeline.
        if (button == InputConstants.MOUSE_BUTTON_MIDDLE) {
            if (view.isZoomed()) {
                dragMode = DragMode.PAN;
                panLastX = mx;
            }
            return true;
        }

        // Right button: name a recorded flag, remove a key or added flag, or pan empty track.
        if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
            switch (hoverKind) {
                case CAMERA_KEY -> {
                    MemoryCamera.removeKeyframeAt(hoverIndex);
                    notifyMutated();
                    return true;
                }
                case SPEED_KEY -> {
                    MemoryKeys.removeSpeedKeyAt(hoverIndex);
                    notifyMutated();
                    return true;
                }
                case TIME_KEY -> {
                    MemoryKeys.removeTimeKeyAt(hoverIndex);
                    notifyMutated();
                    return true;
                }
                case MARKER -> {
                    MemoryViewer.removeMarker(hoverIndex);
                    notifyMutated();
                    return true;
                }
                case RECORDED_MARKER -> {
                    var flag = s.timeline.markers().get(hoverIndex);
                    if (flag.cue() == MemoryTimeline.Cue.RECORDED)
                        onMarkerClick.accept(MemoryInputScreen.MarkerName.recorded(s.edits, flag), hoverOffsetMs);
                    else MemoryNotices.record("Pulsar markers only appear during review");
                    return true;
                }
                default -> {
                    if (view.isZoomed()) {
                        dragMode = DragMode.PAN;
                        panLastX = mx;
                    }
                    return true;
                }
            }
        }

        if (button != InputConstants.MOUSE_BUTTON_LEFT) return false;

        // Left button on overview strip -> pan viewport directly.
        if (hoverKind == ItemKind.OVERVIEW && view.isZoomed()) {
            dragMode = DragMode.OVERVIEW_PAN;
            view.panOverviewTo(clampD((mx - trackX) / trackW, 0.0, 1.0));
            return true;
        }

        // Left button on a draggable item -> begin item drag.
        if (hoverKind == ItemKind.CAMERA_KEY || hoverKind == ItemKind.SPEED_KEY || hoverKind == ItemKind.TIME_KEY
                || hoverKind == ItemKind.MARKER || hoverKind == ItemKind.IN_HANDLE || hoverKind == ItemKind.OUT_HANDLE) {
            dragMode = DragMode.ITEM;
            dragKind = hoverKind;
            dragIndex = hoverIndex;
            dragOriginalMs = s.timeline.startMs() + hoverOffsetMs;
            dragCurrentMs = dragOriginalMs;
            dragStartX = mx;
            dragMoved = false;
            dragSnappedPlayhead = false;
            dragWasUnsetHandle = (hoverKind == ItemKind.IN_HANDLE && s.edits.inMs < 0)
                    || (hoverKind == ItemKind.OUT_HANDLE && s.edits.outMs < 0);
            return true;
        }

        // Otherwise left button scrubs the playhead (seeks on release).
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
        clearDrag();

        if (mode == DragMode.SCRUB && scrub >= 0) {
            MemoryViewer.seek(mc, s.timeline.startMs() + scrub);
            return true;
        }
        if (mode == DragMode.ITEM) {
            if (!moved) {
                if (kind == ItemKind.MARKER && index >= 0 && index < s.edits.markers.size()) {
                    var marker = s.edits.markers.get(index);
                    if (marker.timeMs == origMs) onMarkerClick.accept(MemoryInputScreen.MarkerName.added(marker), origMs - s.timeline.startMs());
                } else if (unsetHandle) MemoryViewer.seek(mc, origMs);
                return true;
            }
            if (currMs != origMs || unsetHandle) {
                switch (kind) {
                    case CAMERA_KEY -> MemoryCamera.moveKeyframe(index, currMs);
                    case SPEED_KEY -> MemoryKeys.moveSpeedKey(index, currMs);
                    case TIME_KEY -> MemoryKeys.moveTimeKey(index, currMs);
                    case MARKER -> MemoryViewer.moveMarker(index, currMs);
                    case IN_HANDLE -> MemoryViewer.moveIn(currMs);
                    case OUT_HANDLE -> MemoryViewer.moveOut(currMs);
                    default -> { }
                }
                notifyMutated();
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

    private void notifyMutated() {
        if (onEditsMutated != null) onEditsMutated.run();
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
            case CAMERA_KEY -> {
                for (MemoryEdits.CameraKeyframe k : s.edits.camera) {
                    long d = Math.abs(k.timeMs - target);
                    if (d <= bestDiff) { bestDiff = d; best = k.timeMs - startMs; }
                }
            }
            case SPEED_KEY -> {
                for (MemoryKeyTrack.Key k : s.edits.speedKeys) {
                    long d = Math.abs(k.timeMs - target);
                    if (d <= bestDiff) { bestDiff = d; best = k.timeMs - startMs; }
                }
            }
            case TIME_KEY -> {
                for (MemoryKeyTrack.Key k : s.edits.timeKeys) {
                    long d = Math.abs(k.timeMs - target);
                    if (d <= bestDiff) { bestDiff = d; best = k.timeMs - startMs; }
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
