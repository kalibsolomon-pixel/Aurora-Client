package com.aurora.client.adapter;

import com.mojang.blaze3d.pipeline.RenderPipeline;

/** Preserve the active vanilla variant's bindings, shader defines and render state. */
public final class NativePipeline {
    private NativePipeline() {}

    public static RenderPipeline.Builder copy(RenderPipeline base) {
        var builder = RenderPipeline.builder()
                .withPolygonMode(base.getPolygonMode())
                .withCull(base.isCull())
                .withDepthStencilState(java.util.Optional.ofNullable(base.getDepthStencilState()))
                .withPrimitiveTopology(base.getPrimitiveTopology())
                .withPushConstantSize(base.pushConstantSize());
        base.getBindGroupLayouts().forEach(builder::withBindGroupLayout);
        base.getShaderDefines().flags().forEach(builder::withShaderDefine);
        base.getShaderDefines().values().forEach((key, value) -> {
            try { builder.withShaderDefine(key, Integer.parseInt(value)); }
            catch (NumberFormatException ignored) { builder.withShaderDefine(key, Float.parseFloat(value)); }
        });
        for (int i = 0; i < base.getVertexFormatBindings().size(); i++)
            builder.withVertexBinding(i, base.getVertexFormatBinding(i));
        for (int i = 0; i < base.getColorTargetStates().size(); i++)
            builder.withColorTargetState(i, base.getColorTargetStates().get(i));
        return builder;
    }
}
