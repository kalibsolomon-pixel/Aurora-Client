package com.aurora.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import java.util.Map;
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
                Map.of(ShaderType.VERTEX, SHADER, ShaderType.FRAGMENT, SHADER), base.getShaderDefines(),
                base.getBindGroupLayouts(),
                base.getColorTargetStates().toArray(new ColorTargetState[0]),
                base.getDepthStencilState(),
                base.getPolygonMode(),
                base.isCull(),
                base.getVertexFormatBindings().toArray(new VertexFormat[0]),
                base.getPrimitiveTopology(),
                base.pushConstantSize());
    }

    private boolean ready() {
        return RenderSystem.getCompiledPipelineNullable(this, net.minecraft.client.renderer.RenderPassLayouts.COLOR_DEPTH.subpass(0)) != null;
    }
}
