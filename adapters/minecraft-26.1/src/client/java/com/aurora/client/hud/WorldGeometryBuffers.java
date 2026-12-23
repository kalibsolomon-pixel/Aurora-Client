package com.aurora.client.hud;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;

/** 26.1 adapter wrapping Fabric's LevelRenderContext MultiBufferSource under the shared WorldGeometryBuffers contract. */
public final class WorldGeometryBuffers implements AutoCloseable {
    private static final WorldGeometryBuffers REUSED = new WorldGeometryBuffers();
    private MultiBufferSource source;
    private int depth;

    public static WorldGeometryBuffers begin(com.aurora.client.adapter.NativeWorld ctx) {
        MultiBufferSource src = ctx == null ? null : ctx.context().bufferSource();
        if (src == null) return null;
        REUSED.source = src;
        REUSED.depth++;
        return REUSED;
    }

    VertexConsumer getBuffer(RenderType type) {
        return source.getBuffer(type);
    }

    @Override public void close() {
        if (depth > 0 && --depth == 0) source = null;
    }

    public static boolean hasFrameEndWork() { return false; }
    public static void frameEnd() {}
    public static void shutdown() {}
}
