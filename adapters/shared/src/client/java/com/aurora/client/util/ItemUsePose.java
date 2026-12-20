package com.aurora.client.util;

import com.aurora.client.adapter.PoseStackSink;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.PlayerPose.Meal;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;

/** Shared by the avatar and held-item passes so the wrist follows the same pose as the arm. */
public final class ItemUsePose {
    private ItemUsePose() {}

    public static boolean customFirstPerson(AuroraConfig cfg, ItemUseAnimation use) {
        if (!cfg.smoothAnimationsEnabled) return false;
        return switch (use) {
            case EAT, DRINK -> cfg.animEatStyle == AuroraConfig.EatStyle.COMPACT
                    || cfg.animEatStyle == AuroraConfig.EatStyle.DETAILED;
            case BRUSH -> cfg.animFirstPersonBrush;
            case TOOT_HORN -> cfg.animFirstPersonGoatHorn;
            default -> false;
        };
    }

    /** Called inside vanilla's active-hand branch. NONE keeps the normal equip transform and
     * skips only the built-in use motion for this draw. The stack and player's use state are untouched. */
    public static ItemUseAnimation firstPerson(AuroraConfig cfg, ItemUseAnimation use, ItemStack stack,
                                             PoseStack matrices, HumanoidArm arm, float remaining, int duration) {
        if (duration <= 0) return use;
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        float ticks = duration - remaining;
        var pose = PoseStackSink.on(matrices);
        switch (use) {
            case EAT, DRINK -> {
                if (cfg.animEatStyle == AuroraConfig.EatStyle.COMPACT) {
                    HandPoses.compactEat(pose, remaining, duration, side);
                } else {
                    HandPoses.meal(pose, meal(stack, use == ItemUseAnimation.DRINK), ticks, remaining, side, cfg.reducedMotion);
                }
            }
            case BRUSH -> HandPoses.brush(pose, ticks, remaining, side, cfg.reducedMotion);
            case TOOT_HORN -> HandPoses.horn(pose, ticks, remaining, side, cfg.reducedMotion);
            default -> { return use; }
        }
        return ItemUseAnimation.NONE;
    }

    public static Meal meal(ItemStack stack, boolean drink) {
        var item = stack.getItem();
        if (item == Items.MUSHROOM_STEW || item == Items.RABBIT_STEW
                || item == Items.SUSPICIOUS_STEW || item == Items.BEETROOT_SOUP) return Meal.BOWL;
        return drink ? Meal.SIP : Meal.BITE;
    }
}
