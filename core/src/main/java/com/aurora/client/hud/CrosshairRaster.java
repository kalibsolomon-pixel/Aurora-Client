package com.aurora.client.hud;

import com.aurora.client.config.AuroraConfig.CrosshairStyle;
import java.util.ArrayList;
import java.util.List;

/** Device-pixel coverage, shared by the HUD and preview. Runs never overlap. */
public final class CrosshairRaster {
    public record Run(int x, int y, int width, int height, int alpha) {}

    private CrosshairRaster() {}

    public static List<Run> raster(CrosshairStyle style, int size, int thickness, int gap, double scale) {
        double outer = CrosshairGeometry.span(style, size, thickness, gap) / 2.0;
        double inner = style == CrosshairStyle.DOT
                ? Math.min(Math.max(0, gap), Math.max(0, outer - 0.5))
                : Math.max(0, outer - Math.max(1, thickness));
        // Keep corner arcs visible even when a saved gap exceeds the shape size.
        double cut = Math.min(Math.max(0, gap), outer * 0.5);
        int extent = (int) Math.ceil(outer * scale + 0.5);
        return encode(extent, (x, y) -> {
            double dx = (x + 0.5) / scale, dy = (y + 0.5) / scale;
            double distance = style == CrosshairStyle.SQUARE
                    ? Math.max(Math.abs(dx), Math.abs(dy)) : Math.hypot(dx, dy);
            double edge = distance - outer;
            if (inner > 0) edge = Math.max(edge, inner - distance);
            if (style != CrosshairStyle.DOT && cut > 0)
                edge = Math.max(edge, cut - Math.min(Math.abs(dx), Math.abs(dy)));
            return (int) Math.round(255 * Math.clamp(0.5 - edge * scale, 0, 1));
        });
    }

    /** Sum the area of disjoint rectangles before blending when cells are smaller than a pixel. */
    public static List<Run> downsample(int[] rects, double cx, double cy, double scale) {
        int extent = 0;
        for (int i = 0; i < rects.length; i += 2) {
            double bound = Math.max(Math.abs(rects[i] - cx), Math.abs(rects[i + 1] - cy));
            extent = Math.max(extent, (int) Math.ceil(bound * scale));
        }
        if (extent == 0) return List.of();
        int side = extent * 2;
        double[] coverage = new double[side * side];
        for (int i = 0; i < rects.length; i += 4) {
            double left = (rects[i] - cx) * scale, top = (rects[i + 1] - cy) * scale;
            double right = (rects[i + 2] - cx) * scale, bottom = (rects[i + 3] - cy) * scale;
            for (int y = (int) Math.floor(top); y < bottom; y++) {
                double height = Math.min(y + 1, bottom) - Math.max(y, top);
                for (int x = (int) Math.floor(left); x < right; x++) {
                    double width = Math.min(x + 1, right) - Math.max(x, left);
                    coverage[(y + extent) * side + x + extent] += width * height;
                }
            }
        }
        int half = extent;
        return encode(half, (x, y) -> Math.min(255, (int) Math.round(255 * coverage[(y + half) * side + x + half])));
    }

    private static List<Run> encode(int extent, java.util.function.IntBinaryOperator coverage) {
        List<Run> runs = new ArrayList<>();
        // Last run starting at each x, stored as index + 1 so zero means absent.
        int[] above = new int[2 * extent];
        for (int y = -extent; y < extent; y++) {
            int start = -extent, previous = 0;
            for (int x = -extent; x <= extent; x++) {
                int alpha = x < extent ? coverage.applyAsInt(x, y) : 0;
                if (alpha != previous) {
                    if (previous > 0) {
                        int slot = start + extent;
                        int index = above[slot] - 1;
                        Run prior = index < 0 ? null : runs.get(index);
                        // Merge only touching spans of identical width and alpha.
                        // A gap, even a fully transparent row, ends a rectangle.
                        if (prior != null && prior.y + prior.height == y
                                && prior.width == x - start && prior.alpha == previous) {
                            runs.set(index, new Run(start, prior.y, prior.width, prior.height + 1, previous));
                        } else {
                            runs.add(new Run(start, y, x - start, 1, previous));
                            above[slot] = runs.size();
                        }
                    }
                    start = x;
                    previous = alpha;
                }
            }
        }
        return List.copyOf(runs);
    }
}
