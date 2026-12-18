package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.ui.util.DeferredFontSet;
import com.aurora.client.ui.util.AuroraFontQuality;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.font.GlyphProvider;
import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.gui.font.FontOption;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Set;

/** Avoids scanning every fallback codepoint for every unused Aurora face. */
@Mixin(FontManager.class)
public abstract class FontManagerDeferredMixin {
    // Vanilla resolves the entire reference graph first. Its finalizer prepends a fallback and
    // then pre-warms every supported codepoint, including the same Unifont table for each face.
    // Leave selection and glyph lookup to FontSet so other packs can still reference our fonts.
    @Inject(method = "finalizeProviderLoading", at = @At("HEAD"), cancellable = true)
    private void aurora$skipGlyphWarmup(List<GlyphProvider.Conditional> providers,
            GlyphProvider.Conditional fallback, CallbackInfo ci) {
        if (!AuroraConfig.get().perfDeferAuroraFonts) return;
        for (var entry : providers) {
            if (AuroraFontQuality.definition(entry.provider()) != null) {
                providers.addFirst(fallback);
                ci.cancel();
                return;
            }
        }
    }

    @WrapOperation(method = "createFontSet", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/font/FontSet;reload(Ljava/util/List;Ljava/util/Set;)V"))
    private void aurora$prepareOnUse(FontSet font, List<GlyphProvider.Conditional> providers,
            Set<FontOption> options, Operation<Void> original, @Local(argsOnly = true) Identifier id) {
        if (AuroraConfig.get().perfDeferAuroraFonts && "aurora".equals(id.getNamespace())
                && font instanceof DeferredFontSet deferred) {
            deferred.aurora$defer(providers, options);
        } else original.call(font, providers, options);
    }
}
