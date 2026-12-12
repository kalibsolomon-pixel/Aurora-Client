package com.aurora.client.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MemoryTimelineViewTest {
    @Test void keyPickingMatchesTheFirstClosestRenderedDotAcrossZoomAndPan() {
        var view = new MemoryTimelineView(240_000);
        var times = new java.util.ArrayList<Long>();
        long start = 71_999;
        for (int i = 0; i < 600; i++) times.add(start + (i / 3) * 1200);
        for (double zoom : new double[]{1, 3.2, 12, 48}) {
            view.setZoom(zoom, 120_000);
            view.panByMs(1234.5);
            for (float x = 16; x < 421; x += 0.625f) {
                int expected = -1;
                float best = Float.POSITIVE_INFINITY;
                for (int i = 0; i < times.size(); i++) {
                    float distance = Math.abs(x - view.msToX(times.get(i) - start, 18, 400));
                    if (distance <= 6 && distance < best) {
                        expected = i;
                        best = distance;
                    }
                }
                assertEquals(expected, view.keyAtX(times, Long::longValue, start, 18, 400, x, 6));
            }
        }
    }

    @Test void zoomCentersOnCursorAndClampsToFiveSeconds() {
        MemoryTimelineView view = new MemoryTimelineView(60_000);
        assertFalse(view.isZoomed());
        assertEquals(1.0, view.zoomFactor(), 1e-6);

        // Zoom in 2x at the 25% mark (15 s): 15 s stays at 25% of the new 30 s window -> [7.5 s, 37.5 s].
        view.zoomAt(0.25, 2.0);
        assertTrue(view.isZoomed());
        assertEquals(30_000.0, view.viewSpanMs(), 1e-6);
        assertEquals(7_500.0, view.viewStartMs(), 1e-6);
        assertEquals(15_000L, view.xToMs(100 + 200 * 0.25, 100f, 200f));

        // Zoom all the way in: stops at 5 s visible.
        view.zoomAt(0.5, 100.0);
        assertEquals(MemoryTimelineView.MIN_VISIBLE_MS, view.viewSpanMs(), 1e-6);
        assertEquals(12.0, view.zoomFactor(), 1e-6);

        // Zoom all the way out: returns to the full clip.
        view.zoomAt(0.5, 0.01);
        assertFalse(view.isZoomed());
        assertEquals(0.0, view.viewStartMs(), 1e-6);
        assertEquals(60_000.0, view.viewSpanMs(), 1e-6);
    }

    @Test void shortClipsNeverZoomPastTheirDuration() {
        MemoryTimelineView view = new MemoryTimelineView(3_000);
        view.zoomAt(0.5, 4.0);
        assertFalse(view.isZoomed());
        assertEquals(3_000.0, view.viewSpanMs(), 1e-6);
        assertEquals(1.0, view.zoomFactor(), 1e-6);
    }

    @Test void panStaysInsideClipBounds() {
        MemoryTimelineView view = new MemoryTimelineView(60_000);
        view.setZoom(4.0, 30_000); // 15 s window centered on 30 s -> [22.5 s, 37.5 s]
        assertEquals(15_000.0, view.viewSpanMs(), 1e-6);
        assertEquals(22_500.0, view.viewStartMs(), 1e-6);

        // Dragging right by half the track pulls the window earlier by half a span.
        view.panByPixels(150, 300f);
        assertEquals(15_000.0, view.viewStartMs(), 1e-6);

        // Panning past start or end clamps cleanly.
        view.panByMs(-100_000);
        assertEquals(0.0, view.viewStartMs(), 1e-6);
        view.panByMs(100_000);
        assertEquals(45_000.0, view.viewStartMs(), 1e-6);

        view.panOverviewTo(0.5);
        assertEquals(22_500.0, view.viewStartMs(), 1e-6);
    }

    @Test void snapQuantizesToWholeTicksAndSnapsToPlayhead() {
        MemoryTimelineView view = new MemoryTimelineView(60_000);
        float trackX = 20f, trackW = 300f; // 200 ms per px

        // Far from playhead (at 30_000): rounds to nearest 50 ms tick.
        assertEquals(10_050L, view.snap(10_038L, 30_000L, trackX, trackW, 0L, 60_000L));
        assertEquals(10_000L, view.snap(10_024L, 30_000L, trackX, trackW, 0L, 60_000L));
        assertFalse(view.isSnappedToPlayhead(10_038L, 30_000L, trackX, trackW, 0L, 60_000L));

        // Within 6 px of playhead (<= 1200 ms at 200 ms/px): snaps to playhead.
        assertEquals(30_000L, view.snap(30_800L, 30_000L, trackX, trackW, 0L, 60_000L));
        assertTrue(view.isSnappedToPlayhead(30_800L, 30_000L, trackX, trackW, 0L, 60_000L));

        // Respects min/max bounds even if playhead is outside them.
        assertEquals(19_950L, view.snap(25_000L, 24_000L, trackX, trackW, 0L, 19_950L));
    }

    @Test void typedTimeIsDecimalAndRoundTripsExactClipPositions() {
        assertEquals(1250, MemoryTimelineView.parseTime(" 1.25 "));
        assertEquals(90400, MemoryTimelineView.parseTime("90,4"));
        assertEquals(125006, MemoryTimelineView.parseTime("2:05.006"));
        for (long ms : new long[]{0, 1, 9, 10, 99, 500, 59999, 60000, 3600001, 86_400_000})
            assertEquals(ms, MemoryTimelineView.parseTime(MemoryTimelineView.inputTime(ms)));
        for (var invalid : new String[]{"", "1:", "0:60", "1:02:03", "2.1234", "NaN", "1e2",
                "-1", "1.2.3", "9223372036854775807", "123456789012345:00"})
            assertEquals(-1, MemoryTimelineView.parseTime(invalid), invalid);
    }

    @Test void jumpsKeepTheZoomAndOnlyPanWhenNecessary() {
        var view = new MemoryTimelineView(60_000);
        view.setZoom(4, 0);
        view.reveal(9_000);
        assertEquals(0, view.viewStartMs());
        view.reveal(35_000);
        assertEquals(27_500, view.viewStartMs());
        view.reveal(60_000);
        assertEquals(60_000, view.viewEndMs());
        view.reveal(0);
        assertEquals(0, view.viewStartMs());
        assertEquals(4, view.zoomFactor());
    }

    @Test void formattingMatchesCentisecondsAndZoom() {
        assertEquals("0:00.00", MemoryTimelineView.formatPrecise(0));
        assertEquals("0:12.45", MemoryTimelineView.formatPrecise(12_450));
        assertEquals("1:05.05", MemoryTimelineView.formatPrecise(65_050));

        MemoryTimelineView view = new MemoryTimelineView(60_000);
        assertEquals("", view.formatZoom());
        view.setZoom(4.0, 0);
        assertEquals("4×", view.formatZoom());
        view.setZoom(2.5, 0);
        assertEquals("2.5×", view.formatZoom());
    }
}
