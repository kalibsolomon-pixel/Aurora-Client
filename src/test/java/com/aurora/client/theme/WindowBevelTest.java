package com.aurora.client.theme;

import com.google.gson.JsonParser;
import com.aurora.client.ui.util.UiDensity;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;

class WindowBevelTest {
    private static final int OUTLINE = 0xff777777;

    @Test void finishesDistinguishClearGlassTintedGemAndTightMetal() {
        var glass = resolvedFinish(0xff16171d, .18, 10);
        var gem = resolvedFinish(0xff67249b, .50, 5);
        var metal = resolvedFinish(0xff777777, .85, 2);
        assertTrue(gem.specGain() > glass.specGain());
        assertTrue(metal.specGain() > gem.specGain());
        assertTrue(metal.specPower() > gem.specPower());
        assertTrue(metal.ramp() > gem.ramp());
        assertTrue((gem.color() & 255) - (gem.color() >>> 8 & 255) > 30);
        // The rim follows its window's own fill (owner, 2026-11-17): clear glass, solid metal.
        assertTrue((glass.color() >>> 24) < (metal.color() >>> 24));
        assertTrue((metal.color() >>> 24) <= 0xeb);
        assertTrue(resolvedFinish(0xff777777, .85, 10).specPower() < metal.specPower());
    }

    private static WindowBevel.Finish resolvedFinish(int color, double opacity, int blur) {
        var definition = ThemeDefinition.defaults();
        definition.background = color;
        definition.backgroundOpacity = opacity;
        definition.blurRadius = blur;
        var theme = ThemeResolver.resolve(definition, true);
        return WindowBevel.finish(theme.color(ThemeToken.WINDOW_FILL), theme.color(ThemeToken.MATERIAL_BORDER_STRONG), blur);
    }

    @Test void oneStrengthSlightlyLighterThanTheFormerSubtleLevel() {
        // Owner, 2026-11-18: no levels; Subtle (width .73, gain .72, elevation 1.5, bend .7) read
        // best, and the single strength is a little lighter still.
        assertTrue(WindowBevel.WIDTH < .73 && WindowBevel.WIDTH > .5);
        assertTrue(WindowBevel.GAIN < .72 && WindowBevel.GAIN > .5);
        assertTrue(WindowBevel.ELEVATION < 1.5 && WindowBevel.ELEVATION > 1);
        assertTrue(WindowBevel.BEND < .7 && WindowBevel.BEND > 0);
    }

    @Test void finishVariesGraduallyAcrossTheOpacityRangeWithoutASecondAlpha() {
        var previous = WindowBevel.finish(0x008322a2, OUTLINE, 9);
        for (int alpha = 1; alpha <= 255; alpha++) {
            var finish = WindowBevel.finish(alpha << 24 | 0x8322a2, OUTLINE, 9);
            // Derived from WINDOW_FILL itself (not a second opacity control): never below the fill,
            // capped at the former solid 92%, continuous across the range.
            int expected = (int) Math.round(255 * Math.min(.92, alpha / 255d + (1 - alpha / 255d) * .10));
            assertEquals(expected, finish.color() >>> 24);
            assertTrue(Math.abs(finish.specGain() - previous.specGain()) < .015);
            assertTrue(Math.abs(finish.specPower() - previous.specPower()) < .1);
            for (int shift : new int[]{0, 8, 16})
                assertTrue(Math.abs((finish.color() >>> shift & 255) - (previous.color() >>> shift & 255)) <= 2);
            previous = finish;
        }
    }

    @Test void bandRespectsStraightAndCornerClearancesAndSmallSurfaces() {
        // The band is the natural width (at most 8 px) scaled by the one strength, and never wider
        // than the content clearance it is given.
        assertEquals(8 * WindowBevel.WIDTH, WindowBevel.bandWidth(480, 10, 16), 1e-9);
        assertEquals(4 * WindowBevel.WIDTH, WindowBevel.bandWidth(288, 10, WindowBevel.cornerClearance(10, 12, 4)), 1e-9);
        assertEquals(4 * WindowBevel.WIDTH, WindowBevel.bandWidth(288, 0, WindowBevel.cornerClearance(0, 12, 4)), 1e-9);
        assertTrue(WindowBevel.cornerClearance(20, 12, 4) < 4);
        assertEquals(0, WindowBevel.bandWidth(288, 10, 0));
        assertTrue(WindowBevel.bandWidth(10, 10, 6) <= 10 * MaterialLighting.MAX_BAND_SHARE);
        assertTrue(WindowBevel.bandWidth(48, 10, 8) > WindowBevel.bandWidth(48, 0, 8));
    }

