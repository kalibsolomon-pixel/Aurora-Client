package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryCamera;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Memory's camera path sets the field of view its keyframes ask for.
 * Harmless alone: it acts only while a clip is flying a camera path.
 */
@Mixin(net.minecraft.client.renderer.GameRenderer.class)
public abstract class MemoryFovMixin {
    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void aurora$memory$fov(Camera camera, float partialTick, boolean useFov, CallbackInfoReturnable<Float> cir) {
        float fov = MemoryCamera.fov(partialTick);
        if (useFov && fov > 0) cir.setReturnValue(fov);
    }
}
