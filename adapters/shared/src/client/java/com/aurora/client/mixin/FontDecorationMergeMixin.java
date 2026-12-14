package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.DecorationRun;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.EffectGlyph;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Merge Text Decorations (ADR 0009): vanilla draws an underline or
 * strikethrough as one quad per character. Consecutive characters whose
 * line continues exactly (same height, colors and shadow, the next one
 * starting where the last ended) are drawn as one quad. The merged run is
 * emitted before the text's bounds are read or its quads visited, so both
 * see the same geometry vanilla would produce.
 */
@Mixin(targets = "net.minecraft.client.gui.Font$PreparedTextBuilder")
public abstract class FontDecorationMergeMixin {
    @Shadow private void addEffect(TextRenderable effect) { throw new AssertionError(); }

    // Ordinary HUD labels never request either effect. Create each run only
    // when its first decorated glyph is accepted, then reuse it for this builder.
    @Unique private @Nullable DecorationRun aurora$strikeRun;
    @Unique private @Nullable DecorationRun aurora$underlineRun;

    @WrapOperation(method = "accept(ILnet/minecraft/network/chat/Style;Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;)Z",
            at = @At(value = "INVOKE", ordinal = 0,
                    target = "Lnet/minecraft/client/gui/font/glyphs/EffectGlyph;createEffect(FFFFFIIF)Lnet/minecraft/client/gui/font/TextRenderable;"))
    private @Nullable TextRenderable aurora$strikethrough(EffectGlyph glyph, float x0, float y0, float x1, float y1, float depth,
                                                          int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original) {
        return aurora$extend(false, glyph, x0, y0, x1, y1, depth, color, shadowColor, shadowOffset, original);
    }

    @WrapOperation(method = "accept(ILnet/minecraft/network/chat/Style;Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;)Z",
            at = @At(value = "INVOKE", ordinal = 1,
                    target = "Lnet/minecraft/client/gui/font/glyphs/EffectGlyph;createEffect(FFFFFIIF)Lnet/minecraft/client/gui/font/TextRenderable;"))
    private @Nullable TextRenderable aurora$underline(EffectGlyph glyph, float x0, float y0, float x1, float y1, float depth,
                                                      int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original) {
        return aurora$extend(true, glyph, x0, y0, x1, y1, depth, color, shadowColor, shadowOffset, original);
    }

    /** A null effect means "merged into the pending run". */
    @Inject(method = "addEffect", at = @At("HEAD"), cancellable = true)
    private void aurora$skipMerged(@Nullable TextRenderable effect, CallbackInfo ci) {
        if (effect == null) ci.cancel();
    }

    @Unique
    private @Nullable TextRenderable aurora$extend(boolean underline, EffectGlyph glyph, float x0, float y0, float x1, float y1, float depth,
                                                   int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original) {
        if (!AuroraConfig.get().perfMergeTextDecorations) {
            aurora$flush();
            return original.call(glyph, x0, y0, x1, y1, depth, color, shadowColor, shadowOffset);
        }
        DecorationRun run = underline ? aurora$underlineRun : aurora$strikeRun;
        if (run == null) {
            run = new DecorationRun();
            if (underline) aurora$underlineRun = run;
            else aurora$strikeRun = run;
        }
        if (run.continuesWith(glyph, x0, y0, y1, depth, color, shadowColor, shadowOffset)) {
            run.x1 = x1;
            return null;
        }
        if (run.active) addEffect(run.create());
        run.start(glyph, x0, y0, x1, y1, depth, color, shadowColor, shadowOffset);
        return null;
    }

    @Unique
    private void aurora$flush() {
        // Keep the same order as accept when both decorations are present.
        if (aurora$strikeRun != null && aurora$strikeRun.active) addEffect(aurora$strikeRun.create());
        if (aurora$underlineRun != null && aurora$underlineRun.active) addEffect(aurora$underlineRun.create());
    }

    @Inject(method = "visit", at = @At("HEAD"))
    private void aurora$flushBeforeVisit(CallbackInfo ci) {
        aurora$flush();
    }

    @Inject(method = "bounds", at = @At("HEAD"))
    private void aurora$flushBeforeBounds(CallbackInfoReturnable<?> cir) {
        aurora$flush();
    }

    /** 26.2 and later drop the effects of outline text; 26.1 has no such method, hence optional. */
    @Inject(method = "discardEffects", at = @At("HEAD"), require = 0)
    private void aurora$discardRuns(CallbackInfo ci) {
        if (aurora$strikeRun != null) aurora$strikeRun.active = false;
        if (aurora$underlineRun != null) aurora$underlineRun.active = false;
    }
}
