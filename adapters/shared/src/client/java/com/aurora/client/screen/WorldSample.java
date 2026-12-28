package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.setting.FeatureSetting;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Small illustrative samples. These never touch world or renderer state. */
final class WorldSample extends FeatureSetting {
    enum Mode { LIGHT, MOTION, COLOR, BLOCK, OPPONENT, CHAT }
    private static final int[] COLORS = {0xE27666, 0xF2BC76, 0xA2CE89, 0x6FC6C9, 0x789BD4, 0xB18FC9};
    private final Mode mode;
    private String last, fitted;
    private int room, style;

    WorldSample(Mode mode) {
        super("");
        this.mode = mode;
    }

    @Override public int baseHeight() { return mode == Mode.BLOCK ? 48 : 32; }
    @Override public boolean mouseClicked(double mx, double my, int b, int x, int y, int w) { return false; }

    private void caption(GuiGraphicsExtractor g, String text, int x, int y, int width, int color) {
        var font = Minecraft.getInstance().font;
        int key = AuroraFontRenderer.styleKey();
        if (style != key || room != width || !text.equals(last)) {
            last = text;
            room = width;
            style = key;
            fitted = AuroraFontRenderer.ellipsize(font, text, Math.max(0, width), 0);
        }
        g.text(font, fitted, x, AuroraFontRenderer.textY(font, y, baseHeight()), color, false);
    }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int w, int mx, int my) {
        var cfg = AuroraConfig.get();
        int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int accent = MaterialSurface.color(ThemeToken.ACCENT);
        int left = x + 12, width = w - 24;
        switch (mode) {
            case LIGHT -> {
                caption(g, "Before / After", left, y, width - 82, ink);
                for (int i = 0; i < 2; i++) {
                    int a = left + width - 78 + i * 40;
                    float gain = i == 0 ? 1 : (float) Math.sqrt(cfg.fullBrightGamma / 100.0);
                    for (int j = 0; j < 3; j++) {
                        int grey = Math.min(255, Math.round((22 + 21 * j) * gain));
                        g.fill(a + j * 12, y + 6, a + j * 12 + 12, y + 26, 0xFF000000 | grey * 0x010101);
                    }
                }
            }
            case MOTION -> {
                caption(g, "Camera pan", left, y, width - 82, ink);
                var type = cfg.motionBlurType;
                double strength = com.aurora.client.util.PackTweaksMath.clampMotionBlur(cfg.motionBlurStrength);
                int a = left + width - 30;
                int trails = switch (type) {
                    case CLASSIC -> 4;
                    case DIRECTIONAL -> 0;
                    case FRAME_BLEND -> 1;
                    case NATURAL, HYBRID -> 2;
                };
                for (int j = trails; strength > 0 && j > 0; j--) {
                    int dx = (int) Math.round(j * (type == AuroraConfig.MotionBlurType.FRAME_BLEND ? 24 : 14) * strength);
                    int alpha = (int) ((trails + 1 - j) * 180 * strength / trails);
                    g.fill(a - dx, y + 6, a + 15 - dx, y + 26, (alpha << 24) | (accent & 0xFFFFFF));
                }
                if (type.usesCamera()) {
                    for (int i = 3; i > 0; i--) {
                        int spread = (int) Math.round(i * 5 * strength);
                        if (spread > 0) g.fill(a - spread, y + 6, a + 15 + spread, y + 26,
                                (60 << 24) | (accent & 0xFFFFFF));
                    }
                }
                g.fill(a, y + 6, a + 15, y + 26, accent);
            }
            case COLOR -> {
                for (int i = 0; i < COLORS.length; i++) {
                    int rgb = COLORS[i], color = 0xFF000000;
                    int grey = ((rgb >> 16) + (rgb >> 8 & 255) + (rgb & 255)) / 3;
                    for (int shift = 0; shift < 24; shift += 8) {
                        int channel = rgb >> shift & 255;
                        color |= Math.clamp(Math.round(grey + (channel - grey) * cfg.colorSaturation), 0, 255) << shift;
                    }
                    g.fill(left + width * i / COLORS.length, y + 6, left + width * (i + 1) / COLORS.length, y + 26, color);
                }
            }
            case BLOCK -> {
                int a = left + width / 2 - 18, b = y + 6;
                g.fill(a, b, a + 36, b + 36, 0xFF755544);
                g.fill(a, b, a + 36, b + 10, 0xFF759956);
                g.fill(a + 5, b + 10, a + 11, b + 16, 0xFF759956);
                g.fill(a + 20, b + 22, a + 29, b + 28, 0xFF553C30);
                boolean rainbow = cfg.blockOverlayMode == AuroraConfig.BlockOverlayMode.RAINBOW;
                int hue = java.awt.Color.HSBtoRGB(cfg.reducedMotion ? .4f
                        : (System.nanoTime() / 1_000_000L % 60000) * cfg.blockOverlayRainbowSpeed / 6000f, .8f, 1f);
                if (cfg.blockOverlayFillEnabled) {
                    int fill = cfg.blockOverlayFillColor;
                    g.fill(a, b, a + 36, b + 36, rainbow ? (fill & 0xFF000000) | (hue & 0xFFFFFF) : fill);
                }
                if (cfg.blockOverlayOutlineEnabled) {
                    int stroke = rainbow ? hue : cfg.blockOverlayOutlineColor;
                    int d = Math.max(1, (int) Math.round(cfg.blockOverlayLineWidth));
                    g.fill(a, b, a + 36, b + d, stroke);
                    g.fill(a, b + 36 - d, a + 36, b + 36, stroke);
                    g.fill(a, b + d, a + d, b + 36 - d, stroke);
                    g.fill(a + 36 - d, b + d, a + 36, b + 36 - d, stroke);
                }
            }
            case OPPONENT -> caption(g, cfg.streamerHideOtherNames
                    ? cfg.streamerOpponentLabel + (cfg.streamerOpponentNumbered ? " 1" : "") : "Alex",
                    left, y, width, cfg.streamerHideOtherNames && cfg.streamerOpponentColorEnabled
                            ? cfg.streamerOpponentColor : ink);
            case CHAT -> {
                if (cfg.chatHeadsEnabled) {
                    g.fill(left, y + 9, left + 14, y + 23, 0xFFCE9974);
                    g.fill(left, y + 9, left + 14, y + 13, 0xFF624439);
                    g.fill(left + 2, y + 16, left + 5, y + 18, 0xFF483852);
                    g.fill(left + 9, y + 16, left + 12, y + 18, 0xFF483852);
                    left += 20;
                    width -= 20;
                }
                String stamp = !cfg.chatTimestampsEnabled ? "" : switch (cfg.chatTimestampFormat) {
                    case HH_MM -> "[16:28] ";
                    case HH_MM_SS -> "[16:28:03] ";
                    case H_MM_A -> "[4:28 PM] ";
                };
                caption(g, stamp + "<Alex> Hello!" + (cfg.chatCompactDuplicates ? " ×2" : ""), left, y, width, ink);
            }
        }
    }
}
