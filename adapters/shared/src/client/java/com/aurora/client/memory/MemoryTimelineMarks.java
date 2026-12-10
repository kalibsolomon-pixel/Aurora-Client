package com.aurora.client.memory;

import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * What a timeline shows besides progress, shared by the HUD bar and the
 * editor timeline: the in-to-out range, markers (recorded and added), cuts,
 * and camera, speed and time keys.
 */
final class MemoryTimelineMarks {
    private MemoryTimelineMarks() {}

    static int rangeBandColor() { return ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ACCENT), 0x55); }
    static int cutColor() { return ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED); }
    static int cameraKeyColor() { return ThemeManager.color(ThemeToken.ON_SURFACE); }
    static int speedKeyColor() { return ThemeManager.color(ThemeToken.SEMANTIC_SUCCESS); }
    static int timeKeyColor() { return ThemeManager.color(ThemeToken.ACCENT_MARKER); }
    static int markerColor() { return ThemeManager.color(ThemeToken.SEMANTIC_WARNING); }
    static int recordedMarkerColor() { return ThemeManager.withAlpha(ThemeManager.color(ThemeToken.SEMANTIC_WARNING), 0x99); }

    /** Over a track at {@code x, y} of {@code w × h}; ticks stand {@code rise} px above and below it. */
    static void draw(GuiGraphicsExtractor g, MemoryViewer.Session s, float x, float y, float w, float h, float rise) {
        if (s.edits.inMs >= 0 || s.edits.outMs >= 0) {
            float from = s.fraction(s.edits.inMs >= 0 ? s.edits.inMs : s.timeline.startMs());
            float to = s.fraction(s.edits.outMs >= 0 ? s.edits.outMs : s.timeline.endMs());
            RenderUtil.drawRoundedRectAA(g, x + w * from, y - rise, Math.max(1, w * (to - from)), h + 2 * rise, AuroraTheme.RADIUS, rangeBandColor());
        }
        int cut = cutColor();
        for (long t : s.timeline.cuts()) {
            RenderUtil.drawRoundedRectAA(g, x + w * s.fraction(t) - 0.5f, y - rise, 1, h + 2 * rise, AuroraTheme.RADIUS, cut);
        }
        // Camera keyframes: small dots centered on the track.
        int key = cameraKeyColor();
        float dot = h + 2;
        for (MemoryEdits.CameraKeyframe k : s.edits.camera) {
            RenderUtil.drawRoundedRectAA(g, x + w * s.fraction(k.timeMs) - dot / 2, y + h / 2 - dot / 2, dot, dot, AuroraTheme.RADIUS, key);
        }
        // Speed keys tick above the track; time keys tick below it so co-located keys stay distinct.
        int speedKey = speedKeyColor();
        for (MemoryKeyTrack.Key k : s.edits.speedKeys) {
            RenderUtil.drawRoundedRectAA(g, x + w * s.fraction(k.timeMs) - 1, y - rise - 1, 2, 1 + rise, AuroraTheme.RADIUS, speedKey);
        }
        int timeKey = timeKeyColor();
        for (MemoryKeyTrack.Key k : s.edits.timeKeys) {
            RenderUtil.drawRoundedRectAA(g, x + w * s.fraction(k.timeMs) - 1, y + h, 2, 1 + rise, AuroraTheme.RADIUS, timeKey);
        }
        int recorded = recordedMarkerColor();
        for (MemoryTimeline.Marker m : s.timeline.markers()) {
            RenderUtil.drawRoundedRectAA(g, x + w * s.fraction(m.timeMs()) - 1, y - rise, 2, h + 2 * rise, AuroraTheme.RADIUS, recorded);
        }
        int marker = markerColor();
        for (MemoryEdits.Marker m : s.edits.markers) {
            RenderUtil.drawRoundedRectAA(g, x + w * s.fraction(m.timeMs) - 1, y - rise, 2, h + 2 * rise, AuroraTheme.RADIUS, marker);
        }
    }
}
