package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryLayer;
import com.aurora.client.memory.MemoryVisuals;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory's viewer can leave particles out of a clip. They still tick, so they are in place
 * when shown again.
 * Harmless alone: it acts only while a clip plays with that part of the picture switched off.
 */
@Mixin(ParticleEngine.class)
public abstract class MemoryParticlesMixin {
    @Inject(method = "extract", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$particles(CallbackInfo ci) {
        if (MemoryVisuals.hides(MemoryLayer.PARTICLES)) ci.cancel();
    }
}
