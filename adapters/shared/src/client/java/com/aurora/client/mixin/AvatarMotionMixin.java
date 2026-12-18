package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.ActionPose;
import com.aurora.client.util.ActionPose.Action;
import com.aurora.client.util.PlayerMotion;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.WeakHashMap;

/** Sample the controlling passenger and ladder contact while the entity is available. */
@Mixin(AvatarRenderer.class)
public abstract class AvatarMotionMixin {
    @Unique private final WeakHashMap<Avatar, ActionPose> aurora$history = new WeakHashMap<>();

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
            at = @At("TAIL"))
    private void aurora$extractMotion(Avatar avatar, AvatarRenderState state, float partial, CallbackInfo ci) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!(state instanceof PlayerMotion carrier)) return;
        if (carrier.aurora$motion() != null) carrier.aurora$motion().weight = 0;
        if (!cfg.smoothAnimationsEnabled || !(cfg.animArchery || cfg.animMapReading || cfg.animRowing || cfg.animLadder
                || cfg.animSprint || cfg.animSwim || cfg.animGlide)) return;
        Action target = Action.IDLE;
        float phase = 0, other = 0;
        boolean left = false, both = false;
        boolean busy = NativeUi.swinging(state) || state.isUsingItem;
        if (state.isUsingItem && cfg.animArchery) {
            HumanoidArm hand = state.useItemHand == InteractionHand.MAIN_HAND ? state.mainArm : state.mainArm.getOpposite();
            left = hand == HumanoidArm.LEFT;
            ItemUseAnimation use = state.getUseItemStackForArm(hand).getUseAnimation();
            if (use == ItemUseAnimation.BOW) target = Action.BOW;
            if (use == ItemUseAnimation.CROSSBOW) target = Action.CROSSBOW;
            phase = state.ticksUsingItem;
        } else if (!busy && cfg.animGlide && state.isFallFlying) {
            target = Action.GLIDE;
            phase = state.ageInTicks * 0.12f;
        } else if (!busy && cfg.animSwim && state.isInWater && avatar.isSwimming()) {
            target = Action.SWIM;
            phase = state.ageInTicks * 0.32f;
        } else if (!busy && cfg.animRowing && avatar.getVehicle() instanceof AbstractBoat boat
                && boat.getControllingPassenger() == avatar && (boat.getPaddleState(0) || boat.getPaddleState(1))) {
            target = Action.ROW;
            phase = boat.getRowingTime(AbstractBoat.PADDLE_LEFT, partial);
            other = boat.getRowingTime(AbstractBoat.PADDLE_RIGHT, partial);
        } else if (!busy && cfg.animLadder && !state.isPassenger && !state.isFallFlying
                && !(avatar instanceof net.minecraft.world.entity.player.Player p && p.getAbilities().flying)
                && avatar.getInBlockState().getBlock() == Blocks.LADDER) {
            target = Action.LADDER;
            phase = (float) ((avatar.yo + (avatar.getY() - avatar.yo) * partial) * Math.PI);
        } else if (!busy && cfg.animMapReading && (state.rightHandItemStack.getItem() == Items.FILLED_MAP
                || state.leftHandItemStack.getItem() == Items.FILLED_MAP)) {
            target = Action.MAP;
            left = state.leftHandItemStack.getItem() == Items.FILLED_MAP && (state.rightHandItemStack.getItem() != Items.FILLED_MAP
                    || state.mainArm == HumanoidArm.LEFT);
            both = (left ? state.rightHandItemStack : state.leftHandItemStack).isEmpty();
        } else if (!busy && cfg.animSprint && avatar.isSprinting() && !state.isPassenger
                && !state.isInWater && !state.isFallFlying && !avatar.isCrouching()) {
            target = Action.SPRINT;
            phase = state.walkAnimationPos * 0.6662f;
            other = state.walkAnimationSpeed;
        }
        ActionPose motion = aurora$history.get(avatar);
        if (motion == null && target == Action.IDLE) return;
        if (motion == null) {
            motion = new ActionPose();
            aurora$history.put(avatar, motion);
        }
        motion.update(target, avatar.tickCount + partial, left, both, phase, other,
                cfg.reducedMotion || (busy && target == Action.IDLE));
        if (motion.action == Action.IDLE) aurora$history.remove(avatar);
        else if (motion.weight > 0) carrier.aurora$ensureMotion().copyFrom(motion);
    }
}