    @Test void mainAndDenseOverlayContentStayOutsideTheBand() {
        for (int viewport : new int[]{300, 500}) {
            var frame = UiDensity.window(viewport, viewport);
            assertEquals(viewport == 300, frame.width() < 320);
            for (int radius : new int[]{0, 10}) {
                // Main window content keeps the shared frame room (2026-11-18).
                assertContentClear(frame.width(), frame.height(), radius, UiDensity.FRAME_EDGE, UiDensity.FRAME_EDGE);
                assertContentClear(84, 48, radius * 3 / 5, 2, 2);
            }
        }
    }

    private static void assertContentClear(int width, int height, float radius, float left, float top) {
        int fill = 0x5416171d;
        var finish = WindowBevel.finish(fill, OUTLINE, 9);
        double clearance = WindowBevel.cornerClearance(radius, left, top);
        for (double pixelSize : new double[]{1, 1d / 3, 1.5}) {
            double band = WindowBevel.rasterBandWidth(Math.min(width, height), radius, clearance, pixelSize);
            var raster = new WindowBevel.Raster(width, height, radius, band, pixelSize, finish);
            if (clearance < pixelSize / Math.sqrt(2)) assertEquals(0, band);
            for (double dx : new double[]{left, width - left, width * .5}) {
                for (double dy : new double[]{top, height - top, height * .5}) {
                    for (double offsetX : new double[]{-pixelSize * .5, pixelSize * .5}) {
                        for (double offsetY : new double[]{-pixelSize * .5, pixelSize * .5}) {
                            assertEquals(0, raster.pixel(dx + offsetX, dy + offsetY, 0), "bevel overlaps content backing");
                        }
                    }
                }
            }
        }
    }

    @Test void plateauPreservesTheExactTintAndLightAndShadowAreDirectional() {
        int fill = 0x80808080;
        var finish = WindowBevel.finish(fill, OUTLINE, 12);
        for (float radius : new float[]{0, 10}) {
            var raster = new WindowBevel.Raster(50, 40, radius, 4, .25, finish);
            for (int row = 0; row < 40; row++) for (int column = 0; column < 50; column++) {
                if (MaterialLighting.distance(column + .5, row + .5, 50, 40, radius) <= -4)
                    assertEquals(fill, raster.pixel(column + .5, row + .5, fill));
            }
            assertTrue((raster.pixel(25, 1, fill) & 255) > (raster.pixel(25, 39, fill) & 255));
            assertTrue((raster.pixel(25, 41, fill) >>> 24) > (raster.pixel(25, -1, fill) >>> 24));
            assertTrue((raster.pixel(51, 20, fill) >>> 24) > (raster.pixel(-1, 20, fill) >>> 24));
        }
    }

    @Test void retiredBevelLevelsLeaveConfigsAndProfiles() {
        var log = LoggerFactory.getLogger(WindowBevelTest.class);
        for (String member : new String[]{"", ",\"windowBevel\":null", ",\"windowBevel\":{}", ",\"windowBevel\":\"DEEP\""}) {
            String theme = "{\"blurRadius\":9" + member + "}";
            var config = JsonParser.parseString(ThemeMigrator.migrateConfigJson("{\"theme\":" + theme + "}", log)).getAsJsonObject();
            assertFalse(config.getAsJsonObject("theme").has("windowBevel"), member);
            assertEquals(9, config.getAsJsonObject("theme").get("blurRadius").getAsInt());
            var fields = new HashMap<>(java.util.Map.of("theme", JsonParser.parseString(theme)));
            ThemeMigrator.migrateProfileFields(fields, log);
            assertFalse(fields.get("theme").getAsJsonObject().has("windowBevel"), member);
        }
    }

