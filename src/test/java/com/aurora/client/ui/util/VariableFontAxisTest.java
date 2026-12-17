package com.aurora.client.ui.util;

import com.aurora.client.SourceTree;
import net.minecraft.client.gui.font.providers.FreeTypeUtil;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.freetype.FT_Bitmap;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FreeType;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class VariableFontAxisTest {

    @Test void mapsVariableFamiliesToSharedFileAndWeight() {
        assertEquals(Identifier.fromNamespaceAndPath("aurora", "font/inter-variable.ttf"),
                VariableFontAxis.resolveResource(Identifier.fromNamespaceAndPath("aurora", "font/inter-medium.ttf")));
        assertEquals(500, VariableFontAxis.weightFor(Identifier.fromNamespaceAndPath("aurora", "inter-medium.ttf")));

        assertEquals(Identifier.fromNamespaceAndPath("aurora", "inter-variable-italic.ttf"),
                VariableFontAxis.resolveResource(Identifier.fromNamespaceAndPath("aurora", "inter-bold-italic.ttf")));
        assertEquals(700, VariableFontAxis.weightFor(Identifier.fromNamespaceAndPath("aurora", "font/inter-bold-italic.ttf")));

        assertEquals(Identifier.fromNamespaceAndPath("aurora", "font/public-sans-variable.ttf"),
                VariableFontAxis.resolveResource(Identifier.fromNamespaceAndPath("aurora", "font/public-sans-semibold.ttf")));
        assertEquals(600, VariableFontAxis.weightFor(Identifier.fromNamespaceAndPath("aurora", "public-sans-semibold.ttf")));

        // Static and reserved-name fonts stay untouched.
        Identifier fira = Identifier.fromNamespaceAndPath("aurora", "font/fira-sans-bold.ttf");
        assertEquals(fira, VariableFontAxis.resolveResource(fira));
        assertEquals(0, VariableFontAxis.weightFor(fira));

        Identifier icons = Identifier.fromNamespaceAndPath("aurora", "font/material_symbols_rounded.ttf");
        assertEquals(icons, VariableFontAxis.resolveResource(icons));
        assertEquals(0, VariableFontAxis.weightFor(icons));
    }

    @Test void nativeFreeTypeInstantiatesDistinctWeightsFromVariableTtf() throws Exception {
        Path fontPath = SourceTree.resolve("adapters/shared/src/client/resources/assets/aurora/font/inter-variable.ttf");
        byte[] bytes = Files.readAllBytes(fontPath);
        long lightInk = renderInkSum(bytes, 400);
        long boldInk = renderInkSum(bytes, 700);
        assertTrue(lightInk > 0, "Regular weight must render visible ink");
        assertTrue(boldInk > lightInk * 1.25, "Bold (700) ink " + boldInk + " must be noticeably heavier than Regular (400) ink " + lightInk);
    }

    private static long renderInkSum(byte[] bytes, int weight) {
        ByteBuffer mem = MemoryUtil.memAlloc(bytes.length);
        FT_Face face = null;
        try {
            mem.put(bytes).flip();
            synchronized (FreeTypeUtil.LIBRARY_LOCK) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    var ptr = stack.mallocPointer(1);
                    FreeTypeUtil.assertError(FreeType.FT_New_Memory_Face(FreeTypeUtil.getLibrary(), mem, 0L, ptr), "open");
                    face = FT_Face.create(ptr.get(0));
                }
                FreeTypeUtil.assertError(FreeType.FT_Select_Charmap(face, FreeType.FT_ENCODING_UNICODE), "charmap");
                VariableFontAxis.applyWeight(face, weight);
                FreeTypeUtil.assertError(FreeType.FT_Set_Pixel_Sizes(face, 0, 48), "size");
                int glyphIndex = FreeType.FT_Get_Char_Index(face, 'H');
                assertTrue(glyphIndex != 0);
                FreeTypeUtil.assertError(FreeType.FT_Load_Glyph(face, glyphIndex, FreeType.FT_LOAD_RENDER | FreeType.FT_LOAD_NO_HINTING), "load");
                FT_Bitmap bmp = face.glyph().bitmap();
                int w = bmp.width(), h = bmp.rows(), pitch = Math.abs(bmp.pitch());
                ByteBuffer buf = bmp.buffer(pitch * h);
                long sum = 0;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        sum += buf.get(y * pitch + x) & 0xFF;
                    }
                }
                return sum;
            }
        } finally {
            if (face != null) {
                synchronized (FreeTypeUtil.LIBRARY_LOCK) {
                    FreeType.FT_Done_Face(face);
                }
            }
            MemoryUtil.memFree(mem);
        }
    }
}
