package com.aurora.client.ui.util;

import com.aurora.client.SourceTree;
import com.mojang.blaze3d.platform.NativeImage;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** Regression guards for GUI cache stability, deferred GPU retirement and blur/shape rendering. */
class GuiCacheAndBlurRegressionTest {

    private static NativeImage pixels(UiLayerCache cache) throws Exception {
        var field = UiLayerCache.class.getDeclaredField("image");
        field.setAccessible(true);
        return (NativeImage) field.get(cache);
    }

    @Test void clipRoundedMatchesExactSdfAcrossCornersEdgesAndInterior() throws Exception {
        float[][] cases = {
                {0f, 0f, 32f, 24f, 6f},
                {2.25f, 1.75f, 27.5f, 19.5f, 5.5f},
                {3f, 2f, 20f, 16f, 0f},
                {0f, 0f, 12f, 12f, 10f}
        };
        for (float[] tc : cases) {
            int w = 32, h = 24;
            float rx = tc[0], ry = tc[1], rw = tc[2], rh = tc[3], rad = tc[4];
            var cache = new UiLayerCache();
            try {
                cache.ensureSize(w, h);
                cache.writeArgb((x, y) -> 0xE0336699);
                cache.clipRounded(rx, ry, rw, rh, rad);
                NativeImage img = pixels(cache);
                float r = Math.min(rad, Math.min(rw, rh) / 2f);
                double halfW = rw * 0.5, halfH = rh * 0.5;
                double cx = rx + halfW, cy = ry + halfH;
                double innerX = halfW - r, innerY = halfH - r;
                for (int py = 0; py < h; py++) {
                    for (int px = 0; px < w; px++) {
                        double qx = Math.abs(px + 0.5 - cx) - innerX;
                        double qy = Math.abs(py + 0.5 - cy) - innerY;
                        double dist = Math.hypot(Math.max(qx, 0.0), Math.max(qy, 0.0))
                                + Math.min(Math.max(qx, qy), 0.0) - r;
                        int cov = (int) Math.round(Math.max(0.0, Math.min(1.0, 0.5 - dist)) * 255.0);
                        int expectedAlpha = Math.min(0xE0, cov);
                        int actual = img.getPixel(px, py);
                        int fx = px, fy = py;
                        assertEquals(expectedAlpha, actual >>> 24,
                                () -> "alpha mismatch at (" + fx + "," + fy + ") for r=" + rad);
                        assertEquals(0x336699, actual & 0x00FFFFFF);
                    }
                }
            } finally {
                cache.dispose();
            }
        }
    }

    @Test void retireResourceDefersCloseUntilBeginFrame() {
        AtomicBoolean closed = new AtomicBoolean(false);
        UiLayerCache.retireResource(() -> closed.set(true));
        assertFalse(closed.get(), "retired resource must stay alive until the next frame boundary");
        UiLayerCache.beginFrame();
        assertTrue(closed.get(), "beginFrame must release retired resources");
    }

    @Test void materialIconCacheCoexistsAcrossHudAndMenuScalesAndHoldsFreeTypeLock() {
        String src = SourceTree.read("ui/util/MaterialIconRenderer.java");
        assertFalse(src.contains("cachedScaleKey"), "switching between HUD and menu scale must not wipe the icon cache");
        assertTrue(src.contains("synchronized (FreeTypeUtil.LIBRARY_LOCK)"),
                "FreeType calls must hold FreeTypeUtil.LIBRARY_LOCK");
    }

    @Test void unifiedOpaqueButtonsAndDetailRowsSkipRedundantWork() {
        String button = SourceTree.read("ui/component/Button.java");
        assertTrue(button.contains("private boolean unifiedNeedsGlass()"),
                "opaque unified buttons must skip the GPU blur pass");
        assertTrue(button.contains("MAX_SURFACE_TEMPLATES"),
                "legacy button surface template cache must be bounded");

        String detail = SourceTree.read("screen/FeatureDetailScreen.java");
        assertTrue(detail.contains("boolean useRowCache = !MaterialSurface.unified();"),
                "unified detail screen must not allocate or upload a blank rowCache texture");
    }

    @Test void portableBlurAndShapeShaderRetainPoolingAndFiniteMathGuards() throws Exception {
        String blur = SourceTree.read("ui/render/blur/PortableBlurRenderer.java");
        assertTrue(blur.contains("class ScratchPool"), "blur scratch targets must be shared via ScratchPool");
        assertTrue(blur.contains("uniformRing"), "blur uniforms must reuse persistent ring buffers");
        assertTrue(blur.contains("freeResults"), "blur output targets must be pooled across frames");

        String shader = Files.readString(SourceTree.resolve(
                SourceTree.ADAPTER + "/src/client/resources/assets/aurora/shaders/core/ui_shape.fsh")).replace("\r\n", "\n");
        assertTrue(shader.contains("s > 0.0 ? pow(s, 0.2) : 0.0"),
                "squircle pow must guard zero bases against undefined GLSL pow(0.0, y)");
        assertTrue(shader.contains("length(vec2(dFdx(d), dFdy(d)))"),
                "anti-aliasing must use isotropic Euclidean screen-space derivatives");

        String main = SourceTree.read("screen/AuroraScreen.java");
        assertFalse(main.contains("0x08f"), "hex float literal must not exceed 1.0 alpha");
        assertFalse(main.contains("0x53f"), "hex float literal must not exceed 1.0 alpha");
    }
}
