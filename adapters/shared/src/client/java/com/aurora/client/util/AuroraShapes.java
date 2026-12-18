package com.aurora.client.util;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

/** Rounded-rectangle panel, outline and drop-shadow primitives for Aurora UI. */
public final class AuroraShapes {
    private static final int OUTLINE_THICKNESS = 2;

    private AuroraShapes() {}

    public static void panel(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int tint) {
        panel(ctx, x, y, w, h, tint, AuroraTheme.RADIUS);
    }

    public static void panel(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int tint, int radius) {
        if (w <= 0 || h <= 0) return;
        chamferedFill(ctx, x, y, w, h, clampChamfer(radius, w, h), tint);
    }

    public static void outline(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int color) {
        outline(ctx, x, y, w, h, color, AuroraTheme.RADIUS);
    }

    public static void outline(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int color, int radius) {
        if (w <= 0 || h <= 0) return;
        chamferedOutline(ctx, x, y, w, h, clampChamfer(radius, w, h), color);
    }

    public static void dropShadow(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int radius) {
        dropShadow(ctx, x, y, w, h, radius, 1f);
    }

    public static void dropShadow(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int radius, float alphaScale) {
        if (w <= 0 || h <= 0 || alphaScale <= 0f) return;
        float r = clampChamfer(radius, w, h);
        com.aurora.client.ui.util.RenderUtil.drawRoundedRectAA(ctx, x, y + 1, w, h, r, scaleAlpha(0x60000000, alphaScale));
        com.aurora.client.ui.util.RenderUtil.drawRoundedRectAA(ctx, x, y + 2, w, h, r, scaleAlpha(0x4A000000, alphaScale));
        com.aurora.client.ui.util.RenderUtil.drawRoundedRectAA(ctx, x, y + 3, w, h, r, scaleAlpha(0x36000000, alphaScale));
        com.aurora.client.ui.util.RenderUtil.drawRoundedRectAA(ctx, x, y + 5, w, h, r, scaleAlpha(0x22000000, alphaScale));
        com.aurora.client.ui.util.RenderUtil.drawRoundedRectAA(ctx, x, y + 7, w, h, r, scaleAlpha(0x14000000, alphaScale));
        com.aurora.client.ui.util.RenderUtil.drawRoundedRectAA(ctx, x, y + 9, w, h, r, scaleAlpha(0x08000000, alphaScale));
    }

    public static void dropShadow(GuiGraphicsExtractor ctx, int x, int y, int w, int h) {
        dropShadow(ctx, x, y, w, h, AuroraTheme.RADIUS);
    }

    private static int clampChamfer(int requested, int w, int h) {
        return Math.clamp(requested, 0, Math.min(w, h) / 2);
    }

    private static void drawRowAA(GuiGraphicsExtractor ctx, int x, int yRow, int w, int c, int rowInCorner, int color) {
        double dy = c - rowInCorner - 0.5;
        double inside = (double) c * c - dy * dy;
        if (inside <= 0.0) return;
        double exactX = c - Math.sqrt(inside);
        int edge = (int) exactX;
        float frac = (float) (exactX - edge);
        int xStart = x + edge;
        int xEnd = x + w - edge;
        if (xEnd - xStart <= 0) return;
        int edgeCol = scaleAlpha(color, 1.0f - frac);
        if (xEnd - xStart == 1) {
            ctx.fill(xStart, yRow, xEnd, yRow + 1, edgeCol);
        } else {
            ctx.fill(xStart, yRow, xStart + 1, yRow + 1, edgeCol);
            if (xEnd - 1 > xStart + 1) ctx.fill(xStart + 1, yRow, xEnd - 1, yRow + 1, color);
            ctx.fill(xEnd - 1, yRow, xEnd, yRow + 1, edgeCol);
        }
    }

    private static int scaleAlpha(int argb, float scale) {
        float s = Math.max(0f, Math.min(1f, scale));
        int newA = Math.round(((argb >>> 24) & 0xFF) * s);
        return (newA << 24) | (argb & 0x00FFFFFF);
    }

