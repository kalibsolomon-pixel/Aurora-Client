package com.aurora.client.screen.setting;

import com.aurora.client.adapter.NativePipelines;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.render.AuroraSkyMath;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Still samples of the actual shader at midnight. The atlas has nine palette/quality
 * pairs at normal glow followed by the same nine at maximum glow. */
public final class AuroraPreviewSetting extends FeatureSetting {
    private static final Identifier ATLAS = Identifier.fromNamespaceAndPath("aurora", "textures/preview/borealis.png");
    private static final int W = 480, H = 96;
    private final AuroraConfig cfg;

    public AuroraPreviewSetting(AuroraConfig cfg) {
        super("Night Preview");
        this.cfg = cfg;
    }

    @Override public int baseHeight() { return 58; }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int width, int mx, int my) {
        x += 12;
        y += 3;
        int w = width - 20;
        if (w < 1) return;
        int row = (cfg.customSkyQuality == null ? 1 : cfg.customSkyQuality.ordinal()) * 3
                + (cfg.customSkyPalette == null ? 0 : cfg.customSkyPalette.ordinal());
        float glow = AuroraSkyMath.clamp(cfg.customSkyBrightness);
        Identifier resolved = glow > 0 ? com.aurora.client.ui.util.AsyncPreviewTextures.resolveOrNull(ATLAS) : null;
        if (glow < 1 || resolved == null) g.fillGradient(x, y, x + w, y + 52, 0xFF030513, 0xFF0D263D);
        if (glow > 0 && resolved != null) sample(g, resolved, x, y, w, row, Math.min(1, glow));
        if (glow > 1 && resolved != null) sample(g, resolved, x, y, w, row + 9, glow - 1);
    }

    private static void sample(GuiGraphicsExtractor g, Identifier texture, int x, int y, int w, int row, float opacity) {
        int tint = Math.round(255 * opacity) << 24 | 0xFFFFFF;
        g.blit(NativePipelines.GUI_TEXTURED, texture, x, y, 0, row * H, w, 52, W, H, W, 18 * H, tint);
    }

    @Override public boolean mouseClicked(double x, double y, int button, int left, int top, int width) {
        return false;
    }
}
