package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryVisuals;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Memory's viewer can hide nametags in a clip.
 * Harmless alone: it acts only while a clip plays with nametags hidden.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class MemoryNametagMixin {
    @Inject(method = "shouldShowName(Lnet/minecraft/world/entity/LivingEntity;D)Z", at = @At("RETURN"), cancellable = true)
    private void aurora$memory$nametag(LivingEntity entity, double distance, CallbackInfoReturnable<Boolean> cir) {
        if (MemoryVisuals.hideNametags()) cir.setReturnValue(false);
    }
}
