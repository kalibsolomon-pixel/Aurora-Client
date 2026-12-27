package com.aurora.client.feature.impl;

import com.aurora.client.adapter.PoseStackSink;
import com.aurora.client.config.AuroraConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.IdentityHashMap;

/**
 * Shared first-person held-item transform logic invoked by each adapter's
 * {@code HeldItemRendererTweaksMixin}: per-item scale/pose, shield style
 * presets, and the 1.8 legacy swing arc.
 */
public final class HeldItemTweaks {

    private static final IdentityHashMap<Item, String> ITEM_ID_CACHE = new IdentityHashMap<>();

    private HeldItemTweaks() {}

    public static void apply(PoseStack matrices, InteractionHand hand, float swingProgress,
                             ItemStack stack, HumanoidArm mainArm, boolean blocking) {
        AuroraConfig cfg = AuroraConfig.get();
        PoseStackSink pose = PoseStackSink.on(matrices);
        boolean isShield = stack != null && stack.is(Items.SHIELD);

        if (cfg.itemScaleEnabled && stack != null && !stack.isEmpty()) {
            var scales = cfg.itemScales;
            if (scales == null || scales.isEmpty()) {
                float defaultScale = (hand == InteractionHand.OFF_HAND)
                        ? cfg.offHandDefaultScale : cfg.mainHandDefaultScale;
                if (defaultScale != 1.0f) matrices.scale(defaultScale, defaultScale, defaultScale);
            } else {
                String idStr = itemKeyString(stack.getItem());
                if (idStr != null) {
                    AuroraConfig.ItemScaleData data = scales.get(idStr);
                    if (data != null) {
                        if (data.translationX != 0.0f || data.translationY != 0.0f || data.translationZ != 0.0f) {
                            matrices.translate(data.translationX, data.translationY, data.translationZ);
                        }
                        if (data.pitch != 0.0f) pose.rotateX(data.pitch);
                        if (data.yaw != 0.0f) pose.rotateY(data.yaw);
                        if (data.roll != 0.0f) pose.rotateZ(data.roll);
                        if (data.scale != 1.0f) matrices.scale(data.scale, data.scale, data.scale);
                    } else if (!scales.containsKey(idStr)) {
                        float defaultScale = (hand == InteractionHand.OFF_HAND)
                                ? cfg.offHandDefaultScale : cfg.mainHandDefaultScale;
                        if (defaultScale != 1.0f) matrices.scale(defaultScale, defaultScale, defaultScale);
                    }
                }
            }
        }

        if (cfg.overlaysEnabled && cfg.shieldTweaksEnabled && isShield) {
            applyShieldStyle(matrices, pose, cfg.shieldStyle, hand, mainArm, blocking);
        }

        if (cfg.smoothAnimationsEnabled
                && cfg.swingStyle == AuroraConfig.SwingStyle.LEGACY_1_8
                && swingProgress > 0f && swingProgress < 1f && mainArm != null) {
            HumanoidArm arm = (hand == InteractionHand.MAIN_HAND) ? mainArm : mainArm.getOpposite();
            applyLegacySwingArc(pose, swingProgress, arm);
        }
    }

    private static String itemKeyString(Item item) {
        String cached = ITEM_ID_CACHE.get(item);
        if (cached != null) return cached;
        Identifier id = BuiltInRegistries.ITEM.getKey(item);
        if (id == null) return null;
        String str = id.toString();
        ITEM_ID_CACHE.put(item, str);
        return str;
    }

    private static void applyShieldStyle(PoseStack matrices, PoseStackSink pose,
                                         AuroraConfig.ShieldStyle style,
                                         InteractionHand hand, HumanoidArm mainArm, boolean blocking) {
        if (style == null) return;
        HumanoidArm arm = (mainArm != null)
                ? (hand == InteractionHand.MAIN_HAND ? mainArm : mainArm.getOpposite())
                : (hand == InteractionHand.OFF_HAND ? HumanoidArm.LEFT : HumanoidArm.RIGHT);
        float xSign = (arm == HumanoidArm.LEFT) ? 1.0f : -1.0f;
        if (style == AuroraConfig.ShieldStyle.SIDE && blocking) {
            matrices.translate(xSign * 0.04f, 0.04f, 0.0f);
            matrices.scale(0.70f, 0.70f, 0.70f);
            return;
        }
        switch (style) {
            case VANILLA -> {}
            case LOWERED -> matrices.translate(0.0f, -0.15f, 0.0f);
            case SIDE -> {
                matrices.translate(xSign * -0.15f, -0.10f, 0.0f);
                pose.rotateY(xSign * 75.0f);
                matrices.scale(0.80f, 0.80f, 0.80f);
            }
            case COMPACT -> {
                matrices.translate(xSign * 0.05f, 0.05f, 0.0f);
                matrices.scale(0.55f, 0.55f, 0.55f);
            }
        }
    }

    private static void applyLegacySwingArc(PoseStackSink pose, float swingProgress, HumanoidArm arm) {
        float bump = (float) Math.sin(swingProgress * Math.PI);
        float sign = (arm == HumanoidArm.RIGHT) ? -1f : 1f;
        pose.rotateX(sign * 18f * bump);
        pose.rotateY(sign * 10f * bump);
    }
}
