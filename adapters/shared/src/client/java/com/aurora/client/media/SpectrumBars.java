package com.aurora.client.media;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** One bounded row of bands. Release speed is independent of the render rate. */
public final class SpectrumBars {
    private final MediaMotion.Band[] bands = new MediaMotion.Band[AudioSpectrum.BANDS];

    public SpectrumBars() {
        java.util.Arrays.setAll(bands, i -> new MediaMotion.Band());
    }

    public void draw(GuiGraphicsExtractor g, int x, int y, int width, int height, int color) {
        if (width < bands.length || height <= 0) return;
        long now = System.nanoTime();
        long levels = MediaPlayback.current().playing() ? MediaPlayback.levels(now) : 0L;
        boolean reduced = AuroraConfig.get().reducedMotion;
        int gap = width >= 2 * bands.length ? 1 : 0;
        int bar = (width + gap) / bands.length - gap;
        int left = x + (width - (bar + gap) * bands.length + gap) / 2;
        for (int i = 0; i < bands.length; i++, left += bar + gap) {
            float level = bands[i].level((int) (levels >>> (4 * i)) & 15, now, reduced);
            int h = Math.max(1, Math.round(level * height));
            int alpha = Math.round((color >>> 24) * (.28f + .72f * Math.min(1f, level * 2f)));
            g.fill(left, y + height - h, left + bar, y + height, color & 0xffffff | alpha << 24);
        }
    }
}
