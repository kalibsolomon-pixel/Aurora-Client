package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.PlayerPose;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemUseAnimation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Apply the same local transforms to the player and armor, without accessing live entities. */
@Mixin(HumanoidModel.class)
public abstract class ThirdPersonPoseMixin {
    @Shadow @Final public ModelPart head;
    @Shadow @Final public ModelPart rightArm;
    @Shadow @Final public ModelPart leftArm;
    @Shadow @Final public ModelPart rightLeg;
    @Shadow @Final public ModelPart leftLeg;

    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/HumanoidRenderState;)V", at = @At("TAIL"))
    private void aurora$pose(HumanoidRenderState state, CallbackInfo ci) {
        if (!(state instanceof AvatarRenderState player) || player.isSpectator || player.deathTime > 0
                || player.isFallFlying || player.isAutoSpinAttack || player.pose == Pose.SLEEPING) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.smoothAnimationsEnabled) return;
        if (player.pose == Pose.SWIMMING) {
            if (!cfg.animCrawl || player.isInWater || player.isPassenger) return;
            float blend = PlayerPose.ease(player.swimAmount);
            float stride = PlayerPose.stride(player.walkAnimationPos, player.walkAnimationSpeed);
            rightLeg.xRot = PlayerPose.blend(rightLeg.xRot, -0.08f - stride * 0.25f, blend);
            leftLeg.xRot = PlayerPose.blend(leftLeg.xRot, -0.08f + stride * 0.25f, blend);
            if (player.isUsingItem || NativeUi.swinging(player)) return;
            rightArm.xRot = PlayerPose.blend(rightArm.xRot, -2.75f + stride * 0.42f, blend);
            leftArm.xRot = PlayerPose.blend(leftArm.xRot, -2.75f - stride * 0.42f, blend);
            rightArm.yRot = PlayerPose.blend(rightArm.yRot, 0.18f, blend);
            leftArm.yRot = PlayerPose.blend(leftArm.yRot, -0.18f, blend);
            rightArm.zRot = PlayerPose.blend(rightArm.zRot, 0.16f, blend);
            leftArm.zRot = PlayerPose.blend(leftArm.zRot, -0.16f, blend);
            return;
        }
        if (!player.isUsingItem || (!cfg.animConsumePose && !cfg.animShieldTracking)) return;
        HumanoidArm side = player.useItemHand == InteractionHand.MAIN_HAND ? player.mainArm : player.mainArm.getOpposite();
        ModelPart arm = side == HumanoidArm.RIGHT ? rightArm : leftArm;
        ItemUseAnimation action = player.getUseItemStackForArm(side).getUseAnimation();
        float ticks = player.ticksUsingItem;
        float lift = PlayerPose.ease(ticks / 4f);
        if (action == ItemUseAnimation.BLOCK && cfg.animShieldTracking) {
            arm.yRot += PlayerPose.shieldTurn(head.yRot) * lift;
        } else if (cfg.animConsumePose && (action == ItemUseAnimation.EAT || action == ItemUseAnimation.DRINK)) {
            boolean drink = action == ItemUseAnimation.DRINK;
            float sign = side == HumanoidArm.RIGHT ? 1 : -1;
            head.xRot += lift * (drink ? -0.25f : 0.06f);
            float yaw = Math.clamp(head.yRot, -0.85f, 0.85f);
            arm.xRot = PlayerPose.blend(arm.xRot, PlayerPose.consumePitch(ticks, head.xRot, drink), lift);
            arm.yRot = PlayerPose.blend(arm.yRot, yaw * 0.65f - sign * 0.46f, lift);
            arm.zRot = PlayerPose.blend(arm.zRot, -sign * 0.08f, lift);
        }
    }
}
