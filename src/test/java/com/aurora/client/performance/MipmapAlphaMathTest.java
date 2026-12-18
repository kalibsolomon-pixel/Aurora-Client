package com.aurora.client.performance;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.MipmapGenerator;
import net.minecraft.util.ARGB;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MipmapAlphaMathTest {
    @Test void coverageMatchesTheSelectedMinecraftVersion() throws Exception {
        var vanilla = MipmapGenerator.class.getDeclaredMethod(
                "alphaTestCoverage", NativeImage.class, float.class, float.class);
        vanilla.setAccessible(true);
        var random = new Random(0xA0B1C2D3L);
        for (int w : new int[]{1, 2, 7, 16, 64}) {
            int h = w == 7 ? 13 : w;
            try (var image = new NativeImage(w, h, false)) {
                for (int kind = 0; kind < 4; kind++) {
                    for (int y = 0; y < h; y++) {
                        for (int x = 0; x < w; x++) {
                            int alpha = switch (kind) {
                                case 0 -> random.nextInt(256);
                                case 1 -> (x + y) % 7 == 0 ? 0 : 255;
                                case 2 -> 26;
                                default -> 255;
                            };
                            image.setPixel(x, y, alpha << 24);
                        }
                    }
                    for (float cutoff : new float[]{0.3f, 0.5f}) {
                        for (float scale : new float[]{0f, 0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 2.5f, 3.25f, 4f}) {
                            float expected = (float) vanilla.invoke(null, image, cutoff, scale);
                            float actual = MipmapAlphaMath.alphaTestCoverage(w, h, cutoff, scale,
                                    (x, y) -> ARGB.alphaFloat(image.getPixel(x, y)));
                            assertEquals(Float.floatToIntBits(expected), Float.floatToIntBits(actual),
                                    w + "x" + h + " cutoff=" + cutoff + " scale=" + scale);
                        }
                    }
                }
            }
        }
    }
}
