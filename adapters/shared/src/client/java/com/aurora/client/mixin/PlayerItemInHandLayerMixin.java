package com.aurora.client.mixin;

import com.aurora.client.feature.impl.ShieldStatusFeature;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.PlayerItemInHandLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Carries the actual held stack and player id into third-person shield submissions. */
@Mixin(PlayerItemInHandLayer.class)
public abstract class PlayerItemInHandLayerMixin {

    @Inject(method = "submitArmWithItem(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lnet/minecraft/client/renderer/item/ItemStackRenderState;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/HumanoidArm;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            at = @At("HEAD"))
    private void aurora$pushShieldHolder(AvatarRenderState state,
                                         ItemStackRenderState itemState,
                                         ItemStack stack, HumanoidArm arm,
                                         PoseStack matrices,
                                         SubmitNodeCollector vertices,
                                         int light, CallbackInfo ci) {
        if (state != null) ShieldStatusFeature.pushHolder(state.id, stack);
    }

    @Inject(method = "submitArmWithItem(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lnet/minecraft/client/renderer/item/ItemStackRenderState;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/HumanoidArm;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            at = @At("RETURN"))
    private void aurora$popShieldHolder(AvatarRenderState state,
                                        ItemStackRenderState itemState,
                                        ItemStack stack, HumanoidArm arm,
                                        PoseStack matrices,
                                        SubmitNodeCollector vertices,
                                        int light, CallbackInfo ci) {
        ShieldStatusFeature.popHolder();
    }
}
