package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.PlayerPose;
import com.aurora.client.util.PlayerMotion;
import com.aurora.client.util.ActionPose;
import org.spongepowered.asm.mixin.Unique;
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
                || player.isAutoSpinAttack || player.pose == Pose.SLEEPING) return;
        AuroraConfig cfg = AuroraConfig.get();
        ActionPose motion = player instanceof PlayerMotion source ? source.aurora$motion() : null;
        if (motion != null && motion.sample) {
            aurora$applyAction(motion, player, cfg);
            return;
        }
        if (!cfg.smoothAnimationsEnabled) return;
        if (player.isFallFlying || (player.pose == Pose.SWIMMING && player.isInWater)) {
            if (motion != null && motion.weight > 0 && (motion.action == ActionPose.Action.GLIDE
                    || motion.action == ActionPose.Action.SWIM)) aurora$applyAction(motion, player, cfg);
            return;
        }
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
        if (motion != null && motion.weight > 0) aurora$applyAction(motion, player, cfg);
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

    @Unique
    private void aurora$applyAction(ActionPose motion, AvatarRenderState player, AuroraConfig cfg) {
        float w = PlayerPose.ease(motion.weight);
        ModelPart hand = motion.left ? leftArm : rightArm;
        ModelPart free = motion.left ? rightArm : leftArm;
        float sign = motion.left ? -1 : 1;
        float yaw = Math.clamp(head.yRot, -1.1f, 1.1f);
        switch (motion.action) {
            case BOW -> {
                if (!motion.sample && !cfg.animArchery) return;
                float draw = PlayerPose.ease(motion.phase / 20);
                float aim = -1.57f + head.xRot;
                aurora$arm(hand, aim + 0.30f * (1 - draw), yaw - sign * 0.12f, sign * 0.06f, w);
                aurora$arm(free, aim + 0.22f * (1 - draw), yaw + sign * (0.68f - 0.42f * draw),
                        -sign * 0.28f * draw, w);
            }
            case CROSSBOW -> {
                if (!motion.sample && !cfg.animArchery) return;
                float pull = PlayerPose.ease(motion.phase / Math.max(1, player.maxCrossbowChargeDuration));
                aurora$arm(hand, -1.03f - 0.21f * pull, -sign * 0.62f, 0, w);
                aurora$arm(free, -1.02f - pull * 0.55f, sign * (0.42f + 0.43f * pull), -sign * 0.16f, w);
            }
            case MAP -> {
                if (!motion.sample && !cfg.animMapReading) return;
                head.xRot = PlayerPose.blend(head.xRot, 0.43f + head.xRot * 0.45f, w);
                float pitch = -1.25f + head.xRot * 0.5f;
                aurora$arm(hand, pitch, yaw * 0.45f - sign * 0.38f, sign * 0.08f, w);
                if (motion.twoHands) aurora$arm(free, pitch, yaw * 0.45f + sign * 0.38f, -sign * 0.08f, w);
            }
            case ROW -> {
                if (!motion.sample && !cfg.animRowing) return;
                aurora$row(leftArm, -1, motion.phase, w);
                aurora$row(rightArm, 1, motion.otherPhase, w);
            }
            case LADDER -> {
                if (!motion.sample && !cfg.animLadder) return;
                float step = (float) Math.sin(motion.phase);
                aurora$arm(leftArm, -2.25f + step * 0.62f, 0, -0.12f, w);
                aurora$arm(rightArm, -2.25f - step * 0.62f, 0, 0.12f, w);
                leftLeg.xRot = PlayerPose.blend(leftLeg.xRot, -0.5f - step * 0.46f, w);
                rightLeg.xRot = PlayerPose.blend(rightLeg.xRot, -0.5f + step * 0.46f, w);
            }
            case SPRINT -> {
                if (!motion.sample && !cfg.animSprint) return;
                float stride = (float) Math.cos(motion.phase);
                float swing = w * PlayerPose.ease(motion.otherPhase * 1.8f);
                aurora$arm(leftArm, stride * 1.12f - 0.12f, 0.13f, -0.14f, swing);
                aurora$arm(rightArm, -stride * 1.12f - 0.12f, -0.13f, 0.14f, swing);
                leftLeg.xRot = PlayerPose.blend(leftLeg.xRot, -stride * 1.20f, swing);
                rightLeg.xRot = PlayerPose.blend(rightLeg.xRot, stride * 1.20f, swing);
            }
            case SWIM -> {
                if (!motion.sample && !cfg.animSwim) return;
                float kick = (float) Math.sin(2 * motion.phase) * 0.34f;
                float stroke = (float) Math.sin(motion.phase);
                float pull = (float) Math.cos(motion.phase) * 0.55f;
                aurora$arm(leftArm, -1.65f + stroke * 1.35f, 0, -0.63f + pull, w);
                aurora$arm(rightArm, -1.65f - stroke * 1.35f, 0, 0.63f + pull, w);
                leftLeg.xRot = PlayerPose.blend(leftLeg.xRot, kick, w);
                rightLeg.xRot = PlayerPose.blend(rightLeg.xRot, -kick, w);
            }
            case GLIDE -> {
                if (!motion.sample && !cfg.animGlide) return;
                float drift = 0.055f * (float) Math.sin(motion.phase);
                float bank = Math.clamp(head.yRot, -1f, 1f) * 0.16f;
                aurora$arm(leftArm, 0.11f, 0, -0.28f + bank + drift, w);
                aurora$arm(rightArm, 0.11f, 0, 0.28f + bank - drift, w);
                leftLeg.xRot = PlayerPose.blend(leftLeg.xRot, 0.14f + drift, w);
                rightLeg.xRot = PlayerPose.blend(rightLeg.xRot, 0.14f - drift, w);
            }
            case IDLE -> { }
        }
    }

    @Unique
    private static void aurora$row(ModelPart arm, int side, float time, float w) {
        aurora$arm(arm, -1.05f + 0.42f * (float) Math.cos(time),
                side * (0.22f + 0.25f * (float) Math.sin(time)), side * 0.31f, w);
    }

    @Unique
    private static void aurora$arm(ModelPart arm, float pitch, float yaw, float roll, float w) {
        arm.xRot = PlayerPose.blend(arm.xRot, pitch, w);
        arm.yRot = PlayerPose.blend(arm.yRot, yaw, w);
        arm.zRot = PlayerPose.blend(arm.zRot, roll, w);
    }
}
