package com.aurora.client.ui.util;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regressions for Wave 6A:
 * - Offscreen UiLayerCache captures never bypass RenderUtil capture (Blocks.Hitbox, MaterialSurface, ColorSetting).
 * - PortableBlurRenderer uses 3-frame in-flight result and retirement rings across 26.1/26.2/26.3.
 * - MaterialIconRenderer packs standard icons into shared shelf-packed RGBA atlas pages with 3-frame release.
 * - KeybindConflictLookup gates vanilla Controls conflict snapshots per frame (controlsFrame).
 * - Unified manager rows skip live drop-shadow rings, AuroraShapes.dropShadow uses AA rects, and bare GlassEditBox casts are removed.
 */
class Wave6VulkanCachesAtlasAndCaptureTest {

    @Test
    void offscreenLayerCapturesUseCaptureAwarePrimitives() throws IOException {
        String blocks = Files.readString(Path.of(
                "adapters/shared/src/client/java/dev/phenomena/gui/components/Blocks.java")).replace("\r\n", "\n");
        int hitboxClass = blocks.indexOf("public static final class Hitbox");
        assertTrue(hitboxClass >= 0, "Blocks.Hitbox class must exist");
        int hitbox = blocks.indexOf("UiLayerCache.drawSurface(g, plot", hitboxClass);
        assertTrue(hitbox >= 0, "Blocks.Hitbox must render through UiLayerCache.drawSurface");
        int hitboxEnd = blocks.indexOf("});", hitbox);
        String hitboxBody = blocks.substring(hitbox, hitboxEnd);
        assertFalse(hitboxBody.contains("g.fill("), "Blocks.Hitbox capture must not call direct g.fill");
        assertTrue(hitboxBody.contains("Pixel.fillLogical(g,"), "Blocks.Hitbox capture must use Pixel.fillLogical");

        String material = SourceTree.read("ui/component/MaterialSurface.java");
        int capture = material.indexOf("RenderUtil.beginCapture(cache.sink())");
        assertTrue(capture >= 0);
        String captureBlock = material.substring(capture, material.indexOf("RenderUtil.endCapture(previous)", capture));
        assertFalse(captureBlock.contains("AuroraShapes.dropShadow"),
                "MaterialSurface capture must use cache.softShadow, not AuroraShapes.dropShadow");
        assertTrue(captureBlock.contains("cache.softShadow(pad*scale"));

        String colorSetting = SourceTree.read("screen/setting/ColorSetting.java");
        assertFalse(colorSetting.contains("AuroraShapes.outline(ctx, 0, 0,"),
                "ColorSetting UiLayerCache captures must not call AuroraShapes.outline(ctx, 0, 0, ...)");
    }

    @Test
    void portableBlurRendererUsesThreeFrameInFlightAndRetirementRingsOnEveryLine() throws IOException {
        for (String line : List.of("26.1", "26.2", "26.3", "26.4")) {
            String src = Files.readString(Path.of("adapters/minecraft-" + line
                    + "/src/client/java/com/aurora/client/ui/render/blur/PortableBlurRenderer.java"))
                    .replace("\r\n", "\n");
            assertTrue(src.contains("retiredRing = new List[RING_FRAMES]"), line + ": 3-frame retirement ring");
            assertTrue(src.contains("inFlightResults = new List[RING_FRAMES]"), line + ": 3-frame in-flight result ring");
            assertTrue(src.contains("usedResults = inFlightResults[ringIndex]"), line + ": recycle results after RING_FRAMES");
        }
    }

    @Test
    void materialIconRendererShelfPacksIconsIntoSharedAtlases() {
        String icons = SourceTree.read("ui/util/MaterialIconRenderer.java");
        assertTrue(icons.contains("private static final class AtlasPage"));
        assertTrue(icons.contains("\"icon_atlas/\""));
        assertTrue(icons.contains("RELEASE_WAIT_1") && icons.contains("RELEASE_WAIT_2"),
                "evicted icon textures must survive 3 frames before release");
    }

    @Test
    void guiPerformanceAndFailSoftFixesAreWired() {
        String lookup = SourceTree.read("util/KeybindConflictLookup.java");
        assertTrue(lookup.contains("if (frame > 0L && frame == controlsFrame && controlsFingerprint != Long.MIN_VALUE) return;"));

        String shapes = SourceTree.read("util/AuroraShapes.java");
        assertTrue(shapes.contains("RenderUtil.drawRoundedRectAA(ctx, x, y + 1, w, h, r,"));

        String manager = SourceTree.read("screen/ManagerListScreen.java");
        assertTrue(manager.contains("if (MaterialSurface.unified()) return;"));
        assertTrue(manager.contains("for (int i = 1; i <= 5; i++)"));

        String slider = SourceTree.read("screen/setting/SliderSetting.java");
        assertFalse(slider.contains("((com.aurora.client.ui.component.GlassEditBox)"));
        assertTrue(slider.contains("instanceof com.aurora.client.ui.component.GlassEditBox"));

        String sound = SourceTree.read("screen/setting/SoundVolumeSetting.java");
        assertFalse(sound.contains("((GlassEditBox)"));
        assertTrue(sound.contains("instanceof GlassEditBox"));

        String font = SourceTree.read("ui/util/AuroraFontRenderer.java");
        assertTrue(font.contains("ROLE_FIT = new TextFit.Memo(1024)"));

        String detail = SourceTree.read("screen/FeatureDetailScreen.java");
        assertTrue(detail.contains("if (!sameControlList(prev, controls))"));
    }
}
