package com.aurora.client.memory;

import java.util.List;
import java.util.function.ToLongFunction;

/**
 * Pure zoom, pan, coordinate and snapping math for the Memory editor timeline
 * (ADR 0012). All times are clip-relative offsets in milliseconds, in
 * {@code [0, durationMs]}.
 */
public final class MemoryTimelineView {
    /** Narrowest visible window when zoomed all the way in (about 5 s). */
    public static final long MIN_VISIBLE_MS = 5_000L;
    /** Whole-tick snap grid (one Minecraft tick). */
    public static final long TICK_MS = 50L;
    /** Pixel distance within which a dragged item snaps to the playhead. */
    public static final float PLAYHEAD_SNAP_PX = 6f;

    private static final long[] RULER_STEPS = {
            500L, 1_000L, 2_000L, 5_000L, 10_000L, 15_000L, 30_000L, 60_000L, 120_000L, 300_000L
    };

    private long durationMs;
    private double viewStartMs;
    private double viewSpanMs;

    public MemoryTimelineView(long durationMs) {
        this.durationMs = Math.max(1L, durationMs);
        this.viewStartMs = 0.0;
        this.viewSpanMs = this.durationMs;
    }

    /** Keeps the visible window valid if the clip's duration is synced later. */
    public void syncDuration(long durationMs) {
        long clamped = Math.max(1L, durationMs);
        if (clamped == this.durationMs) return;
        boolean full = !isZoomed();
        this.durationMs = clamped;
        if (full) {
            viewStartMs = 0.0;
            viewSpanMs = clamped;
        } else {
            viewSpanMs = clamp(viewSpanMs, minVisibleMs(), clamped);
            viewStartMs = clamp(viewStartMs, 0.0, clamped - viewSpanMs);
        }
    }

    public long durationMs() { return durationMs; }

    public double viewStartMs() { return viewStartMs; }

    public double viewSpanMs() { return viewSpanMs; }

    public double viewEndMs() { return viewStartMs + viewSpanMs; }

    public long minVisibleMs() { return Math.min(durationMs, MIN_VISIBLE_MS); }

    public double zoomFactor() { return durationMs / Math.max(1.0, viewSpanMs); }

    public boolean isZoomed() { return viewSpanMs < durationMs - 0.5; }

    /** Resets zoom and pan to the whole clip. */
    public void reset() {
        viewStartMs = 0.0;
        viewSpanMs = durationMs;
    }

    /**
     * Zooms by {@code factor} (> 1 zooms in, < 1 zooms out), keeping the time
     * at {@code cursorFraction} (in [0, 1] across the track) under the cursor.
     */
    public void zoomAt(double cursorFraction, double factor) {
        if (factor <= 0 || !Double.isFinite(factor)) return;
        double f = clamp(cursorFraction, 0.0, 1.0);
        double anchorMs = viewStartMs + f * viewSpanMs;
        double nextSpan = clamp(viewSpanMs / factor, minVisibleMs(), durationMs);
        viewSpanMs = nextSpan;
        viewStartMs = clamp(anchorMs - f * nextSpan, 0.0, durationMs - nextSpan);
    }

    /**
     * Sets an explicit zoom factor (1 = whole clip), anchored around
     * {@code anchorOffsetMs} (or the center of the current view if negative).
     */
    public void setZoom(double zoom, long anchorOffsetMs) {
        double z = Math.max(1.0, Double.isFinite(zoom) ? zoom : 1.0);
        double anchor = anchorOffsetMs >= 0
                ? clamp(anchorOffsetMs, 0.0, durationMs)
                : viewStartMs + viewSpanMs * 0.5;
        double fraction = viewSpanMs > 0 ? clamp((anchor - viewStartMs) / viewSpanMs, 0.0, 1.0) : 0.5;
        double nextSpan = clamp(durationMs / z, minVisibleMs(), durationMs);
        viewSpanMs = nextSpan;
        viewStartMs = clamp(anchor - fraction * nextSpan, 0.0, durationMs - nextSpan);
    }

    /** Pans the visible window by {@code deltaMs} (positive moves later in the clip). */
    public void panByMs(double deltaMs) {
        if (!Double.isFinite(deltaMs)) return;
        viewStartMs = clamp(viewStartMs + deltaMs, 0.0, Math.max(0.0, durationMs - viewSpanMs));
    }

