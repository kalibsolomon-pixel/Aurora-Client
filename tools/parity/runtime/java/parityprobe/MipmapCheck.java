package parityprobe;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.MipmapGenerator;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.resources.Identifier;

import java.util.Arrays;

/** Compare final pixels with the actual mixin installed, including the bias rounding boundary. */
final class MipmapCheck {
    static void run(AuroraConfig config) {
        if (!MixinHealth.applied("MipmapGeneratorFastMixin")) throw new AssertionError("Mipmap hook inactive");
        boolean saved = config.perfFastMipmaps;
        try {
            for (var strategy : new MipmapStrategy[]{MipmapStrategy.CUTOUT, MipmapStrategy.STRICT_CUTOUT,
                    MipmapStrategy.DARK_CUTOUT}) {
                for (float bias : new float[]{0f, 0.375f, 0.175f, -0.025f}) {
                    for (boolean uniform : new boolean[]{true, false}) {
                        config.perfFastMipmaps = false;
                        int[][] reference = generate(strategy, bias, uniform);
                        config.perfFastMipmaps = true;
                        if (!Arrays.deepEquals(reference, generate(strategy, bias, uniform))) {
                            throw new AssertionError(strategy + " bias=" + bias + " uniform=" + uniform);
                        }
                    }
                }
            }
        } finally {
            config.perfFastMipmaps = saved;
        }
    }

    private static int[][] generate(MipmapStrategy strategy, float bias, boolean uniform) {
        var source = new NativeImage(16, 16, false);
        NativeImage[] levels = {source};
        try {
            var random = new java.util.Random(421);
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    source.setPixel(x, y, uniform ? 0x1aff9911 : random.nextInt());
                }
            }
            levels = MipmapGenerator.generateMipLevels(Identifier.parse("minecraft:item/apple"), levels,
                    4, strategy, bias, source.computeTransparency());
            return Arrays.stream(levels).map(NativeImage::getPixelsABGR).toArray(int[][]::new);
        } finally {
            for (var level : levels) level.close();
        }
    }
}
