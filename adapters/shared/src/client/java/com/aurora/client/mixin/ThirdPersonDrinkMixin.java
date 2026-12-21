package com.aurora.client.mixin;

import com.aurora.client.adapter.PoseStackSink;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.ItemUsePose;
import com.aurora.client.util.PlayerMotion;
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

/** Tip the active food or drink inside vanilla's per-hand push/pop pair. */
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
        var motion = player instanceof PlayerMotion source ? source.aurora$motion() : null;
        boolean sample = motion != null && motion.sample;
        if (!sample && (!cfg.smoothAnimationsEnabled || !cfg.animConsumePose)) return;
        float ticks = player.ticksUsingItem(side);
        if (ticks <= 0) return;
        boolean detailed = sample || cfg.animDetailedConsume;
        ItemUseAnimation use = stack.getUseAnimation();
        boolean drink = use == ItemUseAnimation.DRINK;
        if (!drink && !(detailed && use == ItemUseAnimation.EAT)) return;
        float lift = PlayerPose.ease(ticks / 4f);
        PoseStackSink wrist = PoseStackSink.on(matrices);
        var meal = detailed ? ItemUsePose.meal(stack, drink) : PlayerPose.Meal.SIP;
        float contact = detailed ? meal.contact(ticks, cfg.reducedMotion) : 0;
        // The rigid arm cannot bend at the elbow. Draw the food back toward the face at contact.
        if (meal == PlayerPose.Meal.BITE) wrist.translate(0, 0, 0.065f * contact * lift);
        if (meal == PlayerPose.Meal.BOWL) wrist.translate(0, 0.08f * lift, -0.08f * lift);
        float sign = side == HumanoidArm.LEFT ? -1 : 1;
        if (meal == PlayerPose.Meal.SIP) {
            wrist.translate(0, (detailed ? 0.02f : 0.105f) * lift, -0.095f * lift);
            // Turn the neck toward the mouth before tipping the bottle.
            if (detailed) wrist.rotateY(-48f * sign * lift);
        }
        float angle = detailed ? meal.wristDegrees(contact) : 77f;
        wrist.rotateX(angle * lift);
        if (meal == PlayerPose.Meal.SIP) wrist.rotateY((detailed ? -90f : 50f) * sign * lift);
    }
}