    private static void chamferedFill(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int c, int color) {
        if (w <= 0 || h <= 0) return;
        if (c <= 0) {
            ctx.fill(x, y, x + w, y + h, color);
            return;
        }
        for (int row = 0; row < c; row++) drawRowAA(ctx, x, y + row, w, c, row, color);
        if (h > 2 * c) ctx.fill(x, y + c, x + w, y + h - c, color);
        for (int row = 0; row < c; row++) drawRowAA(ctx, x, y + h - c + row, w, c, c - 1 - row, color);
    }

    private static void chamferedOutline(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int c, int color) {
        if (w <= 0 || h <= 0) return;
        final int T = OUTLINE_THICKNESS;
        if (c <= 0) {
            ctx.fill(x, y, x + w, y + T, color);
            ctx.fill(x, y + h - T, x + w, y + h, color);
            ctx.fill(x, y + T, x + T, y + h - T, color);
            ctx.fill(x + w - T, y + T, x + w, y + h - T, color);
            return;
        }
        ctx.fill(x + c, y, x + w - c, y + T, color);
        ctx.fill(x + c, y + h - T, x + w - c, y + h, color);
        ctx.fill(x, y + c, x + T, y + h - c, color);
        ctx.fill(x + w - T, y + c, x + w, y + h - c, color);

        int innerR = c - T;
        long innerRSq = (long) innerR * innerR;
        for (int row = 0; row < c; row++) {
            double dy = c - row - 0.5;
            double outerInside = (double) c * c - dy * dy;
            if (outerInside <= 0.0) continue;
            double exactOuterX = c - Math.sqrt(outerInside);
            int outerEdge = (int) Math.floor(exactOuterX);
            if (outerEdge >= c) continue;

            double exactInnerX = c;
            int innerEdge = c;
            if (innerR > 0) {
                double innerInside = innerRSq - dy * dy;
                if (innerInside > 0.0) {
                    exactInnerX = c - Math.sqrt(innerInside);
                    innerEdge = (int) Math.floor(exactInnerX);
                    if (innerEdge < outerEdge) {
                        innerEdge = outerEdge;
                        exactInnerX = exactOuterX;
                    } else if (innerEdge > c) {
                        innerEdge = c;
                    }
                }
            }
            if (innerEdge <= outerEdge) continue;

            double leftStart = x + exactOuterX, leftEnd = x + exactInnerX;
            double rightStart = x + w - exactInnerX, rightEnd = x + w - exactOuterX;
            int topY = y + row, bottomY = y + h - 1 - row;
            aaCornerBand(ctx, leftStart, topY, leftEnd, color);
            aaCornerBand(ctx, rightStart, topY, rightEnd, color);
            aaCornerBand(ctx, leftStart, bottomY, leftEnd, color);
            aaCornerBand(ctx, rightStart, bottomY, rightEnd, color);
        }
    }

    private static void aaCornerBand(GuiGraphicsExtractor ctx, double leftAbs, int rowY, double rightAbs, int color) {
        int leftInt = (int) Math.floor(leftAbs);
        float leftFrac = (float) (leftAbs - leftInt);
        int rightInt = (int) Math.floor(rightAbs);
        float rightFrac = (float) (rightAbs - rightInt);

        if (rightInt <= leftInt) {
            float cov = Math.max(0f, Math.min(1f, (float) (rightAbs - leftAbs)));
            if (cov > 0.001f) ctx.fill(leftInt, rowY, leftInt + 1, rowY + 1, scaleAlpha(color, cov));
            return;
        }
        if (leftFrac > 0.001f) ctx.fill(leftInt, rowY, leftInt + 1, rowY + 1, scaleAlpha(color, 1f - leftFrac));
        if (rightInt > leftInt + 1) ctx.fill(leftInt + 1, rowY, rightInt, rowY + 1, color);
        if (rightFrac > 0.001f) ctx.fill(rightInt, rowY, rightInt + 1, rowY + 1, scaleAlpha(color, rightFrac));
    }
}
