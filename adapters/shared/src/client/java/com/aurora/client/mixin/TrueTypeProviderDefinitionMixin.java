package com.aurora.client.mixin;

import com.aurora.client.ui.util.AuroraFontQuality;
import com.aurora.client.ui.util.VariableFontAxis;
import com.mojang.blaze3d.font.GlyphProvider;
import net.minecraft.client.gui.font.providers.TrueTypeGlyphProviderDefinition;
import net.minecraft.resources.Identifier;
import org.lwjgl.util.freetype.FT_Face;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Font quality (2026-11-12) and variable-font weight instancing:
 * <ul>
 *   <li>Aurora's TrueType fonts are rasterized at the screen's real pixel size
 *       (oversample = GUI scale) so FreeType's anti-aliasing reaches the screen untouched.</li>
 *   <li>Variable font families ship one upright + one italic TTF; virtual per-weight
 *       paths redirect to the variable TTF and configure FreeType's {@code wght} axis.</li>
 * </ul>
 */
@Mixin(TrueTypeGlyphProviderDefinition.class)
public abstract class TrueTypeProviderDefinitionMixin {

    @ModifyArg(method = "load",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/packs/resources/ResourceManager;open(Lnet/minecraft/resources/Identifier;)Ljava/io/InputStream;"),
            index = 0)
    private Identifier aurora$resolveVariableFontResource(Identifier path) {
        return VariableFontAxis.resolveResource(path);
    }

    @ModifyArg(method = "load",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/font/TrueTypeGlyphProvider;<init>(Ljava/nio/ByteBuffer;Lorg/lwjgl/util/freetype/FT_Face;FFFFLjava/lang/String;)V"),
            index = 1)
    private FT_Face aurora$applyVariableFontWeight(FT_Face face) {
        TrueTypeGlyphProviderDefinition self = (TrueTypeGlyphProviderDefinition) (Object) this;
        int weight = VariableFontAxis.weightFor(self.location());
        if (weight > 0) VariableFontAxis.applyWeight(face, weight);
        return face;
    }

    @ModifyArg(method = "load",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/font/TrueTypeGlyphProvider;<init>(Ljava/nio/ByteBuffer;Lorg/lwjgl/util/freetype/FT_Face;FFFFLjava/lang/String;)V"),
            index = 3)
    private float aurora$screenPixelOversample(float oversample) {
        TrueTypeGlyphProviderDefinition self = (TrueTypeGlyphProviderDefinition) (Object) this;
        return "aurora".equals(self.location().getNamespace()) ? AuroraFontQuality.oversample() : oversample;
    }

    @Inject(method = "load", at = @At("RETURN"))
    private void aurora$remember(net.minecraft.server.packs.resources.ResourceManager resources,
                                 CallbackInfoReturnable<GlyphProvider> cir) {
        TrueTypeGlyphProviderDefinition self = (TrueTypeGlyphProviderDefinition) (Object) this;
        if ("aurora".equals(self.location().getNamespace()) && cir.getReturnValue() != null) {
            AuroraFontQuality.register(cir.getReturnValue(), self);
        }
    }
}
