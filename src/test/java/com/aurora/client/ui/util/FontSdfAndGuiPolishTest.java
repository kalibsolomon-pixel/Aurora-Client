package com.aurora.client.ui.util;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression tests for Wave 2: EphemeraBridge callsite, SDF pipeline, FontHook, deferred rescaling, and GUI polish. */
class FontSdfAndGuiPolishTest {

    @Test void fastLtrPlainAcceptsUiSymbolsAndRejectsFormattingOrBidi() {
        assertTrue(FontHook.isFastLtrPlain("Aurora Client 3.13.6"));
        assertTrue(FontHook.isFastLtrPlain("Café — 2.75× • Auto… → ∞"));
        assertFalse(FontHook.isFastLtrPlain("§aGreen"));
        assertFalse(FontHook.isFastLtrPlain("שלום"));
        assertFalse(FontHook.isFastLtrPlain("مرحبا"));
        assertFalse(FontHook.isFastLtrPlain("abc\u202Edef"));
        assertFalse(FontHook.isFastLtrPlain("abc\u200Edef"));
        assertFalse(FontHook.isFastLtrPlain("abc\u2066def"));
        assertFalse(FontHook.isFastLtrPlain("emoji \uD83D\uDD25"));
    }

    @Test void ephemeraBridgeUsesInlinableMutableCallSites() {
        String bridge = SourceTree.read("compat/EphemeraBridge.java");
        assertTrue(bridge.contains("private static final MutableCallSite SDF_GLYPH_SITE"));
        assertTrue(bridge.contains("private static final MethodHandle SDF_GLYPH_INVOKER = SDF_GLYPH_SITE.dynamicInvoker();"));
        assertTrue(bridge.contains("MutableCallSite.syncAll("));
        assertFalse(bridge.contains("volatile MethodHandle"));
    }

    @Test void sdfPipelineLocksFreeTypeSharesBuffersDefersRasterAndCachesFontSets() {
        String strike = SourceTree.read("ui/text/SdfStrike.java");
        int renderStart = strike.indexOf("Bitmap render(int codePoint)");
        assertTrue(renderStart > 0);
        assertTrue(strike.indexOf("synchronized (FreeTypeUtil.LIBRARY_LOCK)", renderStart) > renderStart,
                "SdfStrike.render must hold FreeTypeUtil.LIBRARY_LOCK");
        assertTrue(strike.contains("static SdfStrike openShared("),
                "SdfStrike must support shared TTF buffers across variable-font weights");

        String sets = SourceTree.read("ui/text/SdfFontSets.java");
        assertTrue(sets.contains("Map<Identifier, ByteBuffer> fontBuffers"),
                "SdfFontSets must deduplicate native TTF buffers per physical font file");

        String provider = SourceTree.read("ui/text/SdfGlyphProvider.java");
        assertTrue(provider.contains("private BakedGlyph rasterGlyph()"),
                "SdfGlyphProvider must defer raster atlas stitching until fallback is actually needed");
        assertTrue(provider.contains("float edgePad = pad - 0.5f;"),
                "SdfGlyphProvider.Bounds.padded must match SdfAtlas half-texel UV inset");

        String atlas = SourceTree.read("ui/text/SdfAtlas.java");
        assertTrue(atlas.contains("private int activePage"),
                "SdfAtlas must start insertion probes from activePage");

        String manager = SourceTree.read("mixin/SdfFontManagerMixin.java");
        assertTrue(manager.contains("aurora$resolvedSdf"),
                "SdfFontManagerMixin must cache resolved SDF FontSets by alias Identifier");
    }

    @Test void deferredFontSetsStayDeferredAcrossRescalesAndFontSplitUsesAuroraFont() {
        String deferred = SourceTree.read("mixin/FontSetDeferredMixin.java");
        assertTrue(deferred.contains("reload(Ljava/util/List;Ljava/util/Set;)V"),
                "FontSetDeferredMixin must intercept reload(List, Set) to avoid eager initialization on rescale");
        assertTrue(deferred.contains("AuroraFontQuality.ensureCurrent("),
                "Deferred font sets must rescale lazily on first materialization");

        String fontMixin = SourceTree.read("mixin/MixinFont.java");
        assertTrue(fontMixin.contains("FontHook.split("), "MixinFont must intercept Font.split");
        assertTrue(fontMixin.contains("FontHook.wordWrapHeight("), "MixinFont must intercept Font.wordWrapHeight");

        String fontHook = SourceTree.read("ui/util/FontHook.java");
        assertFalse(fontHook.contains("styledCopy("), "FontHook.widthFormatted must not deep-copy Components");
    }

    @Test void floatingPopupsAreOpaqueAndEditBoxToastUseOpticalTextY() {
        assertTrue(SourceTree.read("screen/setting/EnumSetting.java").contains("MaterialSurface.tooltipFace("),
                "EnumSetting dropdown must use opaque tooltipFace");
        assertTrue(SourceTree.read("screen/setting/ColorSetting.java").contains("MaterialSurface.tooltipFace("),
                "ColorSetting popup must use opaque tooltipFace");
        assertTrue(SourceTree.read("mixin/EditBoxMixin.java").contains("AuroraFontRenderer.textY(font, y, h)"));
        assertTrue(SourceTree.read("ui/component/Toast.java").contains("AuroraFontRenderer.textY(font, ty, 18)"));
        assertTrue(SourceTree.read("ui/util/UiLayerCache.java")
                .contains("public void blitAt(GuiGraphicsExtractor g, float x, float y, int logicalW, int logicalH, int tint)"));
    }
}
