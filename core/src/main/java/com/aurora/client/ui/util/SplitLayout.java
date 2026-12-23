package com.aurora.client.ui.util;

/** Split menu geometry in Aurora units. Painting, focus and pointer routing use the same boxes. */
public record SplitLayout(UiDensity.Rect frame, int sidebar) {
    public static final int GAP = 10;
    public static final int FOOTER = 16;
    public static final int ROW = 28;

    private static final int MIN_WIDTH = 500, MIN_HEIGHT = 316;

    public static boolean fits(int width, int height) {
        return width >= MIN_WIDTH && height >= MIN_HEIGHT;
    }

    /** Keep a usable sidebar when a small framebuffer cannot fit the usual menu scale. */
    public static MenuScale.Space fit(MenuScale.Space space, int width, int height, boolean bitmap) {
        if (fits(space.auroraWidth(), space.auroraHeight())) return space;
        float limit = Math.min(Math.max(1, width) / (float) MIN_WIDTH, Math.max(1, height) / (float) MIN_HEIGHT);
        float scale = limit < 1 ? limit : bitmap ? 1 : MenuScale.floorQuarter(limit);
        return new MenuScale.Space(scale, space.guiScale(), scale / space.guiScale(),
                (int) Math.ceil(width / (double) scale), (int) Math.ceil(height / (double) scale),
                space.guiWidth(), space.guiHeight());
    }

    public static SplitLayout resolve(int width, int height) {
        int w = Math.min(694, width - 24);
        int h = Math.min(432, height - 24);
        // Grow navigation only after two 200-unit columns, their insets and the gutter fit.
        int pairedDetail = UiDensity.FRAME_EDGE + 14 + 2 * (200 + 16) + GAP;
        int sidebar = Math.min(w - 330, Math.clamp(w - pairedDetail, 164, 212));
        return new SplitLayout(new UiDensity.Rect((width - w) / 2, (height - h) / 2, w, h), sidebar);
    }

    public UiDensity.Rect detail() {
        return new UiDensity.Rect(frame.x() + sidebar, frame.y(), frame.width() - sidebar, frame.height());
    }

    public int sidebarHeight(int top) {
        return frame.y() + frame.height() - FOOTER - top;
    }

    /** A list of headings alone can pack more tightly than features with two-line names. */
    public static int sidebarRows(int height, int headingsOnly) {
        int normal = Math.max(1, (height + ROW / 2) / ROW);
        return Math.max(normal, Math.min(headingsOnly, height / 22));
    }

    /** Share rounding between rows so the last hit box ends exactly at the viewport edge. */
    public static int rowEdge(int slot, int slots, int height) {
        return (int) Math.floorDiv((long) slot * height + slots / 2, slots);
    }

    /** Fixed content coordinates keep row heights stable while the viewport moves. */
    public record Sidebar(int size, int slots, int span) {
        public int edge(int index) { return rowEdge(index, slots, span); }
        public int maxScroll() { return edge(Math.max(0, size - slots)); }
        public double step() { return 2.0 * span / slots; }

        /** Inverse of the rounded edges, including an exact hit on the next row. */
        public int rowAt(int pixel) {
            int index = (int) ((long) pixel * slots / span);
            return edge(index + 1) <= pixel ? index + 1 : index;
        }
    }

    /** Shorten the gaps between groups before disturbing the common control pitch. */
    public int groupGap() {
        return Math.clamp((frame.height() - 309) / 2, 6, GAP);
    }

    public int previewHeight() {
        return Math.clamp(frame.height() - 296, 62, 136);
    }

    /**
     * Convert cumulative text widths (starting at zero) to segment edges, including
     * the gap after each option. Return the spare space per label for icons and padding.
     */
    public static int shapeEdges(int[] edges, int width, int gap) {
        int n = edges.length - 1;
        int space = width - gap * (n - 1) - edges[n];
        for (int i = 1; i <= n; i++) {
            if (space < 0) edges[i] = Math.round(width * (float) i / n);
            else edges[i] += Math.round(space * (float) i / n) + gap * Math.min(i, n - 1);
        }
        return Math.max(0, space / n);
    }

    public static int columnWidth(int width) {
        return (width - GAP) / 2;
    }
}
