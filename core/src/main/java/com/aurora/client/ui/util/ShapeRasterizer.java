package com.aurora.client.ui.util;

import com.aurora.client.port.DrawSurface;

/** Existing physical-pixel coverage math, independent of the native GUI pipeline. */
public final class ShapeRasterizer {
    private ShapeRasterizer() {}

    private static void fillRect(DrawSurface sink, float x1, float y1, float x2, float y2, int color) {
        sink.rect(Math.round(x1), Math.round(y1), Math.round(x2), Math.round(y2), color);
    }

    /**
     * Scales the alpha channel of {@code color} by {@code scale} (clamped
     * 0..1) and returns the new ARGB int. Used to fold sub-pixel coverage
     * into the boundary pixels of antialiased shapes.
     */
    private static int scaleAlphaChannel(int color, float scale) {
        float s = Math.max(0f, Math.min(1f, scale));
        int a = (color >>> 24) & 0xFF;
        int newA = Math.round(a * s);
        return (newA << 24) | (color & 0x00FFFFFF);
    }

    /**
     * Emits a single 1-physical-pixel-tall horizontal span from
     * {@code leftEdge} to {@code rightEdge} (float coords, scaled space)
     * with sub-pixel antialiasing on the two boundary pixels. The
     * fractional coverage of each edge pixel is folded into its alpha so
     * the silhouette edge reads smooth instead of a jagged integer
     * staircase.
     *
     * <p>Used by both the antialiased fill and the antialiased outline:
     * an outline band is just a narrow span {@code [outerEdge, innerEdge]},
     * so the same AA logic applies to its outer and inner boundaries.
     */
    private static void fillAARow(DrawSurface sink, float leftEdge, float rowY, float rightEdge, int color) {
        int y0 = Math.round(rowY);
        int y1 = y0 + 1;

        int leftInt = (int) Math.floor(leftEdge);
        float leftFrac = leftEdge - leftInt;
        int rightInt = (int) Math.floor(rightEdge);
        float rightFrac = rightEdge - rightInt;

        if (leftInt == rightInt) {
            // Whole span falls within a single pixel.
            float cov = Math.max(0f, Math.min(1f, rightEdge - leftEdge));
            int a = Math.round(cov * ((color >>> 24) & 0xFF));
            if (a > 0) sink.rect(leftInt, y0, leftInt + 1, y1, (a << 24) | (color & 0x00FFFFFF));
            return;
        }

        // Left boundary pixel â€” covered from leftEdge to leftInt+1.
        if (leftFrac > 0.001f) {
            sink.rect(leftInt, y0, leftInt + 1, y1, scaleAlphaChannel(color, 1f - leftFrac));
        }
        // Fully-covered interior pixels.
        int fullStart = leftFrac > 0.001f ? leftInt + 1 : leftInt;
        int fullEnd = rightInt;
        if (fullEnd > fullStart) {
            sink.rect(fullStart, y0, fullEnd, y1, color);
        }
        // Right boundary pixel â€” covered from rightInt to rightEdge.
        if (rightFrac > 0.001f) {
            sink.rect(rightInt, y0, rightInt + 1, y1, scaleAlphaChannel(color, rightFrac));
        }
    }

    /** Filled triangle using the same physical-pixel coverage spans as rounded shapes.
     * No mesh, shader or texture allocation; useful for continuously turning indicators. */
    public static void drawTriangleAA(DrawSurface sink, float scale, float ax, float ay, float bx, float by,
                                      float cx, float cy, int color) {

        ax *= scale; ay *= scale; bx *= scale; by *= scale; cx *= scale; cy *= scale;
        float minY = Math.min(ay, Math.min(by, cy)), maxY = Math.max(ay, Math.max(by, cy));
        if (!Float.isFinite(minY) || !Float.isFinite(maxY) || maxY <= minY) return;


        for (int y = (int) Math.floor(minY); y < Math.ceil(maxY); y++) {
            float top = Math.max(y, minY), bottom = Math.min(y + 1, maxY), mid = (top + bottom) * .5f;
            float ab = edgeX(ax, ay, bx, by, mid), bc = edgeX(bx, by, cx, cy, mid), ca = edgeX(cx, cy, ax, ay, mid);
            float left = Float.POSITIVE_INFINITY, right = Float.NEGATIVE_INFINITY;
            if (Float.isFinite(ab)) { left = Math.min(left, ab); right = Math.max(right, ab); }
            if (Float.isFinite(bc)) { left = Math.min(left, bc); right = Math.max(right, bc); }
            if (Float.isFinite(ca)) { left = Math.min(left, ca); right = Math.max(right, ca); }
            if (right > left) fillAARow(sink, left, y, right, scaleAlphaChannel(color, bottom - top));
        }

    }

