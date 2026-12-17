package com.aurora.client.ui.component;

import com.aurora.client.SourceTree;
import com.aurora.client.theme.ThemeDefinition;
import com.aurora.client.theme.ThemeResolver;
import com.aurora.client.theme.ThemeToken;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MaterialSurfaceContractTest {

    private static final Path SOURCE = SourceTree.resolve(
            SourceTree.ADAPTER + "/src/client/java/com/aurora/client/ui/component/MaterialSurface.java");

    @Test void retentionInvalidatesOnThemeScaleAndRadiusWithoutScreenOwnership() throws Exception {
        String source=Files.readString(SOURCE);
        assertTrue(source.contains("templateGeneration!=generation"));
        assertTrue(source.contains("templateScale!=scale"));
        assertTrue(source.contains("templateRadius!=radius"));
        assertFalse(source.contains("templateOwner"));
        assertFalse(source.contains("cache.dispose()"),"all template disposal must be deferred");
    }

    @Test void windowTemplatesRetireWhenReturningToGameplay() {
        String glass = SourceTree.read("ui/component/GlassSurface.java");
        int frameBegin = glass.indexOf("public static void beginFrame()");
        int retire = glass.indexOf("MaterialSurface.beginFrame();", frameBegin);
        int drain = glass.indexOf("UiLayerCache.beginFrame();", frameBegin);
        assertTrue(frameBegin >= 0 && retire > frameBegin && drain > retire);
        String material = SourceTree.read("ui/component/MaterialSurface.java");
        assertTrue(material.contains("NativeUi.screen(mc)==null) {\n            if(TEMPLATES.size()>0) disposeTemplates();"));
        assertTrue(material.contains("TEMPLATES.clear();"));
        assertTrue(material.contains("cache.windowFace(raster, fill, pad, logicalW, logicalH);"));
    }

    @Test void tooltipFaceKeepsPanelContrastAtEveryWindowOpacity() {
        String presenter = SourceTree.read("ui/component/TooltipPresenter.java");
        assertTrue(presenter.contains("MaterialSurface.tooltipFace("));
        String material = SourceTree.read("ui/component/MaterialSurface.java");
        int start = material.indexOf("public static void tooltipFace(");
        assertTrue(start >= 0);
        assertTrue(material.substring(start, material.indexOf("\n    }", start))
                .contains("color(ThemeToken.MATERIAL_PANEL) | 0xff000000"));
        int waypoint = material.indexOf("public static void floatingTooltip(");
        assertTrue(waypoint >= 0 && material.substring(waypoint, material.indexOf("\n    }", waypoint))
                .contains("tooltipFace("));
        var definition = ThemeDefinition.defaults();
        for (double opacity : new double[]{0, .42, 1}) {
            definition.backgroundOpacity = opacity;
            var theme = ThemeResolver.resolve(definition, true);
            int panel = theme.color(ThemeToken.MATERIAL_PANEL);
            int window = theme.color(ThemeToken.WINDOW_FILL);
            assertEquals(255, panel >>> 24);
            assertEquals(ThemeResolver.backgroundAlpha(opacity), window >>> 24);
            assertEquals(window & 0xffffff, panel & 0xffffff);
        }
    }

    @Test void bevelIsTheOnlyWindowFrameAndNeverCapturesTheBackdrop() {
        String material = SourceTree.read("ui/component/MaterialSurface.java");
        int parent = material.indexOf("public static void parent(");
        int finish = material.indexOf("windowFinish(g, x, y, w, h, radius, contentInset, 1, ThemeToken.WINDOW_FILL);", parent);
        assertTrue(parent >= 0 && finish > parent);
        // One frame since 2026-11-18: no level switch and no flat legacy outline behind it.
        assertFalse(material.substring(parent, material.indexOf("\n    }", finish)).contains("windowOutline()"));
        assertFalse(material.contains("windowBevelEnabled"));
        assertFalse(material.contains("backgroundOpacity()"));
        for (String host : new String[]{"FeatureDetailScreen", "ManagerListScreen", "IconPickerScreen",
                "ProfileOptionsScreen", "ColorPickerScreen", "ResourcePackBrowserScreen", "ScreenshotManagerScreen"}) {
            String code = SourceTree.read("screen/" + host + ".java");
            int dim = code.indexOf("GlassSurface.overlayDim(", code.indexOf("GlassSurface.beginGlassPass()"));
            assertTrue(dim >= 0 && code.indexOf("MaterialSurface.parent(", dim) > dim, host);
        }
    }

    @Test void resourcePackManagerKeepsVanillasLayoutWithoutAWindow() {
        // Owner, 2026-11-23: vanilla's pack screen with Aurora's elements, not a bordered window.
        String code = SourceTree.read("screen/ResourcePackManagerScreen.java");
        assertFalse(code.contains("MaterialSurface.parent("));
        assertFalse(code.contains("GlassSurface."));
        assertFalse(code.contains("glassBackground(true)"));
        assertTrue(code.contains("g.blurBeforeThisStratum()"));
        assertTrue(code.contains("g.fill(0, 0, width, height, canvas)"));
        assertTrue(code.contains("ThemeManager.withAlpha(canvas, 104)"));
        // Vanilla's 200 px column is the floor; columns grow with the screen (owner, 2026-12-07).
        assertTrue(code.contains("private static final int LIST_W = 200;"));
        assertTrue(code.contains("private static final int LIST_MAX_W = 320;"));
    }

    @Test
    void parentWindowHostsSuppressStandaloneChildCaptures() throws Exception {
        String glass = Files.readString(SourceTree.resolve(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/ui/component/GlassSurface.java"));
        int card = glass.indexOf("public static boolean card(");
        int container = glass.indexOf("public static boolean container(", card);
        String body = glass.substring(card, container);
        assertTrue(body.contains("screen.parentGlassOnly()) return false"));
        assertTrue(body.indexOf("return false") < body.indexOf("return paint"));
        for (String host : new String[]{"ProfileManagerScreen", "FeatureDetailScreen"}) {
            String source = Files.readString(SourceTree.resolve(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/" + host + ".java"));
            assertTrue(source.contains("boolean parentGlassOnly() { return true; }"));
        }
    }

    @Test
    void embeddedChildrenDoNotOwnBlurOrGlassRims() throws Exception {
        String source = Files.readString(SOURCE);
        assertFalse(source.contains("BlurPanelRenderer"));
        assertFalse(source.contains("drawRimFinish"));
        assertTrue(source.contains("ThemeToken.SURFACE_VARIANT"));
        assertTrue(source.contains("ThemeManager.stainedTint()"));
    }

    @Test
    void floatingSurfaceUsesSemanticMaterialTokens() throws Exception {
        String source = Files.readString(SOURCE);
        assertTrue(source.contains("ThemeToken.SURFACE"));
        assertTrue(source.contains("ThemeToken.BORDER"));
        assertFalse(source.contains("ContrastDerivations"));
        assertFalse(source.contains("AdaptiveOnAccentTreatment"));
    }
}
