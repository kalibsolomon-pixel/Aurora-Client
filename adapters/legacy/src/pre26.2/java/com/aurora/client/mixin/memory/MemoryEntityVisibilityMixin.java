package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryVisuals;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Memory's viewer can hide entities in a clip: one picked target, every other
 * player, and its own camera marker. Version-specific because {@code
 * shouldRender} has no partial tick before 26.3.
 * Harmless alone: it acts only while a clip plays.
 */
@Mixin(EntityRenderer.class)
public abstract class MemoryEntityVisibilityMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$hidden(Entity entity, Frustum frustum, double x, double y, double z, CallbackInfoReturnable<Boolean> cir) {
        if (MemoryVisuals.hidden(entity)) cir.setReturnValue(false);
    }
}
