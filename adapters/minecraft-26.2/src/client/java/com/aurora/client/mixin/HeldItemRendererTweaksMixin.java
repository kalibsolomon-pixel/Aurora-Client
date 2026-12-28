package com.aurora.client.mixin;

import com.aurora.client.feature.impl.HeldItemTweaks;
import com.aurora.client.feature.impl.ShieldStatusFeature;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** First-person held-item tweaks (26.2): delegates transform math to {@link HeldItemTweaks}. */
@Mixin(ItemInHandRenderer.class)
public abstract class HeldItemRendererTweaksMixin {

    @Inject(method = "submitArmWithItem(Lnet/minecraft/client/player/AbstractClientPlayer;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            at = @At("HEAD"))
    private void aurora$pushShieldHolder(AbstractClientPlayer player,
                                         float tickDelta, float pitch, InteractionHand hand,
                                         float swingProgress, ItemStack stack,
                                         float equipProgress, PoseStack matrices,
                                         SubmitNodeCollector vertices,
                                         int light, CallbackInfo ci) {
        if (player != null) ShieldStatusFeature.pushHolder(player.getId(), stack);
    }

    @Inject(method = "submitArmWithItem(Lnet/minecraft/client/player/AbstractClientPlayer;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            at = @At("RETURN"))
    private void aurora$popShieldHolder(AbstractClientPlayer player,
                                        float tickDelta, float pitch, InteractionHand hand,
                                        float swingProgress, ItemStack stack,
                                        float equipProgress, PoseStack matrices,
                                        SubmitNodeCollector vertices,
                                        int light, CallbackInfo ci) {
        ShieldStatusFeature.popHolder();
    }

    @Inject(method = "submitArmWithItem(Lnet/minecraft/client/player/AbstractClientPlayer;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
                    shift = At.Shift.BEFORE))
    private void aurora$applyTweaks(AbstractClientPlayer player,
                                    float tickDelta, float pitch, InteractionHand hand,
                                    float swingProgress, ItemStack stack,
                                    float equipProgress, PoseStack matrices,
                                    SubmitNodeCollector vertices,
                                    int light, CallbackInfo ci) {
        boolean blocking = player != null && player.isUsingItem() && player.getUsedItemHand() == hand;
        HeldItemTweaks.apply(matrices, hand, swingProgress, stack,
                player != null ? player.getMainArm() : null, blocking);
    }
}
