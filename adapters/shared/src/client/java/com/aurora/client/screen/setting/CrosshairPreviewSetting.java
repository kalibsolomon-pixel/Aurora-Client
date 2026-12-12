package com.aurora.client.screen.setting;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.CrosshairGeometry;
import com.aurora.client.hud.CrosshairRenderer;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.theme.UnifiedPalette;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Read-only samples at one magnification, so swapping into reach can be judged directly. */
public class CrosshairPreviewSetting extends FeatureSetting {
    private static final int ROW_H = 40, WELL = 36, GAP = 8, PAD = 8;
    private static final int INNER = WELL - 8;
    private static final String NORMAL = "Normal", REACH = "In reach";

    public CrosshairPreviewSetting() {
        super("Preview");
        description("Compare the normal crosshair and Reach Indicator at the same scale. Turn on Vanilla Blending to see both light and dark backgrounds.");
    }

    @Override public int baseHeight() { return ROW_H; }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        renderOverlay(ctx, x, y, width, mouseX, mouseY);
    }

    @Override
    public void renderOverlay(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        Font font = Minecraft.getInstance().font;
        if (font == null) return;
        AuroraConfig cfg = AuroraConfig.get();
        int extent = CrosshairGeometry.span(cfg.crosshairStyle, cfg.crosshairSize, cfg.crosshairThickness, cfg.crosshairGap);
        if (cfg.crosshairIndicatorEnabled) {
            extent = Math.max(extent, CrosshairGeometry.span(cfg.crosshairIndicatorStyle, cfg.crosshairIndicatorSize,
                    cfg.crosshairIndicatorThickness, cfg.crosshairIndicatorGap));
        }
        float zoom = zoomFor(extent);
        int wellY = y + (ROW_H - WELL) / 2;
        int textY = AuroraFontRenderer.textY(font, y, ROW_H);
        int left = x + PAD + 4;
        int labelEnd = left + font.width(label) + GAP;
        int right = x + width - PAD;
        if (cfg.crosshairIndicatorEnabled) {
            int normalW = font.width(NORMAL), reachW = font.width(REACH);
            boolean labelsFit = right - left >= normalW + reachW + 2 * WELL + 4 * GAP;
            int secondary = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
            drawWell(ctx, right - WELL, wellY, cfg, true, zoom);
            right -= WELL + GAP;
            if (labelsFit) {
                ctx.text(font, REACH, right - reachW, textY, secondary, false);
                right -= reachW + 2 * GAP;
                ctx.text(font, NORMAL, right - WELL - GAP - normalW, textY, secondary, false);
                labelEnd += GAP + normalW;
            }
        }
        drawWell(ctx, right - WELL, wellY, cfg, false, zoom);
        if (right - WELL >= labelEnd) {
            renderLabelWithTooltip(ctx, label, left, textY, MaterialSurface.color(ThemeToken.ON_BACKGROUND), mouseX, mouseY);
        }
    }

    private static void drawWell(GuiGraphicsExtractor ctx, int x, int y, AuroraConfig cfg, boolean indicator, float zoom) {
        float r = AuroraTheme.RADIUS_SMALL;
        int dark = ThemeManager.color(ThemeToken.MATERIAL_SUNKEN);
        if (MaterialSurface.unified()) MaterialSurface.inset(ctx, x, y, WELL, WELL, r, false);
        else {
            RenderUtil.drawRoundedRectAA(ctx, x, y, WELL, WELL, r, dark);
            RenderUtil.drawRoundedOutlineAA(ctx, x, y, WELL, WELL, r, 1.0f, ThemeManager.color(ThemeToken.MATERIAL_BORDER_STRONG));
        }
        // Give dark ink a light backing. For inversion show both backgrounds in one sample.
        int ink = indicator ? cfg.crosshairIndicatorColor : cfg.crosshairColor;
        if (cfg.crosshairVanillaBlend || UnifiedPalette.contrast(ink, dark) < 3) {
            int start = cfg.crosshairVanillaBlend ? WELL / 2 : 3;
            ctx.fill(x + start, y + 3, x + WELL - 3, y + WELL - 3, MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY));
        }
        CrosshairRenderer.drawConfigured(ctx, cfg, indicator, x + WELL / 2f, y + WELL / 2f, zoom);
    }

    /** Discrete zoom steps keep neighbouring Size values visually distinct. */
    static float zoomFor(int extent) {
        float fit = (float) INNER / Math.max(1, extent);
        if (fit < 0.5f) return fit;
        if (fit < 1) return fit < 0.75f ? 0.5f : 0.75f;
        return Math.min(8, (int) (fit * 2) / 2f);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        return false;
    }
}
