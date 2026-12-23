package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryLayer;
import com.aurora.client.memory.MemoryVisuals;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory's viewer can leave chests, signs and other block entities out of a clip with the
 * blocks, and the sky.
 * Harmless alone: it acts only while a clip plays with that part of the picture switched off.
 */
@Mixin(LevelRenderer.class)
public abstract class MemorySceneMixin {
    @Inject(method = "submitBlockEntities", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$blockEntities(CallbackInfo ci) {
        if (MemoryVisuals.hides(MemoryLayer.BLOCKS)) ci.cancel();
    }

    @Inject(method = "addSkyPass", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$sky(CallbackInfo ci) {
        if (MemoryVisuals.hides(MemoryLayer.SKY)) ci.cancel();
    }
}
