package com.aurora.client.media;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** One bounded row of bands. Release speed is independent of the render rate. */
public final class SpectrumBars {
    private final float[] heights = new float[AudioSpectrum.BANDS];
    private long last;
    public void draw(GuiGraphicsExtractor g, int x, int y, int width, int height, int color) {
        long now = System.nanoTime();
        long levels = MediaPlayback.levels(now);
        boolean reduced = AuroraConfig.get().reducedMotion;
        float decay = Math.clamp((now - last) / 220_000_000f, 0, 1);
        last = now;
        for (int i = 0; i < heights.length; i++) {
            float target = ((levels >>> (4 * i)) & 15) / 15f;
            heights[i] = reduced ? target : Math.max(target, heights[i] - decay);
            int left = x + i * width / heights.length;
            int right = x + (i + 1) * width / heights.length - 1;
            int h = Math.round(heights[i] * height);
            if (right > left) g.fill(left, y + height - Math.max(1, h), right, y + height,
                    h > 0 ? color : (color & 0x00ffffff) | 0x48000000);
        }
    }
}
