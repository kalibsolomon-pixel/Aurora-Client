package com.aurora.client.mixin;

import com.aurora.client.resourcepack.PackRecovery;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Also observes visible reloads and RRLS. Vanilla always owns the initial recovery. */
@Mixin(Minecraft.class)
public abstract class PackRecoveryMixin {
    @Inject(method = "clearResourcePacksOnError", at = @At("HEAD"))
    private void aurora$failed(CallbackInfo ci) {
        PackRecovery.failed();
    }

    @Inject(method = "onResourceLoadFinished", at = @At("TAIL"))
    private void aurora$finished(CallbackInfo ci) {
        PackRecovery.loaded((Minecraft) (Object) this);
    }
}
