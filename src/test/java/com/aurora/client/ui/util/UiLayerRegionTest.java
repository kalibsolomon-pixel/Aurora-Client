package com.aurora.client.ui.util;

import com.aurora.client.util.ColorEntryHelper;
import com.mojang.blaze3d.platform.NativeImage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A cropped capture must reproduce the old framebuffer capture pixel for pixel. */
class UiLayerRegionTest {
    @Test void croppingPreservesAntialiasingClippingAndSourceOverAtEveryScale() throws Exception {
        for (int scale = 1; scale <= 4; scale++) {
            UiLayerCache full = new UiLayerCache();
            UiLayerCache cropped = new UiLayerCache();
            try {
                full.ensureSize(128 * scale, 96 * scale);
                cropped.ensureRegion(24 * scale, 12 * scale, 64 * scale, 48 * scale);
                for (UiLayerCache target : new UiLayerCache[]{full, cropped}) {
                    target.clear();
                    // Cross every capture edge, then overlap translucent AA edges and outlines.
                    target.rect(-10, -10, 140 * scale, 110 * scale, 0x19223344);
                    ShapeRasterizer.drawRoundedRectAA(target, scale, 17.25f, 8.75f, 80.5f, 60.25f, 9.5f, 0x80336699);
                    ShapeRasterizer.drawRoundedOutlineAA(target, scale, 29.75f, 16.25f, 37.5f, 30.5f, 6.25f, 1.25f, 0xaacc8844);
                    ShapeRasterizer.drawCircleAA(target, scale, 71.25f, 40.75f, 24.5f, 24.5f, 0x6544cc88);
                }
                NativeImage reference = image(full), actual = image(cropped);
                for (int y = 0; y < 48 * scale; y++) {
                    for (int x = 0; x < 64 * scale; x++) {
                        assertEquals(reference.getPixel(x + 24 * scale, y + 12 * scale), actual.getPixel(x, y),
                                "scale=" + scale + ", pixel=" + x + "," + y);
                    }
                }
            } finally {
                full.dispose();
                cropped.dispose();
            }
        }
    }

    @Test void sameSizeRegionsReuseStorageAndLocalCapturesResetTheOrigin() throws Exception {
        UiLayerCache cache = new UiLayerCache();
        try {
            cache.ensureRegion(100, 50, 8, 6);
            NativeImage storage = image(cache);
            cache.clear();
            cache.rect(100, 50, 101, 51, 0xff123456);
            assertEquals(0xff123456, storage.getPixel(0, 0));

            cache.ensureRegion(200, 70, 8, 6);
            assertSame(storage, image(cache), "moving a region should not allocate a new image");
            cache.clear();
            cache.rect(207, 75, 220, 90, 0xffabcdef);
            assertEquals(0xffabcdef, storage.getPixel(7, 5));
            assertEquals(0, storage.getPixel(0, 0));

            cache.ensureSize(8, 6);
            cache.clear();
            cache.rect(0, 0, 1, 1, 0xff654321);
            assertEquals(0xff654321, storage.getPixel(0, 0));
        } finally {
            cache.dispose();
        }
    }

    @Test void onlyAFullSquareClipLeavesEveryPixelUntouched() throws Exception {
        UiLayerCache cache = new UiLayerCache();
        try {
            cache.ensureSize(7, 5);
            cache.writeArgb((x, y) -> ((x * 37 + y * 5) << 24) | 0x123456);
            NativeImage pixels = image(cache);
            int[] original = pixels.getPixelsABGR();
            cache.clipRounded(0, 0, 7, 5, 0);
            assertArrayEquals(original, pixels.getPixelsABGR());

            cache.writeArgb((x, y) -> 0xff123456);
            cache.clipRounded(1, 1, 5, 3, 0);
            assertEquals(0x00123456, pixels.getPixel(0, 1));
            assertEquals(0xff123456, pixels.getPixel(1, 1));
            assertEquals(0x00123456, pixels.getPixel(6, 3));

            cache.writeArgb((x, y) -> 0xff123456);
            cache.clipRounded(0, 0, 6.75f, 5, 0);
            assertEquals(0xbf123456, pixels.getPixel(6, 2));

            cache.writeArgb((x, y) -> 0xff123456);
            cache.clipRounded(0, 0, 7, 5, 2);
            assertTrue((pixels.getPixel(0, 0) >>> 24) < 255);
            assertEquals(0xff123456, pixels.getPixel(3, 2));
        } finally {
            cache.dispose();
        }
    }

