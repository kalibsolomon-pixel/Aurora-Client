package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.feature.impl.ZoomFeature;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While zoom is held, intercepts MouseHandler scroll: adjusts zoom level instead
 * of letting the scroll fall through to vanilla (which would cycle hotbar
 * slots). Scroll events are forwarded to {@link ZoomFeature#onScroll}.
 */
@Mixin(MouseHandler.class)
public abstract class MouseMixin {

    @ModifyExpressionValue(method = "turnPlayer",
            slice = @Slice(from = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/Options;sensitivity()Lnet/minecraft/client/OptionInstance;")),
            at = @At(value = "INVOKE", target = "Ljava/lang/Double;doubleValue()D", ordinal = 0))
    private double aurora$zoomSensitivity(double sensitivity) {
        return ZoomFeature.mouseSensitivity(sensitivity);
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void aurora$interceptScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (ZoomFeature.isActive() && NativeUi.screen(Minecraft.getInstance()) == null) {
            ZoomFeature.onScroll(vertical);
            ci.cancel();
        }
    }
}
