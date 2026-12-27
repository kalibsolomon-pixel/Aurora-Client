package com.aurora.client.ui.util;

import java.util.List;
import com.aurora.client.port.TextMetrics;

/** Immutable, pre-paint row measurement shared by layout, paint and pointer routing. */
public record SettingRowLayout(int height, List<String> lines, UiDensity.Rect label,
                               UiDensity.Rect control, UiDensity.Rect value, boolean inline) {
    public enum Kind { BOOLEAN, SLIDER, ENUM, KEYBIND, COLOR, BUTTON, ACTION, SECTION }
    /** Slider value readout column. */
    public static final int VALUE_W = 42;
    /** A colour row's hex value column, wide enough for {@code #RRGGBBAA}. */
    public static final int HEX_W = 56;
    /** Track inset for the knob's radius, so a knob at either end lands on the row's control edge,
     * the same right edge every toggle, field and swatch ends on (UI polish 2026-11-14; was 8). */
    public static final int KNOB_RESERVE = 5;
    /** Slider track lengths (owner direction 2026-11-14): a dropdown's width, and half that for a
     * slider with at most {@link #SHORT_STEPS} positions. A track never spans the row. */
    public static final int TRACK_W = UiDensity.ENUM_W, SHORT_TRACK_W = UiDensity.ENUM_W / 2, SHORT_STEPS = 10;

    /** A slider label column, before its text inset, that still holds the reset action and some text. */
    static final int MIN_SLIDER_LABEL = 32;

    /** {@link #TRACK_W}, or {@link #SHORT_TRACK_W} for a slider with few positions. */
    public static int trackWidth(int steps) { return steps > 0 && steps <= SHORT_STEPS ? SHORT_TRACK_W : TRACK_W; }

    public static SettingRowLayout measure(Kind kind, String text, int width, int lineHeight,
                                           TextMetrics measure) {
        return measure(kind, text, width, lineHeight, measure, TRACK_W);
    }

    /** {@code trackW}: a slider's track length ({@link #trackWidth}); other kinds ignore it. */
    public static SettingRowLayout measure(Kind kind, String text, int width, int lineHeight,
                                           TextMetrics measure, int trackW) {
        return measure(kind, text, width, lineHeight, measure, trackW, UiDensity.SIMPLE_ROW);
    }

    public static SettingRowLayout measure(Kind kind, String text, int width, int lineHeight,
                                           TextMetrics measure, int trackW, int minimumHeight) {
        int pad = 8, gap = 8;
        int controlW = switch (kind) {
            case BOOLEAN -> UiDensity.TOGGLE_W; case ENUM -> UiDensity.ENUM_W; case KEYBIND, BUTTON -> UiDensity.KEY_W;
            case ACTION -> UiDensity.ACTION_W;
            case COLOR -> UiDensity.SWATCH_W; case SLIDER -> 152; case SECTION -> 0;
        };
        int controlH = switch (kind) {
            case BOOLEAN -> UiDensity.TOGGLE_H; case COLOR -> UiDensity.SWATCH_H; default -> UiDensity.FIELD_H;
        };
        int labelW = Math.max(1, width - 2 * pad - controlW - gap);
        boolean inline = true;
        int h = minimumHeight;
        UiDensity.Rect value = new UiDensity.Rect(0, 0, 0, 0);
        if (kind == Kind.SECTION) labelW = Math.max(1, width - 16);
        // A colour row prints its value (#RRGGBB, or #RRGGBBAA) just before the swatch (2026-11-14).
        if (kind == Kind.COLOR) labelW = Math.max(1, labelW - HEX_W - gap);
        if (kind == Kind.SLIDER) {
            // One inline slider row everywhere (owner direction 2026-11-14): the label, then the
            // value right-aligned against a bounded track whose knob ends on the control edge
            // switches and fields share. A full-width track was a long line with little meaning,
            // most of all for a slider with a handful of positions.
            inline = true;
            controlW = Math.max(1, Math.min(trackW, width - 2 * pad - 2 * KNOB_RESERVE - VALUE_W - 2 * gap));
            h = Math.max(h, UiDensity.INLINE_SLIDER);
            int valueX = width - pad - KNOB_RESERVE - controlW - KNOB_RESERVE - gap - VALUE_W;
            labelW = Math.max(1, valueX - gap - pad);
            // A narrow row (the frame room of 2026-11-18) shortens the track, never below the short
            // track, before the label loses the room its reset action needs.
            int shrink = Math.min(MIN_SLIDER_LABEL - labelW, controlW - SHORT_TRACK_W);
            if (shrink > 0) {
                controlW -= shrink;
                valueX += shrink;
                labelW += shrink;
            }
            value = new UiDensity.Rect(valueX, 0, VALUE_W, h);
        }
        labelW = Math.max(1, labelW - 4); // previous design's 12px text inset
        // ADR 0011: rows take the larger of the UiDensity token or lineHeight + 8.
        h = Math.max(h, lineHeight + 8);
        List<String> lines = WordWrap.lines(text, labelW, 2, measure);
        if (lines.size() > 1) h = Math.max(h, Math.max(UiDensity.STACKED_ROW, lines.size() * (lineHeight + 1) + 4));
        int labelH = h;
        UiDensity.Rect label = new UiDensity.Rect(pad + 4, 0, labelW, labelH);
        if (kind == Kind.SLIDER && h > UiDensity.INLINE_SLIDER) value = new UiDensity.Rect(value.x(), 0, value.width(), h);
        UiDensity.Rect control = kind == Kind.SLIDER
                ? new UiDensity.Rect(width - pad - KNOB_RESERVE - controlW, h / 2 - 2, controlW, 4)
                : new UiDensity.Rect(Math.max(pad, width - pad - controlW), (h - controlH) / 2, controlW, controlH);
        return new SettingRowLayout(h, List.copyOf(lines), label, control, value, inline);
    }

    /** Combine the reserved hex and swatch columns into a single, row-high color picker target. */
    public SettingRowLayout colorField() {
        int right = control.x() + control.width();
        int width = control.width() + HEX_W + 8;
        var field = new UiDensity.Rect(right - width, (height - UiDensity.FIELD_H) / 2, width, UiDensity.FIELD_H);
        return new SettingRowLayout(height, lines, label, field, value, inline);
    }

    /** Keep the same track across neighboring rows and reserve space for the label and reset arrow. */
    public static int inspectorTrackWidth(int width, int preferred) {
        int available = width - 2 * 8 - 2 * KNOB_RESERVE - VALUE_W - 2 * 8 - 4;
        // Full-width sliders can use the space after a caption-sized label column.
        int limit = Math.max(width / 2, available - 132);
        return Math.min(preferred, Math.max(36, Math.min(available - 78, limit)));
    }

    /** Swap the track and readout while reserving the same space for both knob endpoints. */
    public SettingRowLayout trailingSliderValue() {
        int right = control.x() + control.width() + KNOB_RESERVE;
        var track = new UiDensity.Rect(value.x() + KNOB_RESERVE, control.y(), control.width(), control.height());
        var readout = new UiDensity.Rect(right - value.width(), value.y(), value.width(), value.height());
        return new SettingRowLayout(height, lines, label, track, readout, inline);
    }

    /** Drop the control to its own line if whole words do not fit beside it.
     * Use the same boxes for painting, hit tests, value editing and focus. */
    public SettingRowLayout stackIfClipped(String text, int width, int lineHeight, int subtitleHeight,
                                            boolean reset, TextMetrics measure) {
        boolean clipped = false;
        for (int i = 0, n = lines.size(); i < n; i++) {
            if (lines.get(i).endsWith("…")) { clipped = true; break; }
        }
        if (!clipped) return this;
        int room = Math.max(1, width - label.x() - 8 - (reset ? RESET_W + RESET_GAP : 0));
        if (room <= label.width()) return this;
        var full = WordWrap.lines(text, room, 3, measure);
        int top = full.size() * (lineHeight + 1) + subtitleHeight + 5;
        int band = Math.max(UiDensity.SIMPLE_ROW, control.height() + 4);
        var name = new UiDensity.Rect(label.x(), 0, room + (reset ? RESET_W + RESET_GAP : 0), top);
        var face = new UiDensity.Rect(control.x(), top + (band - control.height()) / 2,
                control.width(), control.height());
        var readout = new UiDensity.Rect(value.x(), top, value.width(), band);
        return new SettingRowLayout(top + band, full, name, face, readout, false);
    }

    /** Reserve live status/credit content without changing control dimensions. */
    public SettingRowLayout withSubtitle(int subtitleHeight, int lineHeight) {
        if (subtitleHeight <= 0) return this;
        int h = Math.max(height, lines.size() * (lineHeight + 1) + subtitleHeight + 4);
        return new SettingRowLayout(h, lines, new UiDensity.Rect(label.x(), 0, label.width(), h),
                new UiDensity.Rect(control.x(), (h - control.height()) / 2, control.width(), control.height()), value, inline);
    }

    public static final int RESET_W = 18, RESET_GAP = 4;

    /**
     * Keeps room for the reset action after the label's last line, so a modified row still shows
     * whole words (paired rows' half-width columns, 2026-12-06): when the last line and the action
     * do not fit the label column, the label wraps at the column less the action. When that would
     * cut a word, the label keeps its lines and the action takes a line of its own beneath them
     * (an empty last line). A taller label grows the row the way {@link #measure} does; the
     * control and value stay vertically centred.
     */
    public SettingRowLayout withResetRoom(String text, int lineHeight, TextMetrics measure) {
        int room = RESET_W + RESET_GAP;
        if (lines.isEmpty() || measure.width(lines.getLast()) + room <= label.width()) return this;
        List<String> wrapped = WordWrap.lines(text, Math.max(1, label.width() - room), 2, measure);
        if (!String.join(" ", wrapped).equals(WordWrap.normalizeSpaces(text))) {
            wrapped = new java.util.ArrayList<>(lines);
            wrapped.add("");
        }
        int h = height;
        if (wrapped.size() > 1) h = Math.max(h, Math.max(UiDensity.STACKED_ROW, wrapped.size() * (lineHeight + 1) + 4));
        UiDensity.Rect grownValue = value.width() > 0 ? new UiDensity.Rect(value.x(), 0, value.width(), h) : value;
        return new SettingRowLayout(h, List.copyOf(wrapped), new UiDensity.Rect(label.x(), 0, label.width(), h),
                new UiDensity.Rect(control.x(), (h - control.height()) / 2, control.width(), control.height()),
                grownValue, inline);
    }

    public record Reset(UiDensity.Rect label, UiDensity.Rect action) {}

    /** Fit the label first; the icon follows its fitted text, within the original label column.
     * Value and control columns never move, and an unmodified row uses its whole label column. */
    public static Reset reset(int x, int y, int labelWidth, int height, int fittedTextWidth) {
        int available = Math.max(0, labelWidth - RESET_W - RESET_GAP);
        int textWidth = Math.max(0, Math.min(available, fittedTextWidth));
        return new Reset(new UiDensity.Rect(x, y, available, height),
                new UiDensity.Rect(x + textWidth + RESET_GAP, y + (height - RESET_W) / 2, RESET_W, RESET_W));
    }

    /** A row-high (≥18px) pointer target around the control visual. */
    public UiDensity.Rect controlHit() {
        int h = Math.max(UiDensity.SIMPLE_ROW, control.height());
        return new UiDensity.Rect(control.x(), Math.max(0, control.y() - (h - control.height()) / 2), control.width(), h);
    }
}
