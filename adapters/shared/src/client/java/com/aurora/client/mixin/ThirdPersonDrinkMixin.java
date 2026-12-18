package com.aurora.client.mixin;

import com.aurora.client.adapter.PoseStackSink;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.PlayerPose;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tip the drink at the wrist inside vanilla's per-hand push/pop pair. */
@Mixin(ItemInHandLayer.class)
public abstract class ThirdPersonDrinkMixin {
    @Inject(method = "submitArmWithItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
    private void aurora$tipDrink(ArmedEntityRenderState state, ItemStackRenderState item, ItemStack stack,
            HumanoidArm side, PoseStack matrices, SubmitNodeCollector collector, int light, CallbackInfo ci) {
        if (!(state instanceof AvatarRenderState player) || !player.isUsingItem || player.isSpectator
                || player.deathTime > 0 || player.isFallFlying || player.isAutoSpinAttack
                || player.pose == Pose.SLEEPING || player.pose == Pose.SWIMMING) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.smoothAnimationsEnabled || !cfg.animConsumePose || stack.getUseAnimation() != ItemUseAnimation.DRINK) return;
        float ticks = player.ticksUsingItem(side);
        if (ticks <= 0) return;
        float lift = PlayerPose.ease(ticks / 5f);
        PoseStackSink wrist = PoseStackSink.on(matrices);
        wrist.translate(0, 0.105f * lift, -0.095f * lift);
        wrist.rotateX(77f * lift);
        wrist.rotateY((side == HumanoidArm.LEFT ? -50f : 50f) * lift);
    }
}
