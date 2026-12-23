package com.aurora.client.memory;

import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * What a timeline shows besides progress, shared by the HUD bar and the
 * editor timeline: the in-to-out range, markers (recorded and added), cuts,
 * and keys.
 */
final class MemoryTimelineMarks {
    private MemoryTimelineMarks() {}

    static int rangeBandColor() { return ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ACCENT), 0x55); }
    /** One shaded band per missing interval, with a stroke at each playable edge. */
    static void gap(GuiGraphicsExtractor g, float left, float right, float y, float height,
                    float minX, float maxX) {
        float a = Math.max(minX, left), b = Math.min(maxX, right);
        if (b < a) return;
        int edge = ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED);
        if (b - a > 2) {
            RenderUtil.drawRoundedRectAA(g, a, y, b - a, height, AuroraTheme.RADIUS,
                    ThemeManager.color(ThemeToken.SURFACE_INSET));
        }
        if (b - a >= 14 && height >= 5) {
            float mid = (a + b) / 2;
            int ink = ThemeManager.color(ThemeToken.ON_SURFACE);
            RenderUtil.drawRoundedRectAA(g, mid - 2, y + 1, 1.5f, height - 2, AuroraTheme.RADIUS, ink);
            RenderUtil.drawRoundedRectAA(g, mid + 0.5f, y + 1, 1.5f, height - 2, AuroraTheme.RADIUS, ink);
        }
        if (left >= minX) RenderUtil.drawRoundedRectAA(g, left - 0.5f, y, 1, height, AuroraTheme.RADIUS, edge);
        if (right <= maxX && right - left > 2)
            RenderUtil.drawRoundedRectAA(g, right - 0.5f, y, 1, height, AuroraTheme.RADIUS, edge);
    }
    static int keyColor(MemoryTrack track) {
        return switch (track) {
            case CAMERA -> ThemeManager.color(ThemeToken.ON_SURFACE);
            case FOV -> 0xFFE58FD0;
            case SPEED -> ThemeManager.color(ThemeToken.SEMANTIC_SUCCESS);
            case TIME -> ThemeManager.color(ThemeToken.ACCENT_MARKER);
            case SHAKE -> 0xFFF0A36B;
        };
    }
    static int markerColor() { return ThemeManager.color(ThemeToken.SEMANTIC_WARNING); }
    static int recordedMarkerColor() { return ThemeManager.withAlpha(ThemeManager.color(ThemeToken.SEMANTIC_WARNING), 0x99); }

    static int cueColor(MemoryTimeline.Marker marker, int recorded) {
        return switch (marker.cue()) {
            case RECORDED -> recorded;
            case HIT -> ThemeManager.color(ThemeToken.SEMANTIC_SUCCESS);
            case EMPTY -> ThemeManager.color(ThemeToken.SEMANTIC_ERROR);
            case BLOCKED -> ThemeManager.color(ThemeToken.ON_SURFACE);
            case UNCONFIRMED -> ThemeManager.color(ThemeToken.ACCENT_MARKER);
        };
    }

    /** Over a track at {@code x, y} of {@code w × h}; ticks stand {@code rise} px above and below it. */
    static void draw(GuiGraphicsExtractor g, MemoryViewer.Session s, float x, float y, float w, float h, float rise) {
        if (s.edits.inMs >= 0 || s.edits.outMs >= 0) {
            float from = s.fraction(s.edits.inMs >= 0 ? s.edits.inMs : s.timeline.startMs());
            float to = s.fraction(s.edits.outMs >= 0 ? s.edits.outMs : s.timeline.endMs());
            RenderUtil.drawRoundedRectAA(g, x + w * from, y - rise, Math.max(1, w * (to - from)), h + 2 * rise, AuroraTheme.RADIUS, rangeBandColor());
        }
        for (var gap : s.timeline.gaps()) {
            gap(g, x + w * s.fraction(gap.beforeMs()), x + w * s.fraction(gap.afterMs()),
                    y - rise, h + 2 * rise, x, x + w);
        }
        // Camera keys sit on the track, speed and lens keys tick above it, the rest below, so keys at one time stay apart.
        for (MemoryTrack track : MemoryTrack.values()) {
            if (!s.edits.enabled(track)) continue;
            int color = keyColor(track);
            float dot = h + 2;
            for (int i = 0; i < s.edits.keyCount(track); i++) {
                float at = x + w * s.fraction(s.edits.keyTime(track, i));
                switch (track) {
                    case CAMERA -> RenderUtil.drawRoundedRectAA(g, at - dot / 2, y + h / 2 - dot / 2, dot, dot, AuroraTheme.RADIUS, color);
                    case SPEED, FOV -> RenderUtil.drawRoundedRectAA(g, at - 1, y - rise - 1, 2, 1 + rise, AuroraTheme.RADIUS, color);
                    case TIME, SHAKE -> RenderUtil.drawRoundedRectAA(g, at - 1, y + h, 2, 1 + rise, AuroraTheme.RADIUS, color);
                }
            }
        }
        int recorded = recordedMarkerColor();
        float lastCue = Float.NEGATIVE_INFINITY;
        for (MemoryTimeline.Marker m : s.timeline.markers()) {
            float at = x + w * s.fraction(m.timeMs());
            if (m.cue() != MemoryTimeline.Cue.RECORDED) {
                if (at - lastCue < 2) continue;
                lastCue = at;
            }
            RenderUtil.drawRoundedRectAA(g, at - 1, y - rise, 2, h + 2 * rise, AuroraTheme.RADIUS, cueColor(m, recorded));
        }
        int marker = markerColor();
        for (MemoryEdits.Marker m : s.edits.markers) {
            RenderUtil.drawRoundedRectAA(g, x + w * s.fraction(m.timeMs) - 1, y - rise, 2, h + 2 * rise, AuroraTheme.RADIUS, marker);
        }
    }
}
