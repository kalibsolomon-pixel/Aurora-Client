package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.AuroraHealthSnapshots;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * <b>Health capture</b> on the bridge {@code extractRenderState(T, S, float)}
 * that all {@code LivingEntityRenderer} subclasses share via inheritance:
 * records health data off the live entity so {@link PlayerHealthLabelMixin}
 * can draw the numeric indicator on any living entity. The post-1.21.5
 * render path only receives a render-state snapshot (no entity reference),
 * so we stash what we need here, keyed by render-state identity.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererExtractMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V",
            at = @At("TAIL"),
            require = 0)
    private void aurora$captureHealth(LivingEntity entity,
                                       LivingEntityRenderState state,
                                       float partialTick,
                                       CallbackInfo ci) {
        if (entity == null || state == null) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.playerHealthIndicators) {
            AuroraHealthSnapshots.clear(state);
            return;
        }
        // No snapshot means no label (PlayerHealthLabelMixin). Players are
        // excluded unless asked for.
        if (entity instanceof Player && !cfg.playerHealthShowPlayers) {
            AuroraHealthSnapshots.clear(state);
            return;
        }
        AuroraHealthSnapshots.capture(state,
                entity.getHealth(),
                entity.getMaxHealth(),
                entity.getAbsorptionAmount(),
                entity.getUUID(),
                entity.hurtTime > 0,
                entity.isFullyFrozen());
    }
}