    private static float edgeX(float ax, float ay, float bx, float by, float y) {
        return ay != by && y >= Math.min(ay, by) && y < Math.max(ay, by)
                ? ax + (bx - ax) * (y - ay) / (by - ay) : Float.NaN;
    }

    public static void drawRoundedRectAA(DrawSurface sink, float scale, float x, float y, float width, float height, float radius, int color) {
        rounded(sink, scale, x, y, width, height, radius, 0, color);
    }

    public static void drawRoundedOutlineAA(DrawSurface sink, float scale, float x, float y, float width, float height, float radius, float thickness, int color) {
        rounded(sink, scale, x, y, width, height, radius, Math.max(1, Math.round(thickness * scale)), color);
    }

    // Snap the bounds and stroke once. Each pixel belongs to exactly one span, including
    // the shared center row of an odd-height pill. A zero stroke denotes a filled face.
    private static void rounded(DrawSurface sink, float scale, float x, float y, float width, float height,
                                float radius, int stroke, int color) {
        int left = Math.round(x * scale), top = Math.round(y * scale);
        int right = Math.round((x + width) * scale), bottom = Math.round((y + height) * scale);
        int w = right - left, h = bottom - top;
        if (w <= 0 || h <= 0) return;
        if (2 * stroke >= Math.min(w, h)) stroke = 0;
        float r = Math.clamp(radius * scale, 0f, Math.min(w, h) * .5f);
        int corner = (int) Math.ceil(r);
        int bands = Math.max(corner, stroke);
        for (int row = 0; row < bands; row++) {
            int upper = top + row, lower = bottom - 1 - row;
            int run = 0, start = 0;
            for (int col = 0; col < bands; col++) {
                float coverage = cornerCoverage(col, row, r);
                if (stroke > 0 && col >= stroke && row >= stroke)
                    coverage -= cornerCoverage(col - stroke, row - stroke, Math.max(0, r - stroke));
                int alpha = Math.round((color >>> 24) * coverage);
                if (alpha == run) continue;
                if (run != 0) mirrorSpan(sink, left, right, upper, lower, start, col, (color & 0xffffff) | run << 24);
                run = alpha;
                start = col;
            }
            int middle = stroke == 0 || row < stroke ? color >>> 24 : 0;
            if (run != middle) {
                if (run != 0) mirrorSpan(sink, left, right, upper, lower, start, bands, (color & 0xffffff) | run << 24);
                start = bands;
            }
            if (middle != 0 && left + start < right - start) {
                sink.rect(left + start, upper, right - start, upper + 1, color);
                if (upper != lower) sink.rect(left + start, lower, right - start, lower + 1, color);
            }
        }
        if (top + bands >= bottom - bands) return;
        if (stroke == 0) sink.rect(left, top + bands, right, bottom - bands, color);
        else {
            sink.rect(left, top + bands, left + stroke, bottom - bands, color);
            sink.rect(right - stroke, top + bands, right, bottom - bands, color);
        }
    }

    private static float cornerCoverage(int x, int y, float r) {
        if (r <= .5f) return 1f;
        float dx = Math.max(0, r - x - .5f), dy = Math.max(0, r - y - .5f);
        return Math.clamp(r + .5f - (float) Math.sqrt(dx * dx + dy * dy), 0f, 1f);
    }

