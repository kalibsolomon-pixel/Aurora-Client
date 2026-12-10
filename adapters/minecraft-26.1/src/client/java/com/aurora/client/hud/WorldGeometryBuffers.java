package com.aurora.client.hud;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;

/** 26.1 adapter wrapping Fabric's LevelRenderContext MultiBufferSource under the shared WorldGeometryBuffers contract. */
public final class WorldGeometryBuffers implements AutoCloseable {
    private static final WorldGeometryBuffers REUSED = new WorldGeometryBuffers();
    private MultiBufferSource source;

    public static WorldGeometryBuffers begin(LevelRenderContext ctx) {
        MultiBufferSource src = ctx == null ? null : ctx.bufferSource();
        if (src == null) return null;
        REUSED.source = src;
        return REUSED;
    }

    VertexConsumer getBuffer(RenderType type) {
        return source.getBuffer(type);
    }

    @Override public void close() {
        source = null;
    }

    public static void frameEnd() {}
    public static void shutdown() {}
}
