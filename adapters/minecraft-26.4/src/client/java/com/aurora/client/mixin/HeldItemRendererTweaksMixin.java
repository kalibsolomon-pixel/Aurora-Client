package com.aurora.client.mixin;

import com.aurora.client.feature.impl.HeldItemTweaks;
import com.aurora.client.feature.impl.ShieldStatusFeature;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** First-person held-item tweaks (26.4): delegates transform math to {@link HeldItemTweaks}. */
@Mixin(FirstPersonHandsAndItemsRenderer.class)
public abstract class HeldItemRendererTweaksMixin {

    @Inject(method = "submitArmWithItem(Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/level/FirstPersonHandsAndItemsRenderState;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            at = @At("HEAD"))
    private void aurora$pushShieldHolder(PlayerRenderState playerState, FirstPersonHandsAndItemsRenderState handState,
                                         float tickDelta, float pitch, InteractionHand hand,
                                         float swingProgress, ItemStack stack,
                                         float equipProgress, PoseStack matrices,
                                         SubmitNodeCollector vertices,
                                         int light, CallbackInfo ci) {
        if (playerState.avatarRenderState != null) ShieldStatusFeature.pushHolder(playerState.avatarRenderState.id, stack);
    }

    @Inject(method = "submitArmWithItem(Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/level/FirstPersonHandsAndItemsRenderState;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            at = @At("RETURN"))
    private void aurora$popShieldHolder(PlayerRenderState playerState, FirstPersonHandsAndItemsRenderState handState,
                                        float tickDelta, float pitch, InteractionHand hand,
                                        float swingProgress, ItemStack stack,
                                        float equipProgress, PoseStack matrices,
                                        SubmitNodeCollector vertices,
                                        int light, CallbackInfo ci) {
        ShieldStatusFeature.popHolder();
    }

    @Inject(method = "submitArmWithItem(Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/level/FirstPersonHandsAndItemsRenderState;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V",
                    shift = At.Shift.BEFORE))
    private void aurora$applyTweaks(PlayerRenderState playerState, FirstPersonHandsAndItemsRenderState handState,
                                    float tickDelta, float pitch, InteractionHand hand,
                                    float swingProgress, ItemStack stack,
                                    float equipProgress, PoseStack matrices,
                                    SubmitNodeCollector vertices,
                                    int light, CallbackInfo ci) {
        AvatarRenderState player = playerState.avatarRenderState;
        if (player == null) return;
        boolean blocking = player.isUsingItem && player.useItemHand == hand;
        HeldItemTweaks.apply(matrices, hand, swingProgress, stack, player.mainArm, blocking);
    }
}