    @Test void pickerRowsSampleTheDeviceImageAndKeepPartialCheckerCells() throws Exception {
        UiLayerCache cache = new UiLayerCache();
        try {
            for (int width : new int[]{1, 17, 92}) {
                int height = 92;
                cache.ensureSize(width, height);
                NativeImage pixels = image(cache);
                float hue = .58f, sat = .83f, lit = .44f;
                ColorPickerRaster.pad(cache, hue);
                for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                    assertEquals(ColorEntryHelper.hslaToArgb(hue, (x + .5f) / width, 1f - (y + .5f) / height, 1f),
                            pixels.getPixel(x, y));
                }
                ColorPickerRaster.hue(cache);
                for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                    assertEquals(ColorEntryHelper.hslaToArgb((y + .5f) / height, 1f, .5f, 1f), pixels.getPixel(x, y));
                }
                int cell = 6;
                ColorPickerRaster.alpha(cache, hue, sat, lit, cell);
                for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                    int src = ColorEntryHelper.hslaToArgb(hue, sat, lit, 1f - (y + .5f) / height);
                    int bg = ((x / cell) + (y / cell)) % 2 == 0 ? 0x55 : 0xaa;
                    int alpha = src >>> 24;
                    int expected = 0xff000000;
                    for (int shift = 0; shift < 24; shift += 8) {
                        int channel = src >>> shift & 255;
                        expected |= (channel * alpha + bg * (255 - alpha)) / 255 << shift;
                    }
                    assertEquals(expected, pixels.getPixel(x, y));
                }
            }
        } finally {
            cache.dispose();
        }
    }

    @Test void everyAlphaPairMatchesTheOriginalTwoStageRounding() throws Exception {
        UiLayerCache cache = new UiLayerCache();
        try {
            cache.ensureSize(256, 256);
            cache.writeArgb(UiLayerRegionTest::background);
            NativeImage actual = image(cache);
            for (int y = 0; y < 256; y++) {
                int source = y << 24 | 0x00ff80 | y;
                cache.rect(0, y, 256, y + 1, source);
                for (int x = 0; x < 256; x++) {
                    assertEquals(referenceOver(source, background(x, y)), actual.getPixel(x, y));
                }
            }
        } finally {
            cache.dispose();
        }
    }

    private static int background(int x, int y) {
        return x << 24 | 0xff0000 | x << 8 | (255 - y);
    }

    private static int referenceOver(int src, int dst) {
        int a = src >>> 24, d = dst >>> 24;
        if (a == 0) return dst;
        int outA = a + Math.round(d * (255 - a) / 255f);
        int result = outA << 24;
        for (int shift = 0; shift < 24; shift += 8) {
            int s = src >> shift & 255, b = dst >> shift & 255;
            int sum = s * a + Math.round(b * d * (255 - a) / 255f);
            result |= Math.min(255, Math.round(sum / (float) outA)) << shift;
        }
        return result;
    }

    @Test void rectangleViewFollowsTheImageAcrossResizeCloseAndReuse() throws Exception {
        UiLayerCache cache = new UiLayerCache();
        try {
            cache.ensureSize(2, 2);
            cache.rect(0, 0, 2, 2, -1);
            cache.ensureSize(73, 53);
            cache.rect(0, 0, 73, 53, 0xff001122);
            assertEquals(0xff001122, image(cache).getPixel(72, 52));
            image(cache).close();
            assertThrows(IllegalStateException.class, () -> cache.rect(0, 0, 1, 1, -1));
            cache.dispose();
            cache.ensureSize(3, 3);
            cache.rect(0, 0, 3, 3, 0xff556677);
            assertEquals(0xff556677, image(cache).getPixel(2, 2));
        } finally {
            cache.dispose();
        }
    }
    @Test void cachedBorderMatchesDirectDrawingOverChangingTerrain() throws Exception {
        var before = new UiLayerCache();
        var after = new UiLayerCache();
        try {
            for (int size : new int[] {64, 129, 256, 41}) {
                before.ensureSize(size, size);
                after.ensureSize(size, size);
                NativeImage expected = image(before), actual = image(after);
                for (float scale : new float[] {1, 1.5f, 3}) {
                    float side = size / scale;
                    float radius = side / 2;
                    float thickness = side / 71;
                    int[] colors = {-1, 0xff5c6bc0, 0x905c6bc0, 0x905c6bc0, 0x905c6bc0, 0, 0xff00aaff};
                    for (int i = 0; i < colors.length; i++) {
                        int color = colors[i];
                        if (i == 4) thickness *= 1.5f;
                        if (i == 6) radius = 0;
                        int seed = color ^ Float.floatToIntBits(scale) ^ i * 785321;
                        java.util.function.IntBinaryOperator terrain = (x, y) -> seed + x * 514733 + y * 796001;
                        before.writeArgb(terrain);
                        after.writeArgb(terrain);
                        ShapeRasterizer.drawRoundedOutlineAA(before, scale, 0, 0, side, side, radius, thickness, color);
                        after.drawOutline(scale, side, radius, thickness, color);
                        for (int y = 0; y < size; y++)
                            for (int x = 0; x < size; x++)
                                assertEquals(expected.getPixel(x, y), actual.getPixel(x, y));
                    }
                }
            }
        } finally {
            before.dispose();
            after.dispose();
        }
    }

    private static NativeImage image(UiLayerCache cache) throws Exception {
        var field = UiLayerCache.class.getDeclaredField("image");
        field.setAccessible(true);
        return (NativeImage) field.get(cache);
    }
}
