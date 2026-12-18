package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.performance.MipmapAlphaMath;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.MipmapGenerator;
import net.minecraft.util.ARGB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Leave blending, bias arithmetic and pixel writes to Minecraft. Only the coverage scan changes. */
@Mixin(MipmapGenerator.class)
public abstract class MipmapGeneratorFastMixin {
    @Inject(method = "alphaTestCoverage", at = @At("HEAD"), cancellable = true)
    private static void aurora$coverage(NativeImage image, float cutoff, float scale,
            CallbackInfoReturnable<Float> cir) {
        if (!AuroraConfig.get().perfFastMipmaps) return;
        int width = image.getWidth();
        int height = image.getHeight();
        cir.setReturnValue(MipmapAlphaMath.alphaTestCoverage(width, height, cutoff, scale,
                (x, y) -> ARGB.alphaFloat(image.getPixel(x, y))));
    }
}
