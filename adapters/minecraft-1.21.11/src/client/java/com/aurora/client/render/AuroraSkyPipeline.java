package com.aurora.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.resources.Identifier;

/** Reuse the native disc geometry, bindings and pass state on this line. */
public final class AuroraSkyPipeline extends RenderPipeline {
    private static final Identifier SHADER = Identifier.fromNamespaceAndPath("aurora", "core/borealis");
    public static final AuroraSkyPipelineCache<RenderPipeline> CACHE = new AuroraSkyPipelineCache<>(base -> {
        var sky = new AuroraSkyPipeline(base);
        return sky.ready() ? sky : null;
    });

    private AuroraSkyPipeline(RenderPipeline base) {
        super(Identifier.fromNamespaceAndPath("aurora", "pipeline/borealis"),
                SHADER, SHADER, base.getShaderDefines(),
                base.getSamplers(),
                base.getUniforms(),
                base.getBlendFunction(),
                base.getDepthTestFunction(),
                base.getPolygonMode(),
                base.isCull(), base.isWriteColor(), base.isWriteAlpha(), base.isWriteDepth(), base.getColorLogic(),
                base.getVertexFormat(),
                base.getVertexFormatMode(),
                base.getDepthBiasScaleFactor(), base.getDepthBiasConstant(), base.getSortKey());
    }

    private boolean ready() {
        var compiled = RenderSystem.getDevice().precompilePipeline(this);
        return compiled != null && compiled.isValid();
    }
}
