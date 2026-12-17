package com.aurora.client.ui.util;

import com.aurora.client.SourceTree;
import com.aurora.client.util.AuroraTheme;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

/** Conformance checks for fixed square UI corners. */
class SquareModeConformanceTest {

    private static String read(String path) {
        try {
            return Files.readString(SourceTree.resolve(path));
        } catch (java.io.IOException e) {
            return fail("source not readable: " + path);
        }
    }

    // ------------------------------------------------------------------
    // The token table every migrated site resolves through.
    // ------------------------------------------------------------------

    @Test
    void everyUiRadiusIsZero() {
        assertEquals(0, AuroraTheme.RADIUS);
        assertEquals(0, AuroraTheme.RADIUS_SMALL);
        assertEquals(0, AuroraTheme.RADIUS_LARGE);
    }

    // ------------------------------------------------------------------
    private static int countOf(String src, String needle) {
        int count = 0;
        for (int i = src.indexOf(needle); i >= 0; i = src.indexOf(needle, i + 1)) count++;
        return count;
    }

    @Test
    void inspectorUsesRoundedSelectionInsideTheSharedFrame() {
        String sidebar = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/SplitMenu.java");
        assertTrue(sidebar.contains("MaterialSurface.cached(g, x, ry + 1, width, h - 2, 8,"));
        assertTrue(sidebar.contains("new ToggleSwitch(m::isEnabled, m::setEnabled).capsule()"));
    }

    @Test
    void scrollbarThumbsHaveRoundCaps() {
        String src = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/ui/component/ScrollbarChrome.java");
        assertTrue(src.contains("w / 2f, color"),
                "the shared scrollbar thumb follows the theme");
        String browser = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/ResourcePackBrowserScreen.java");
        assertTrue(browser.contains("trackW / 2f, col);"));
        assertTrue(browser.contains("trackW / 2f, thumbCol);"));
        String host = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/SplitMenu.java");
        assertFalse(host.contains("MECHANICAL"), "the retired exemption is not documented as current");
    }

    // ------------------------------------------------------------------
    // Manager toast + pack-browser toast agree on the token.
    // ------------------------------------------------------------------

    @Test
    void managerToastUsesFieldRadius() {
        String src = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/ManagerListScreen.java");
        assertTrue(src.contains("toast.render(ctx, this.font, this.width, this.height,\n"
                        + "                MaterialSurface.FIELD_RADIUS);"),
                "the manager toast is ordinary feedback chrome — tokenized");
        assertFalse(src.contains("this.height, 4)"),
                "the toast literal 4 must not return");
        // The pack browser's toast already passed the token — both screens
        // now share one radius policy.
        String rpbs = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/ResourcePackBrowserScreen.java");
        assertTrue(rpbs.contains("MaterialSurface.FIELD_RADIUS"),
                "the pack browser toast keeps its tokenized radius");
    }

    // ------------------------------------------------------------------
    // Color picker preview, pad and strips.
    // ------------------------------------------------------------------

    @Test
    void colorPickerPreviewAndStripsUseFieldRadius() {
        String src = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/ColorPickerScreen.java");
        assertTrue(src.contains("Math.min(previewH / 2f, MaterialSurface.FIELD_RADIUS)"),
                "the preview sample uses the ColorSwatch roundness pattern");
        assertFalse(src.contains("previewW, previewH, 4,"),
                "the preview literal 4 must not return");
        assertEquals(0, countOf(src, ", 6, 1.0f, 0xFFFFFFFF);"), "no literal frame radius remains");
        assertEquals(3, countOf(src, ", radius, 1.0f, 0xFFFFFFFF);"), "pad/hue/alpha frames");
        assertEquals(3, countOf(src, "Cache.clipRounded(0, 0, "), "pad/hue/alpha clips");
        assertTrue(src.contains("return MaterialSurface.FIELD_RADIUS;"));
    }

    @Test
    void hudPanelsKeysAndSquareMinimapUseSquareCorners() {
        String hud = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/util/HudBackgrounds.java");
        assertTrue(hud.contains("case SOLID -> ctx.fill("));
        String keys = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/hud/module/KeystrokesModule.java");
        assertTrue(keys.contains("keycaps.draw(ctx, x, y, w, h, 0f, t,"));
        String minimap = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/hud/module/MinimapModule.java");
        assertTrue(minimap.contains("cfg.minimapCircular ? size * .5f\n                : 0f"));
        assertFalse(minimap.contains("ThemeCorners"));
    }

    @Test
    void hudCornerFieldsAndSettingsAreRetired() {
        for (var field : com.aurora.client.config.AuroraConfig.class.getFields()) {
            assertFalse(field.getName().endsWith("ThemeCorners"), field.getName());
        }
        String registry = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/FeatureRegistry.java");
        assertFalse(registry.contains("Theme Corner Radius"));
    }

    @Test
    void toggleAndSliderShapesUseSquareCorners() {
        String toggle = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/ui/component/ToggleSwitch.java");
        String slider = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/ui/component/Slider.java");
        assertFalse(toggle.contains("h / 2f;") || toggle.contains("h/2,"), "no fixed capsule radius on the switch");
        assertFalse(toggle.contains("drawCircleAA"), "the switch thumb uses square corners");
        assertTrue(countOf(toggle, "AuroraTheme.RADIUS") >= 2, "fallback track and thumb follow the theme");
        String material = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/ui/component/MaterialSurface.java");
        assertTrue(material.contains("SwitchGeometry.inset(") && material.contains("SwitchGeometry.travel("));
        assertFalse(slider.contains("TRACK_H / 2f,") || slider.contains("TRACK_H / 2f + 3f"),
                "no fixed capsule radius on the slider track or its rings");
        assertTrue(slider.contains("return AuroraTheme.RADIUS"), "the track follows the theme");
        assertTrue(slider.contains("AuroraTheme.RADIUS, knob()"), "the knob follows the theme");
    }

    @Test
    void hudEditorChromeUsesSquareCorners() {
        String src = read(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/HudEditorScreen.java");
        assertTrue(src.contains("ctx.fill("));
        assertFalse(src.contains("drawRoundedRectAA"),
                "HUD editor chrome uses square edges");
    }
}
