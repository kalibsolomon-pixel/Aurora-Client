package com.aurora.client.feature.impl;

import com.aurora.client.adapter.PoseStackSink;
import com.aurora.client.config.AuroraConfig;
import com.mojang.blaze3d.Blaze3D;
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
 * presets, 1.8 legacy swing arc, and idle sway.
 */
public final class HeldItemTweaks {

    private static final float[] SWAY_SCRATCH = new float[3];
    private static final IdentityHashMap<Item, String> ITEM_ID_CACHE = new IdentityHashMap<>();

    private HeldItemTweaks() {}

    public static void apply(PoseStack matrices, InteractionHand hand, float swingProgress,
                             ItemStack stack, HumanoidArm mainArm, boolean blocking) {
        AuroraConfig cfg = AuroraConfig.get();
        PoseStackSink pose = PoseStackSink.on(matrices);
        boolean isShield = stack != null && stack.is(Items.SHIELD);

        if (cfg.itemScaleEnabled && stack != null && !stack.isEmpty()) {
            String idStr = itemKeyString(stack.getItem());
            if (idStr != null) {
                AuroraConfig.ItemScaleData data = cfg.itemScales.get(idStr);
                if (data != null) {
                    if (data.translationX != 0.0f || data.translationY != 0.0f || data.translationZ != 0.0f) {
                        matrices.translate(data.translationX, data.translationY, data.translationZ);
                    }
                    if (data.pitch != 0.0f) pose.rotateX(data.pitch);
                    if (data.yaw != 0.0f) pose.rotateY(data.yaw);
                    if (data.roll != 0.0f) pose.rotateZ(data.roll);
                    if (data.scale != 1.0f) matrices.scale(data.scale, data.scale, data.scale);
                } else if (!cfg.itemScales.containsKey(idStr)) {
                    float defaultScale = (hand == InteractionHand.OFF_HAND)
                            ? cfg.offHandDefaultScale : cfg.mainHandDefaultScale;
                    if (defaultScale != 1.0f) matrices.scale(defaultScale, defaultScale, defaultScale);
                }
            }
        }

        if (cfg.shieldTweaksEnabled && isShield) {
            applyShieldStyle(matrices, pose, cfg.shieldStyle, hand, mainArm, blocking);
        }

        if (cfg.smoothAnimationsEnabled
                && cfg.swingStyle == AuroraConfig.SwingStyle.LEGACY_1_8
                && swingProgress > 0f && swingProgress < 1f && mainArm != null) {
            HumanoidArm arm = (hand == InteractionHand.MAIN_HAND) ? mainArm : mainArm.getOpposite();
            applyLegacySwingArc(pose, swingProgress, arm);
        }

        if (cfg.smoothAnimationsEnabled && cfg.idleSwayEnabled && swingProgress <= 0f) {
            float t = (float) (Blaze3D.getTime() * 0.6);
            float phase = (hand == InteractionHand.OFF_HAND) ? 1.7f : 0f;
            float s = (float) Math.max(0.0, Math.min(10.0, cfg.idleSwayStrength));
            float[] off = idleSwayOffset(t + phase, s, cfg.idleSwayCurve);
            matrices.translate(off[0], off[1], 0.0f);
            pose.rotateZ(off[2]);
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

    private static float[] idleSwayOffset(float t, float s, AuroraConfig.IdleSwayCurve curve) {
        float tx, ty, tilt;
        switch (curve) {
            case LISSAJOUS -> {
                tx   = (float) Math.sin(t)        * 0.0045f * s;
                ty   = (float) Math.sin(t * 2f)   * 0.0035f * s;
                tilt = (float) Math.sin(t * 0.5f) * 1.5f    * s;
            }
            case SMOOTHSTEP_DRIFT -> {
                float raw = (float) Math.sin(t);
                float n = raw * 0.5f + 0.5f;
                float shaped = (n * n * (3f - 2f * n)) * 2f - 1f;
                float rawY = (float) Math.cos(t * 0.8f);
                float nY = rawY * 0.5f + 0.5f;
                float shapedY = (nY * nY * (3f - 2f * nY)) * 2f - 1f;
                tx   = shaped  * 0.0045f * s;
                ty   = shapedY * 0.0035f * s;
                tilt = shaped  * 1.5f    * s;
            }
            case DOUBLE_SINE -> {
                tx   = (float) Math.sin(t * 2f)        * 0.0030f * s;
                ty   = (float) Math.cos(t * 2f * 0.8f) * 0.0025f * s;
                tilt = (float) Math.sin(t * 2f * 0.5f) * 1.2f    * s;
            }
            case PENDULUM -> {
                tx   = (float) (Math.sin(t) + 0.33 * Math.sin(t * 2f) + 0.2 * Math.sin(t * 3f)) * 0.0025f * s;
                ty   = (float) (Math.cos(t * 0.8f) + 0.33 * Math.cos(t * 1.6f))                  * 0.0020f * s;
                tilt = (float) (Math.sin(t * 0.5f) + 0.33 * Math.sin(t))                          * 1.6f    * s;
            }
            case CIRCULAR -> {
                tx   = (float) Math.cos(t)        * 0.0040f * s;
                ty   = (float) Math.sin(t)        * 0.0040f * s;
                tilt = (float) Math.sin(t * 0.5f) * 1.5f    * s;
            }
            default -> {
                tx   = (float) Math.sin(t)        * 0.0045f * s;
                ty   = (float) Math.cos(t * 0.8f) * 0.0035f * s;
                tilt = (float) Math.sin(t * 0.5f) * 1.5f    * s;
            }
        }
        SWAY_SCRATCH[0] = tx;
        SWAY_SCRATCH[1] = ty;
        SWAY_SCRATCH[2] = tilt;
        return SWAY_SCRATCH;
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
