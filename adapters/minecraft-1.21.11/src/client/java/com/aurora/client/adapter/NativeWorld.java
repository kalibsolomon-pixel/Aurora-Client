package com.aurora.client.adapter;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.world.*;

public record NativeWorld(WorldRenderContext context) {
    public PoseStack poseStack() { return context.matrices(); }
    public static NativeWorld outline(WorldRenderContext context) { return new NativeWorld(context); }
}