    private static void mirrorSpan(DrawSurface sink, int left, int right, int top, int bottom,
                                   int start, int end, int color) {
        int opposite = Math.max(left + end, right - end);
        sink.rect(left + start, top, left + end, top + 1, color);
        if (opposite < right - start) sink.rect(opposite, top, right - start, top + 1, color);
        if (top == bottom) return;
        sink.rect(left + start, bottom, left + end, bottom + 1, color);
        if (opposite < right - start) sink.rect(opposite, bottom, right - start, bottom + 1, color);
    }

    /**
     * Antialiased filled circle â€” a single continuous row loop around one
     * center with exact circle math ({@code dx = sqrt(r^2 - dy^2)}) and
     * {@link #fillAARow} sub-pixel coverage.
     *
     * <p>Unlike {@link #drawRoundedRectAA} (top/body/bottom partitions) and
     * {@link #drawSquircle} (superellipse exponent 5 â€” deliberately boxier
     * than a circle), this has no partitions to seam and no squircle
     * geometry, so it renders a perfect, seamless circle at any size. Use it
     * for toggle knobs and other shapes that must stay fully round
     * independent of rectangle geometry.
     */
    public static void drawCircleAA(DrawSurface sink, float scale, float x, float y, float width, float height, int color) {
        if (width <= 0 || height <= 0) return;



        float pcx = (x + width / 2f) * scale;
        float pcy = (y + height / 2f) * scale;
        float pr = Math.min(width, height) * scale / 2f;

        float startY = (float) Math.floor(pcy - pr);
        float endY = (float) Math.ceil(pcy + pr);
        int rows = (int) (endY - startY);

        for (int i = 0; i < rows; i++) {
            float rowY = startY + i;
            float dy = (rowY + 0.5f) - pcy;
            if (Math.abs(dy) >= pr) continue; // outside the circle â€” zero coverage
            float dx = (float) Math.sqrt(pr * pr - dy * dy);
            fillAARow(sink, pcx - dx, rowY, pcx + dx, color);
        }

    }

    /**
     * Draws a filled squircle (superellipse with exponent 5.0) with physical-pixel resolution matching.
     * Uses a single-pass row-by-row horizontal span render to prevent overlap artifacts and double-blending lines.
     */
    public static void drawSquircle(DrawSurface sink, float scale, float x, float y, float width, float height, float radius, int color) {
        if (width <= 0 || height <= 0) return;



        float px = x * scale;
        float py = y * scale;
        float pWidth = width * scale;
        float pHeight = height * scale;
        float pRadius = Math.min(radius * scale, Math.min(pWidth, pHeight) / 2.0f);

        if (pRadius <= 0) {
            fillRect(sink, px, py, px + pWidth, py + pHeight, color);

            return;
        }

        float yCenterTop = py + pRadius;
        float yCenterBottom = py + pHeight - pRadius;
        int rows = (int) Math.ceil(pHeight);

        // Draw top corners row-by-row
        int topRows = (int) Math.ceil(pRadius);
        for (int i = 0; i < topRows; i++) {
            float rowY = py + i;
            float dy = yCenterTop - (rowY + 0.5f);
            float dx = (dy > 0 && dy < pRadius) ? pRadius * (float) Math.pow(1.0 - Math.pow(dy / pRadius, 5.0), 0.2) : pRadius;
            float leftX = px + pRadius - dx;
            float rightX = px + pWidth - pRadius + dx;
            fillRect(sink, leftX, rowY, rightX, rowY + 1, color);
        }

        // Draw the flat center body as a single giant GPU-filled rectangle
        if (yCenterBottom > yCenterTop) {
            fillRect(sink, px, yCenterTop, px + pWidth, yCenterBottom, color);
        }

        // Draw bottom corners row-by-row
        int bottomStart = Math.max((int) Math.ceil(pRadius), (int) Math.floor(pHeight - pRadius));
        for (int i = bottomStart; i < rows; i++) {
            float rowY = py + i;
            float dy = (rowY + 0.5f) - yCenterBottom;
            float dx = (dy > 0 && dy < pRadius) ? pRadius * (float) Math.pow(1.0 - Math.pow(dy / pRadius, 5.0), 0.2) : pRadius;
            float leftX = px + pRadius - dx;
            float rightX = px + pWidth - pRadius + dx;
            fillRect(sink, leftX, rowY, rightX, rowY + 1, color);
        }

    }

