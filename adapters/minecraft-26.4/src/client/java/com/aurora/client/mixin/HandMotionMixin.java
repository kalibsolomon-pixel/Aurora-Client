package com.aurora.client.mixin;

import com.aurora.client.adapter.PoseStackSink;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.HandPoses;
import com.aurora.client.util.ItemUsePose;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Animations, first-person poses (26.4): Hand Sway, item use,
 * Classic Block Pose and Block-Hit Swing. Display only: the item, its use
 * timing and every gameplay decision stay vanilla's.
 */
@Mixin(FirstPersonHandsAndItemsRenderer.class)
public abstract class HandMotionMixin {

    @Shadow
    private void swingArmWithItem(float animation, PoseStack poseStack, int invert, HumanoidArm arm) {}

    /** The two view-lag rotations that open {@code submitHandsWithItems}. */
    @ModifyArg(method = "submitHandsWithItems", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;rotateDegrees(Lcom/mojang/math/Axis;F)V"), index = 1)
    private float aurora$handSway(float degrees) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.smoothAnimationsEnabled) return degrees;
        return degrees * (float) Math.max(0.0, Math.min(1.0, cfg.animHandSway));
    }

    @ModifyExpressionValue(method = "submitArmWithItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;getUseAnimation()Lnet/minecraft/world/item/ItemUseAnimation;"))
    private ItemUseAnimation aurora$itemUse(ItemUseAnimation use, @Local HumanoidArm arm,
            @Local(argsOnly = true) PoseStack matrices, @Local(argsOnly = true) ItemStack stack,
            @Local(argsOnly = true, ordinal = 0) float partialTicks,
            @Local(argsOnly = true) FirstPersonHandsAndItemsRenderState hands,
            @Local(argsOnly = true) InteractionHand hand) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!ItemUsePose.customFirstPerson(cfg, use)) return use;
        int duration = hand == InteractionHand.MAIN_HAND ? hands.mainHandUseDuration : hands.offHandUseDuration;
        return ItemUsePose.firstPerson(cfg, use, stack, matrices, arm,
                hands.useItemRemainingTicks - partialTicks + 1, duration);
    }

    /**
     * The blocking branch skips its pose for shields. Here a non-shield item can
     * first keep a running swing (Block-Hit Swing) and then take the classic
     * pose in place of vanilla's (reported as a shield so vanilla's is skipped).
     */
    @ModifyExpressionValue(method = "submitArmWithItem", at = @At(value = "CONSTANT",
            args = "classValue=net/minecraft/world/item/ShieldItem"))
    private boolean aurora$blockPose(boolean isShield, @Local(argsOnly = true) PoseStack poseStack,
                                     @Local(argsOnly = true, ordinal = 2) float attack, @Local HumanoidArm arm) {
        if (isShield) return true;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.smoothAnimationsEnabled) return false;
        int invert = arm == HumanoidArm.RIGHT ? 1 : -1;
        if (cfg.animBlockHitSwing && attack > 0.0F) {
            swingArmWithItem(com.aurora.client.util.AnimationCurves.applySwing(attack), poseStack, invert, arm);
        }
        if (cfg.animBlockStyle != AuroraConfig.BlockStyle.CLASSIC) return false;
        HandPoses.classicBlock(PoseStackSink.on(poseStack), invert);
        return true;
    }
}
