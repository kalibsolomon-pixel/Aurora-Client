package com.aurora.client.memory;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.FeatureIcons;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;

/** The same centered, aspect-preserving crop and missing-image fallback for Memories and Pulsar. */
public final class MemoryPreview {
    private static final String CLIP_GLYPH = FeatureIcons.get("memory");
    private static final String VIDEO_GLYPH = IconCatalog.glyph("videocam");

    private MemoryPreview() {}

    public static void draw(GuiGraphicsExtractor ctx, Font font, MemoryClips.Entry row, int tx, int ty, int width, int height) {
        // A stored image can predate the user's current masking settings.
        MemoryThumbnails.LoadedTexture thumb = AuroraConfig.get().streamerModeEnabled
                ? null : MemoryThumbnails.request(row.file());
        if (thumb != null) {
            double srcAspect = (double) thumb.width() / thumb.height();
            double dstAspect = (double) width / height;
            int regionW;
            int regionH;
            float u;
            float v;
            if (srcAspect > dstAspect) {
                regionH = thumb.height();
                regionW = Math.max(1, Math.min(thumb.width(), (int) Math.round(thumb.height() * dstAspect)));
                u = (thumb.width() - regionW) / 2f;
                v = 0f;
            } else {
                regionW = thumb.width();
                regionH = Math.max(1, Math.min(thumb.height(), (int) Math.round(thumb.width() / dstAspect)));
                u = 0f;
                v = (thumb.height() - regionH) / 2f;
            }
            ctx.blit(RenderPipelines.GUI_TEXTURED, thumb.id(),
                    tx, ty, u, v, width, height, regionW, regionH, thumb.width(), thumb.height(), -1);
            RenderUtil.drawRoundedOutlineAA(ctx, tx, ty, width, height, AuroraTheme.RADIUS_SMALL, 1.0f,
                    ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND), 0x26));
        } else {
            MaterialSurface.inset(ctx, tx, ty, width, height, AuroraTheme.RADIUS_SMALL, false);
            String glyph = MemoryClipFile.KIND_RECORDING.equals(row.meta().kind()) ? VIDEO_GLYPH : CLIP_GLYPH;
            MaterialIconRenderer.drawIcon(ctx, font, glyph,
                    tx + width / 2f, ty + height / 2f, 16f,
                    ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED));
        }
    }
}
