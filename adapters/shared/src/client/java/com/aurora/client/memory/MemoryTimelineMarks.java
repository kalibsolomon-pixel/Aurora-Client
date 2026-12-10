package com.aurora.client.memory;

import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * What a timeline shows besides progress, shared by the bar and the controls:
 * the in-to-out range, markers (recorded and added) and cuts.
 */
final class MemoryTimelineMarks {
    private MemoryTimelineMarks() {}

    /** Over a track at {@code x, y} of {@code w × h}; ticks stand {@code rise} px above and below it. */
    static void draw(GuiGraphicsExtractor g, MemoryViewer.Session s, float x, float y, float w, float h, float rise) {
        if (s.edits.inMs >= 0 || s.edits.outMs >= 0) {
            float from = s.fraction(s.edits.inMs >= 0 ? s.edits.inMs : s.timeline.startMs());
            float to = s.fraction(s.edits.outMs >= 0 ? s.edits.outMs : s.timeline.endMs());
            int band = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ACCENT), 0x66);
            RenderUtil.drawRoundedRectAA(g, x + w * from, y - rise, Math.max(1, w * (to - from)), h + 2 * rise, AuroraTheme.RADIUS, band);
        }
        int cut = ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED);
        for (long t : s.timeline.cuts()) {
            RenderUtil.drawRoundedRectAA(g, x + w * s.fraction(t) - 0.5f, y - rise, 1, h + 2 * rise, AuroraTheme.RADIUS, cut);
        }
        int marker = ThemeManager.color(ThemeToken.SEMANTIC_WARNING);
        for (long t : s.markerTimes) {
            RenderUtil.drawRoundedRectAA(g, x + w * s.fraction(t) - 1, y - rise, 2, h + 2 * rise, AuroraTheme.RADIUS, marker);
        }
    }
}