    @Test void sliceCapPixelsRejectsNarrowWindowsAndReconstructsWideWindowsBitForBit() {
        assertEquals(0, WindowBevel.sliceCapPixels(200, 120, 10, 4, 0.5, 7, 214, 0));
        assertEquals(0, WindowBevel.sliceCapPixels(200, 120, 10, 4, 0.5, 7, 0, 428));
        assertEquals(0, WindowBevel.sliceCapPixels(200, 120, 10, 4, 0, 7, 214, 428));
        assertEquals(0, WindowBevel.sliceCapPixels(24, 24, 10, 4, 0.5, 7, 38, 76), "narrow window falls back to full raster");

        int fill = 0x90181a24;
        var finish = WindowBevel.finish(fill, OUTLINE, 9);
        int pad = WindowBevel.SHADOW_PAD;
        int[][] sizes = {{160, 120}, {480, 300}};
        float[] radii = {0f, 10f};
        double[] scales = {1.25, 1.5, 1.75, 2.0, 2.75, 3.0};
        for (int[] size : sizes) {
            float w = size[0], h = size[1];
            int logicalW = Math.round(w) + 2 * pad, logicalH = Math.round(h) + 2 * pad;
            for (float radius : radii) {
                float inset = WindowBevel.frameInset(radius);
                for (double scale : scales) {
                    int fullDevW = Math.max(1, (int) Math.round(logicalW * scale));
                    int fullDevH = Math.max(1, (int) Math.round(logicalH * scale));
                    double pixelSize = Math.max((double) logicalW / fullDevW, (double) logicalH / fullDevH);
                    float band = (float) WindowBevel.rasterBandWidth(Math.min(w, h), radius, inset, pixelSize);
                    int capPx = WindowBevel.sliceCapPixels(w, h, radius, band, pixelSize, pad, logicalW, fullDevW);
                    assertTrue(capPx > 0 && 2 * capPx + 6 < fullDevW,
                            "expected valid 3-slice cap for " + w + "x" + h + " r=" + radius + " s=" + scale);

                    var raster = new WindowBevel.Raster(w, h, radius, band, pixelSize, finish);
                    double stepX = (double) logicalW / fullDevW, stepY = (double) logicalH / fullDevH;
                    double midSampleX = logicalW * .5 - pad;
                    int rightOrigin = fullDevW - capPx;
                    int[] sideConst = new int[2 * capPx];
                    double[] sideInside = new double[2 * capPx], sideInk = new double[2 * capPx], sideRim = new double[2 * capPx];
                    float[] sideShadow = new float[2 * capPx];
                    boolean[] sideDyn = new boolean[2 * capPx];
                    boolean sideReady = false;
                    double straightTop = raster.straightTop(), straightBottom = raster.straightBottom();

                    for (int row = 0; row < fullDevH; row++) {
                        double sampleY = (row + .5) * stepY - pad;
                        int expectedMid = raster.pixel(midSampleX, sampleY, fill);
                        // Sample interior span (every column on small window, strided + boundary cols on wide window)
                        int step = fullDevW > 400 ? 7 : 1;
                        for (int col = capPx; col < rightOrigin; col += step) {
                            assertEquals(expectedMid, raster.pixel((col + .5) * stepX - pad, sampleY, fill),
                                    "middle mismatch at row=" + row + " col=" + col + " s=" + scale);
                        }
                        assertEquals(expectedMid, raster.pixel((rightOrigin - 1 + .5) * stepX - pad, sampleY, fill));
                        if (sampleY >= straightTop && sampleY <= straightBottom) {
                            if (!sideReady) {
                                for (int c = 0; c < capPx; c++) {
                                    sideDyn[c] = raster.sampleSideColumn((c + .5) * stepX - pad, sampleY, fill, c,
                                            sideConst, sideInside, sideInk, sideRim, sideShadow);
                                    sideDyn[capPx + c] = raster.sampleSideColumn((rightOrigin + c + .5) * stepX - pad, sampleY, fill,
                                            capPx + c, sideConst, sideInside, sideInk, sideRim, sideShadow);
                                }
                                sideReady = true;
                            }
                            double ramp = raster.hasRamp() ? raster.rampAt(sampleY) : 0.0;
                            for (int c = 0; c < capPx; c++) {
                                int leftPx = sideDyn[c]
                                        ? raster.sidePixel(ramp, fill, sideInside[c], sideInk[c], sideRim[c], sideShadow[c])
                                        : sideConst[c];
                                assertEquals(raster.pixel((c + .5) * stepX - pad, sampleY, fill), leftPx,
                                        "left cap mismatch row=" + row + " c=" + c);
                                int idx = capPx + c;
                                int rightPx = sideDyn[idx]
                                        ? raster.sidePixel(ramp, fill, sideInside[idx], sideInk[idx], sideRim[idx], sideShadow[idx])
                                        : sideConst[idx];
                                assertEquals(raster.pixel((rightOrigin + c + .5) * stepX - pad, sampleY, fill), rightPx,
                                        "right cap mismatch row=" + row + " c=" + c);
                            }
                        }
                    }
                }
            }
        }
    }
}