    /**
     * Pans in response to dragging the track right by {@code deltaPx}: pulling
     * the track right shifts the visible window earlier, matching natural
     * direct-manipulation panning.
     */
    public void panByPixels(double deltaPx, float trackW) {
        if (trackW <= 0 || !isZoomed()) return;
        panByMs(-deltaPx / trackW * viewSpanMs);
    }

    /** Moves the visible window so its start sits at {@code startMs}, clamped. */
    public void setViewStartMs(double startMs) {
        if (!Double.isFinite(startMs)) return;
        viewStartMs = clamp(startMs, 0.0, Math.max(0.0, durationMs - viewSpanMs));
    }

    /** Centers the visible window at {@code clipFraction} (in [0, 1]) of the whole clip. */
    public void panOverviewTo(double clipFraction) {
        double f = clamp(clipFraction, 0.0, 1.0);
        double center = f * durationMs;
        viewStartMs = clamp(center - viewSpanMs * 0.5, 0.0, Math.max(0.0, durationMs - viewSpanMs));
    }

    /** Screen X for clip-relative {@code offsetMs} (may lie outside the track when zoomed). */
    public float msToX(long offsetMs, float trackX, float trackW) {
        return trackX + (float) ((offsetMs - viewStartMs) / Math.max(1.0, viewSpanMs) * trackW);
    }

