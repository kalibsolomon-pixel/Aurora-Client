package com.aurora.client.adapter;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;

/** 26.4 collects outlines separately. Deferred overlays start in camera-relative space. */
public record NativeWorld(PoseStack poseStack) {
    public static NativeWorld outline(LevelSubmitContext context) {
        return new NativeWorld(context.poseStack());
    }
}
