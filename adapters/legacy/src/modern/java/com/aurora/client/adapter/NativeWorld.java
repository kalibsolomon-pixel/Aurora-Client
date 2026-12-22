package com.aurora.client.adapter;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.*;

public record NativeWorld(LevelRenderContext context) {
    public PoseStack poseStack() { return context.poseStack(); }
    public static NativeWorld outline(LevelRenderContext context) { return new NativeWorld(context); }
}
