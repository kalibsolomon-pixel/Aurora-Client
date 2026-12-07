package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hit Color's flash length. Vanilla flags the hurt flash while
 * {@code hurtTime > 0}, and {@code hurtTime} counts down from
 * {@code hurtDuration} (10 ticks); this shortens the flash to the first
 * {@code hitColorFlashTicks} of those. The death flash is left alone. The
 * body and the armor/trim hooks all read {@code hasRedOverlay}, so they stay
 * in step.
 *
 * <p>Gated by {@code hitColorEnabled}; at the default length of 10 ticks it
 * changes nothing.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class HitColorFlashLengthMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V",
            at = @At("TAIL"))
    private void aurora$flashLength(LivingEntity entity, LivingEntityRenderState state,
                                    float partialTick, CallbackInfo ci) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.hitColorEnabled || !state.hasRedOverlay || entity.deathTime > 0) return;
        int ticks = Math.clamp(cfg.hitColorFlashTicks, 1, 10);
        if (entity.hurtTime <= entity.hurtDuration - ticks) state.hasRedOverlay = false;
    }
}