    /** Lower bound in rendered coordinates, including off-screen keys and sub-millisecond pixels. */
    <T> int firstAtX(List<T> keys, ToLongFunction<T> time, long startMs, float trackX, float trackW, float x) {
        int lo = 0, hi = keys.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (msToX(time.applyAsLong(keys.get(mid)) - startMs, trackX, trackW) < x) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /** Pick the nearest visible dot, preferring the first key on ties as in track order. */
    <T> int keyAtX(List<T> keys, ToLongFunction<T> time, long startMs,
                   float trackX, float trackW, float x, float radius) {
        int right = firstAtX(keys, time, startMs, trackX, trackW, x);
        float after = right < keys.size()
                ? msToX(time.applyAsLong(keys.get(right)) - startMs, trackX, trackW) - x
                : Float.POSITIVE_INFINITY;
        if (right > 0) {
            float left = msToX(time.applyAsLong(keys.get(right - 1)) - startMs, trackX, trackW);
            if (x - left <= radius && x - left <= after)
                return firstAtX(keys, time, startMs, trackX, trackW, left);
        }
        return after <= radius ? right : -1;
    }

    /** Clip-relative time in ms for screen coordinate {@code x}, clamped to the clip. */
    public long xToMs(double x, float trackX, float trackW) {
        if (trackW <= 0) return 0L;
        double raw = viewStartMs + (x - trackX) / trackW * viewSpanMs;
        return Math.round(clamp(raw, 0.0, durationMs));
    }

    /** Whether {@code offsetMs} falls inside the visible window (with {@code padMs} margin). */
    public boolean isVisible(long offsetMs, long padMs) {
        return offsetMs >= viewStartMs - padMs && offsetMs <= viewEndMs() + padMs;
    }

    /** Fraction [0, 1] of the whole clip where the visible window begins. */
    public float overviewStartFraction() {
        return (float) clamp(viewStartMs / Math.max(1.0, durationMs), 0.0, 1.0);
    }

    /** Fraction [0, 1] of the whole clip covered by the visible window. */
    public float overviewSpanFraction() {
        return (float) clamp(viewSpanMs / Math.max(1.0, durationMs), 0.0, 1.0);
    }

    /**
     * Snaps {@code rawOffsetMs} to {@code playheadOffsetMs} when its screen X
     * is within {@link #PLAYHEAD_SNAP_PX} of the playhead (and the playhead is
     * within {@code [minOffsetMs, maxOffsetMs]}), otherwise snaps to the
     * nearest 50 ms tick, clamped to {@code [minOffsetMs, maxOffsetMs]}.
     */
    public long snap(long rawOffsetMs, long playheadOffsetMs, float trackX, float trackW,
                     long minOffsetMs, long maxOffsetMs) {
        long lo = Math.max(0L, Math.min(minOffsetMs, durationMs));
        long hi = Math.max(lo, Math.min(maxOffsetMs, durationMs));
        if (playheadOffsetMs >= lo && playheadOffsetMs <= hi && trackW > 0) {
            float rawX = msToX(rawOffsetMs, trackX, trackW);
            float playX = msToX(playheadOffsetMs, trackX, trackW);
            if (Math.abs(rawX - playX) <= PLAYHEAD_SNAP_PX) {
                return playheadOffsetMs;
            }
        }
        long snapped = Math.round(rawOffsetMs / (double) TICK_MS) * TICK_MS;
        return Math.max(lo, Math.min(hi, snapped));
    }

    /** Whether {@code snappedOffsetMs} snapped onto the playhead. */
    public boolean isSnappedToPlayhead(long rawOffsetMs, long playheadOffsetMs, float trackX, float trackW,
                                       long minOffsetMs, long maxOffsetMs) {
        long lo = Math.max(0L, Math.min(minOffsetMs, durationMs));
        long hi = Math.max(lo, Math.min(maxOffsetMs, durationMs));
        if (playheadOffsetMs < lo || playheadOffsetMs > hi || trackW <= 0) return false;
        return Math.abs(msToX(rawOffsetMs, trackX, trackW) - msToX(playheadOffsetMs, trackX, trackW)) <= PLAYHEAD_SNAP_PX;
    }

    /** Spacing in ms between major ruler ticks for the current zoom and track width. */
    public long rulerStepMs(float trackW) {
        if (trackW <= 0) return 10_000L;
        for (long step : RULER_STEPS) {
            if (step / Math.max(1.0, viewSpanMs) * trackW >= 36.0) return step;
        }
        return RULER_STEPS[RULER_STEPS.length - 1];
    }

    private static final java.util.regex.Pattern TIME = java.util.regex.Pattern.compile(
            "(?:(\\d{1,14}):([0-5]\\d)|(\\d{1,15}))(?:[.,](\\d{1,3}))?");

    /** Whole seconds or minutes:seconds, optionally followed by up to three decimal places. */
    public static long parseTime(String input) {
        if (input == null) return -1;
        var match = TIME.matcher(input.strip());
        if (!match.matches()) return -1;
        // The digit limits keep both multiplications inside long even for pasted text.
        long seconds = match.group(1) == null ? Long.parseLong(match.group(3))
                : Long.parseLong(match.group(1)) * 60 + Long.parseLong(match.group(2));
        String fraction = match.group(4);
        int ms = fraction == null ? 0 : Integer.parseInt((fraction + "00").substring(0, 3));
        return seconds * 1000 + ms;
    }

    /** Preserve the exact position when accepting the prefilled field without editing. */
    public static String inputTime(long offsetMs) {
        return formatPrecise(offsetMs) + (offsetMs % 10 == 0 ? "" : Long.toString(offsetMs % 10));
    }

    /** Navigation should reveal a distant target without disturbing a visible one or changing zoom. */
    public void reveal(long offsetMs) {
        if (offsetMs < viewStartMs || offsetMs > viewEndMs()) setViewStartMs(offsetMs - viewSpanMs / 2);
    }

    /** Fixed-width time readout to centiseconds: {@code 12_450} -> {@code "0:12.45"}. */
    public static String formatPrecise(long offsetMs) {
        long total = Math.max(0L, offsetMs);
        long sec = total / 1_000L;
        long cs = (total % 1_000L) / 10L;
        long min = sec / 60L;
        long rem = sec % 60L;
        StringBuilder sb = new StringBuilder(8);
        sb.append(min).append(':');
        if (rem < 10) sb.append('0');
        sb.append(rem).append('.');
        if (cs < 10) sb.append('0');
        sb.append(cs);
        return sb.toString();
    }

    /** Short zoom readout ({@code "2.5×"}, {@code "4×"}), or empty when showing the whole clip. */
    public String formatZoom() {
        if (!isZoomed()) return "";
        double z = Math.round(zoomFactor() * 10.0) / 10.0;
        if (z == Math.rint(z)) return ((int) z) + "×";
        return z + "×";
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
