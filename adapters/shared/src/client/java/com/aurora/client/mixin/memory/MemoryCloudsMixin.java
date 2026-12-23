package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryLayer;
import com.aurora.client.memory.MemoryVisuals;
import net.minecraft.client.renderer.CloudRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory's viewer leaves the clouds out of a clip with the sky.
 * Harmless alone: it acts only while a clip plays with that part of the picture switched off.
 */
@Mixin(CloudRenderer.class)
public abstract class MemoryCloudsMixin {
    @Inject(method = {"render", "renderOit"}, at = @At("HEAD"), cancellable = true)
    private void aurora$memory$clouds(CallbackInfo ci) {
        if (MemoryVisuals.hides(MemoryLayer.SKY)) ci.cancel();
    }
}