    /**
     * Draws an outlined squircle (superellipse with exponent 5.0) with physical-pixel resolution matching.
     */
    public static void drawSquircleOutline(DrawSurface sink, float scale, float x, float y, float width, float height, float radius, float thickness, int color) {
        if (width <= 0 || height <= 0) return;



        float px = x * scale;
        float py = y * scale;
        float pWidth = width * scale;
        float pHeight = height * scale;
        float pRadius = Math.min(radius * scale, Math.min(pWidth, pHeight) / 2.0f);
        float t = Math.max(1.0f, thickness * scale);

        if (pRadius <= 0) {
            fillRect(sink, px, py, px + pWidth, py + t, color); // Top
            fillRect(sink, px, py + pHeight - t, px + pWidth, py + pHeight, color); // Bottom
            fillRect(sink, px, py + t, px + t, py + pHeight - t, color); // Left
            fillRect(sink, px + pWidth - t, py + t, px + pWidth, py + pHeight - t, color); // Right

            return;
        }

        float yCenterTop = py + pRadius;
        float yCenterBottom = py + pHeight - pRadius;
        int rows = (int) Math.ceil(pHeight);

        // Draw top corners row-by-row
        int topRows = (int) Math.ceil(pRadius);
        for (int i = 0; i < topRows; i++) {
            float rowY = py + i;
            float dy = yCenterTop - (rowY + 0.5f);
            float dxOuter = (dy > 0 && dy < pRadius) ? pRadius * (float) Math.pow(1.0 - Math.pow(dy / pRadius, 5.0), 0.2) : pRadius;
            float innerR = pRadius - t;
            float dxInner = (dy >= 0 && dy < innerR) ? innerR * (float) Math.pow(1.0 - Math.pow(dy / innerR, 5.0), 0.2) : 0;

            float leftXOuter = px + pRadius - dxOuter;
            float leftXInner = px + pRadius - dxInner;
            float rightXInner = px + pWidth - pRadius + dxInner;
            float rightXOuter = px + pWidth - pRadius + dxOuter;

            if (rowY < py + t) {
                fillRect(sink, leftXOuter, rowY, rightXOuter, rowY + 1, color);
            } else {
                fillRect(sink, leftXOuter, rowY, leftXInner, rowY + 1, color);
                fillRect(sink, rightXInner, rowY, rightXOuter, rowY + 1, color);
            }
        }

        // Draw the flat center body side bars as single tall rectangles
        if (yCenterBottom > yCenterTop) {
            fillRect(sink, px, yCenterTop, px + t, yCenterBottom, color); // Left bar
            fillRect(sink, px + pWidth - t, yCenterTop, px + pWidth, yCenterBottom, color); // Right bar
        }

        // Draw bottom corners row-by-row
        int bottomStart = Math.max((int) Math.ceil(pRadius), (int) Math.floor(pHeight - pRadius));
        for (int i = bottomStart; i < rows; i++) {
            float rowY = py + i;
            float dy = (rowY + 0.5f) - yCenterBottom;
            float dxOuter = (dy > 0 && dy < pRadius) ? pRadius * (float) Math.pow(1.0 - Math.pow(dy / pRadius, 5.0), 0.2) : pRadius;
            float innerR = pRadius - t;
            float dxInner = (dy >= 0 && dy < innerR) ? innerR * (float) Math.pow(1.0 - Math.pow(dy / innerR, 5.0), 0.2) : 0;

            float leftXOuter = px + pRadius - dxOuter;
            float leftXInner = px + pRadius - dxInner;
            float rightXInner = px + pWidth - pRadius + dxInner;
            float rightXOuter = px + pWidth - pRadius + dxOuter;

            if (rowY >= py + pHeight - t) {
                fillRect(sink, leftXOuter, rowY, rightXOuter, rowY + 1, color);
            } else {
                fillRect(sink, leftXOuter, rowY, leftXInner, rowY + 1, color);
                fillRect(sink, rightXInner, rowY, rightXOuter, rowY + 1, color);
            }
        }

    }

}
