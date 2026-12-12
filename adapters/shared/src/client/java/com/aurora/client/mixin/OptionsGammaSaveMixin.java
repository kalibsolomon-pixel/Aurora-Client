package com.aurora.client.mixin;

import com.aurora.client.feature.impl.FullBrightFeature;
import com.aurora.client.health.MixinHealth;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While Full Bright holds gamma above vanilla's 1.0 cap, {@code options.txt} is written with the
 * player's own brightness instead. Vanilla's codec rejects the forced value ("Error saving option
 * Brightness: Value 15.0 outside of range"), which logged an error on every save and left the
 * player's real brightness unsaved. The forced value is back in place before {@code save} returns.
 */
@Mixin(Options.class)
public abstract class OptionsGammaSaveMixin {
    @Unique private Double aurora$forcedGamma;

    @Inject(method = "save", at = @At("HEAD"))
    private void aurora$saveOwnGamma(CallbackInfo ci) {
        aurora$forcedGamma = null;
        // A config change can precede the next tick. Only an outstanding Full Bright
        // override needs to be undone for the save, even when disable is already pending.
        if (MixinHealth.failed("SimpleOptionMixin")) return;
        OptionInstance<Double> gamma = ((Options) (Object) this).gamma();
        double current = gamma.get();
        Double own = FullBrightFeature.ownGamma(current);
        if (own == null || own == current || !((Object) gamma instanceof SimpleOptionMixin<?> accessor)) return;
        aurora$forcedGamma = current;
        aurora$write(accessor, own);
    }

    @Inject(method = "save", at = @At("RETURN"))
    private void aurora$restoreForcedGamma(CallbackInfo ci) {
        if (aurora$forcedGamma == null) return;
        OptionInstance<Double> gamma = ((Options) (Object) this).gamma();
        if ((Object) gamma instanceof SimpleOptionMixin<?> accessor) aurora$write(accessor, aurora$forcedGamma);
        aurora$forcedGamma = null;
    }

    @Unique
    @SuppressWarnings("unchecked")
    private static void aurora$write(SimpleOptionMixin<?> accessor, double value) {
        ((SimpleOptionMixin<Double>) accessor).aurora$forceSetValue(value);
    }
}
