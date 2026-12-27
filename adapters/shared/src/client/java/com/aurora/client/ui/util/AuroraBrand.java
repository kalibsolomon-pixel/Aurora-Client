package com.aurora.client.ui.util;

import com.aurora.client.adapter.NativePipelines;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** Draw the white monogram at device resolution so even the small wave has smooth edges. */
public final class AuroraBrand {
    private static final int[] TIERS = {16, 32, 64, 128, 256, 512};
    private static final Identifier[] MARKS = {
        Identifier.fromNamespaceAndPath("aurora", "textures/ui/aurora_mark_16.png"),
        Identifier.fromNamespaceAndPath("aurora", "textures/ui/aurora_mark_32.png"),
        Identifier.fromNamespaceAndPath("aurora", "textures/ui/aurora_mark_64.png"),
        Identifier.fromNamespaceAndPath("aurora", "textures/ui/aurora_mark_128.png"),
        Identifier.fromNamespaceAndPath("aurora", "textures/ui/aurora_mark.png"),
        Identifier.fromNamespaceAndPath("aurora", "textures/ui/aurora_mark_512.png")
    };

    // The title, its settings button and the inspector can each use a different size.
    private static final UiLayerCache[] CACHE = {new UiLayerCache(), new UiLayerCache(), new UiLayerCache()};
    private static final Set<Identifier> UNAVAILABLE = new HashSet<>();
    private static int next;

    private AuroraBrand() {}

    static void invalidate() {
        for (UiLayerCache layer : CACHE) layer.retireCurrent();
        UNAVAILABLE.clear();
    }

    /** Pre-bakes the sidebar header monogram at the exact split-menu scale and 24-unit header size. */
    public static void warmMenuMark() {
        float scale = MenuScaleContext.splitMenuSpace().menuScale();
        int pixels = Math.max(1, Math.round(24 * scale));
        if (pixels < TIERS[TIERS.length - 1]) raster(pixels);
    }

    public static void draw(GuiGraphicsExtractor graphics, int x, int y, int size) {
        if (size <= 0) return;
        int pixels = Math.max(1, Math.round(size * MenuScaleContext.activeScale()));
        if (pixels < TIERS[TIERS.length - 1]) {
            UiLayerCache mark = raster(pixels);
            if (mark != null) {
                mark.blitAt(graphics, x, y, size, size);
                return;
            }
        }
        int tier = tierFor(pixels);
        int span = TIERS[tier];
        graphics.blit(NativePipelines.GUI_TEXTURED, MARKS[tier],
                x, y, 0f, 0f, size, size, span, span, span, span);
    }

    private static int tierFor(int pixels) {
        for (int i = 0; i < TIERS.length; i++) {
            if (TIERS[i] >= pixels) return i;
        }
        return TIERS.length - 1;
    }

    static Identifier sourceFor(int pixels) {
        return MARKS[tierFor(2 * pixels)];
    }

    private static UiLayerCache raster(int pixels) {
        for (UiLayerCache layer : CACHE) {
            if (layer.isCurrent(pixels)) return layer;
        }
        // Prefilter once at the actual output size. A bilinear blit alone only
        // samples four texels, even when a screen pixel covers dozens of them.
        Identifier source = sourceFor(pixels);
        if (UNAVAILABLE.contains(source)) return null;
        try (var stream = Minecraft.getInstance().getResourceManager().open(source);
             NativeImage image = NativeImage.read(stream)) {
            UiLayerCache layer = CACHE[next];
            next = (next + 1) % CACHE.length;
            layer.ensureSize(pixels, pixels);
            layer.writeResized(image);
            layer.commit(pixels);
            return layer;
        } catch (IOException | IllegalArgumentException invalidImage) {
            // A missing or malformed pack override should not trigger I/O every frame.
            UNAVAILABLE.add(source);
            return null;
        }
    }
}
