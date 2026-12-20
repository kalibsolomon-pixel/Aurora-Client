package com.aurora.client.util;

import com.aurora.client.util.PlayerPose.Meal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Shared by the avatar and held-item passes so the wrist follows the same pose as the arm. */
public final class ItemUsePose {
    private ItemUsePose() {}

    public static Meal meal(ItemStack stack, boolean drink) {
        var item = stack.getItem();
        if (item == Items.MUSHROOM_STEW || item == Items.RABBIT_STEW
                || item == Items.SUSPICIOUS_STEW || item == Items.BEETROOT_SOUP) return Meal.BOWL;
        return drink ? Meal.SIP : Meal.BITE;
    }
}
