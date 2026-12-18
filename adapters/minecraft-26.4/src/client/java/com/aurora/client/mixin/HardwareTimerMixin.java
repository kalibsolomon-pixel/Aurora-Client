package com.aurora.client.mixin;

import com.aurora.client.diagnostics.HardwareMonitor;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Reuse the native F3 frame timer while the player requests GPU measurements. */
@Mixin(Minecraft.class)
public abstract class HardwareTimerMixin {
    @ModifyExpressionValue(method = "renderFrame", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/debug/DebugScreenEntryList;isCurrentlyEnabled(Lnet/minecraft/resources/ResourceKey;)Z"))
    private boolean aurora$timeGpu(boolean original) {
        return original || HardwareMonitor.requestGpu();
    }
}
