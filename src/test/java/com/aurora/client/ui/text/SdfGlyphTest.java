package com.aurora.client.ui.text;

import com.aurora.client.SourceTree;
import com.aurora.client.ui.util.SdfTextMath;
import com.mojang.blaze3d.font.TrueTypeGlyphProvider;
import net.minecraft.client.gui.font.providers.FreeTypeUtil;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FreeType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class SdfGlyphTest {
    private static final int ASCII_START = 32;
    private static final int ASCII_END = 126;

    private static Path font(String name) {
        String resolved = com.aurora.client.ui.util.VariableFontAxis.resolveResource(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora", name + ".ttf")).getPath();
        return SourceTree.resolve(SourceTree.ADAPTER + "/src/client/resources/assets/aurora/font/" + resolved);
    }

    private static int weight(String name) {
        return com.aurora.client.ui.util.VariableFontAxis.weightFor(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora", name + ".ttf"));
    }

    @Test void printableAsciiUsesTheExactRasterMetricsAtAllRoleSizes() throws Exception {
        for (String face : new String[]{"inter-medium", "fira-sans-medium", "jetbrains-mono-bold-italic"}) {
            byte[] bytes = Files.readAllBytes(font(face));
            for (int size : new int[]{8, 9, 11, 20}) for (int scale : new int[]{1, 2, 3}) {
                var memory = MemoryUtil.memAlloc(bytes.length).put(bytes).flip();
                try (var stack = MemoryStack.stackPush()) {
                    var pointer = stack.mallocPointer(1);
                    synchronized (FreeTypeUtil.LIBRARY_LOCK) {
                        assertEquals(0, FreeType.FT_New_Memory_Face(FreeTypeUtil.getLibrary(), memory, 0, pointer));
                        com.aurora.client.ui.util.VariableFontAxis.applyWeight(FT_Face.create(pointer.get(0)), weight(face));
                    }
                    try (var raster = new TrueTypeGlyphProvider(memory, FT_Face.create(pointer.get(0)), size, scale, 0, 0, "")) {
                        var sdf = new SdfGlyphProvider(raster, null);
                        float rasterPen = 0, sdfPen = 0;
                        for (int codePoint = ASCII_START; codePoint <= ASCII_END; codePoint++) {
                            var expected = raster.getGlyph(codePoint).info();
                            var actual = sdf.getGlyph(codePoint).info();
                            assertSame(expected, actual);
                            assertEquals(expected.getAdvance(false), actual.getAdvance(false));
                            assertEquals(expected.getAdvance(true), actual.getAdvance(true));
                            rasterPen += expected.getAdvance(false);
                            sdfPen += actual.getAdvance(false);
                            assertEquals(rasterPen, sdfPen);
                        }
                    }
                }
            }
        }
    }

    @Test void playerNamesKeepTheMeasuredInkBoxAcrossFiltersAndRetainPartialCoverage() throws Exception {
        var bounds = new SdfGlyphProvider.Bounds(1, 2, 7, 9);
        try (var input = Files.newInputStream(font("fira-sans-medium"));
             var strike = SdfStrike.open(input, weight("fira-sans-medium"))) {
            for (int tier = 0; tier < 4; tier++) {
                var field = strike.render('O');
                var bitmap = new NameGlyphBitmap(field, bounds, tier);
                int scale = tier < 2 ? 1 : 2;
                assertEquals(scale * field.width(), bitmap.getPixelWidth());
                assertEquals(scale * field.height(), bitmap.getPixelHeight());
                int pad = scale * (SdfTextMath.SPREAD + SdfTextMath.PADDING);
                float dx = pad * (bitmap.getRight() - bitmap.getLeft()) / bitmap.getPixelWidth();
                float dy = pad * (bitmap.getBottom() - bitmap.getTop()) / bitmap.getPixelHeight();
                assertEquals(bounds.left(), bitmap.getLeft() + dx, 1e-5);
                assertEquals(bounds.right(), bitmap.getRight() - dx, 1e-5);
                assertEquals(bounds.top(), bitmap.getTop() + dy, 1e-5);
                assertEquals(bounds.bottom(), bitmap.getBottom() - dy, 1e-5);
                var coverage = NameGlyphBitmap.coverage(strike.render('O'), tier);
                boolean solid = false, partial = false;
                for (int i = 0; i < coverage.pixels().length; i++) {
                    int alpha = coverage.pixels()[i] & 255;
                    solid |= alpha == 255;
                    partial |= alpha > 0 && alpha < 255;
                    int x = i % coverage.width(), y = i / coverage.width();
                    if (x == 0 || x == coverage.width() - 1 || y == 0 || y == coverage.height() - 1)
                        assertEquals(0, alpha);
                }
                assertTrue(solid && partial, "tier " + tier);
            }
        }
    }

    @Test void firstUseRasterizationHasAnOutsideBorderAndReportsItsCpuCost() throws Exception {
        int samples = ASCII_END - ASCII_START;
        long[] times = new long[samples];
        try (var input = Files.newInputStream(font("inter-medium"))) {
            long start = System.nanoTime();
            try (var strike = SdfStrike.open(input, weight("inter-medium"))) {
                long open = System.nanoTime() - start;
                assertNull(strike.render(ASCII_START));
                for (int index = 0; index < samples; index++) {
                    start = System.nanoTime();
                    var bitmap = strike.render(ASCII_START + index + 1);
                    times[index] = System.nanoTime() - start;
                    assertNotNull(bitmap);
                    assertTrue(bitmap.width() > 2 * (SdfTextMath.SPREAD + SdfTextMath.PADDING));
                    assertTrue(bitmap.height() > 2 * (SdfTextMath.SPREAD + SdfTextMath.PADDING));
                    byte[] pixels = bitmap.pixels();
                    boolean inside = false;
                    for (int row = 0; row < bitmap.height(); row++) for (int column = 0; column < bitmap.width(); column++) {
                        int value = Byte.toUnsignedInt(pixels[row * bitmap.width() + column]);
                        if (row == 0 || column == 0 || row == bitmap.height() - 1 || column == bitmap.width() - 1) {
                            assertEquals(0, value);
                        } else if (value > SdfTextMath.EDGE_BYTE) {
                            inside = true;
                        }
                    }
                    assertTrue(inside);
                }
                long total = Arrays.stream(times).sum();
                Arrays.sort(times);
        System.out.printf(java.util.Locale.ROOT,
                        "SDF CPU first use: face open %.3f ms; %d glyphs %.3f ms total, %.3f ms median, %.3f ms p95%n",
                        open / 1e6, samples, total / 1e6, times[samples / 2] / 1e6,
                        times[(int) Math.ceil(samples * .95) - 1] / 1e6);
            }
        }
    }

    @Test void edtMatchesFreeTypeBsdfAcrossAsciiGlyphs() throws Exception {
        byte[] bytes = Files.readAllBytes(font("inter-medium"));
        var memory = MemoryUtil.memAlloc(bytes.length).put(bytes).flip();
        FT_Face face = null;
        try (var stack = MemoryStack.stackPush()) {
            var pointer = stack.mallocPointer(1);
            synchronized (FreeTypeUtil.LIBRARY_LOCK) {
                assertEquals(0, FreeType.FT_New_Memory_Face(FreeTypeUtil.getLibrary(), memory, 0, pointer));
                face = FT_Face.create(pointer.get(0));
                assertEquals(0, FreeType.FT_Select_Charmap(face, FreeType.FT_ENCODING_UNICODE));
                com.aurora.client.ui.util.VariableFontAxis.applyWeight(face, weight("inter-medium"));
                var spread = stack.malloc(Integer.BYTES).putInt(0, SdfTextMath.SPREAD);
                assertEquals(0, FreeType.FT_Property_Set(FreeTypeUtil.getLibrary(), "bsdf", "spread", spread));
                assertEquals(0, FreeType.FT_Set_Pixel_Sizes(face, SdfTextMath.STRIKE_SIZE, SdfTextMath.STRIKE_SIZE));
            }
            long totalPixels = 0;
            long absDiffSum = 0;
            long nearEdgePixels = 0;
            long nearEdgeDiffSum = 0;
            int maxNearEdgeDiff = 0;
            for (int cp = ASCII_START + 1; cp <= ASCII_END; cp++) {
                synchronized (FreeTypeUtil.LIBRARY_LOCK) {
                    int idx = FreeType.FT_Get_Char_Index(face, cp);
                    if (idx == 0) continue;
                    assertEquals(0, FreeType.FT_Load_Glyph(face, idx, FreeType.FT_LOAD_NO_BITMAP | FreeType.FT_LOAD_NO_HINTING));
                    var slot = face.glyph();
                    assertEquals(0, FreeType.FT_Render_Glyph(slot, FreeType.FT_RENDER_MODE_NORMAL));
                    var bmp = slot.bitmap();
                    int iw = bmp.width(), ih = bmp.rows();
                    if (iw == 0 || ih == 0) continue;
                    int stride = Math.abs(bmp.pitch());
                    byte[] ink = new byte[iw * ih];
                    var src = bmp.buffer(stride * ih);
                    for (int r = 0; r < ih; r++) {
                        int sr = bmp.pitch() < 0 ? ih - 1 - r : r;
                        src.get(sr * stride, ink, r * iw, iw);
                    }
                    byte[] ours = com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(
                            ink, iw, ih, SdfTextMath.SPREAD, SdfTextMath.PADDING);

                    assertEquals(0, FreeType.FT_Render_Glyph(slot, FreeType.FT_RENDER_MODE_SDF));
                    int sw = bmp.width(), sh = bmp.rows(), sStride = Math.abs(bmp.pitch());
                    int pw = SdfTextMath.paddedSize(sw, SdfTextMath.PADDING);
                    var sBuf = bmp.buffer(sStride * sh);
                    for (int r = 0; r < sh; r++) {
                        int sr = bmp.pitch() < 0 ? sh - 1 - r : r;
                        for (int c = 0; c < sw; c++) {
                            int ftVal = Byte.toUnsignedInt(sBuf.get(sr * sStride + c));
                            int ourVal = Byte.toUnsignedInt(ours[(r + SdfTextMath.PADDING) * pw + c + SdfTextMath.PADDING]);
                            int diff = Math.abs(ftVal - ourVal);
                            totalPixels++;
                            absDiffSum += diff;
                            if (ftVal >= 64 && ftVal <= 192) {
                                nearEdgePixels++;
                                nearEdgeDiffSum += diff;
                                if (diff > maxNearEdgeDiff) maxNearEdgeDiff = diff;
                            }
                        }
                    }
                }
            }
            double mae = (double) absDiffSum / totalPixels;
            double edgeMae = (double) nearEdgeDiffSum / nearEdgePixels;
            System.out.printf(java.util.Locale.ROOT,
                    "SDF EDT vs FreeType bsdf: MAE=%.2f/255, near-edge MAE=%.2f/255 (%.3f px), near-edge max=%d/255%n",
                    mae, edgeMae, edgeMae * SdfTextMath.SPREAD / 128.0, maxNearEdgeDiff);
            assertTrue(edgeMae < 4.0, "near-edge MAE too large: " + edgeMae);
            assertTrue(maxNearEdgeDiff <= 40, "near-edge max diff too large: " + maxNearEdgeDiff);
        } finally {
            if (face != null) {
                synchronized (FreeTypeUtil.LIBRARY_LOCK) { FreeType.FT_Done_Face(face); }
            }
            MemoryUtil.memFree(memory);
        }
    }

    @Test void edtValidatesBoundsAndRejectsOverflowParameters() {
        var edt = com.aurora.client.ui.util.SdfDistanceField.class;
        assertNotNull(edt);
        assertThrows(IllegalArgumentException.class,
                () -> com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(null, 4, 4, 4, 1));
        assertThrows(IllegalArgumentException.class,
                () -> com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(new byte[16], -1, 4, 4, 1));
        assertThrows(IllegalArgumentException.class,
                () -> com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(new byte[16], 4, -1, 4, 1));
        assertThrows(IllegalArgumentException.class,
                () -> com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(new byte[16], 4, 4, 0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(new byte[16], 4, 4, 4, -1));
        assertThrows(IllegalArgumentException.class,
                () -> com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(new byte[15], 4, 4, 4, 1));
        // Division-based overflow guard rejects extreme dimensions/padding without overflow or OOM.
        assertThrows(IllegalArgumentException.class,
                () -> com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(new byte[1], 1, 1, 4, Integer.MAX_VALUE / 2));
        assertThrows(IllegalArgumentException.class,
                () -> com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(new byte[0], 0, 0, Short.MAX_VALUE, 1));

        byte[] emptyOut = com.aurora.client.ui.util.SdfDistanceField.fromAlphaBitmap(new byte[0], 0, 0, 4, 1);
        assertEquals(10 * 10, emptyOut.length);
        for (byte b : emptyOut) assertEquals(0, b);
    }
}
