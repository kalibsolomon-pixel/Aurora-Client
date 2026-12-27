package com.aurora.client.render;

import com.aurora.client.AuroraClient;
import com.aurora.client.ui.util.ShaderLoad;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;

/** Sky disc pipelines on Minecraft 26.3 (cached dome + direct analytic fallback, caching failures). */
public final class AuroraSkyPipeline extends RenderPipeline {
    private static final Identifier VERTEX_SHADER = Identifier.fromNamespaceAndPath("aurora", "core/borealis");
    private static final Identifier DIRECT_FRAGMENT = Identifier.fromNamespaceAndPath("aurora", "core/borealis");
    private static final Identifier DOME_FRAGMENT = Identifier.fromNamespaceAndPath("aurora", "core/borealis_dome");

    private static final BindGroupLayout DOME_SAMPLERS = BindGroupLayout.builder()
            .withUniform("SkyDomeA", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("SkyDomeB", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();

    private static RenderPipeline lastBase;
    private static RenderPipeline domePipeline;
    private static boolean domeFailed;
    private static final RenderPipeline[] directPipelines = new RenderPipeline[3];
    private static final boolean[] directFailed = new boolean[3];

    private AuroraSkyPipeline(Identifier location, Identifier fragment, ShaderDefines defines,
                              List<BindGroupLayout> layouts, RenderPipeline base) {
        super(location,
                Map.of(ShaderType.VERTEX, VERTEX_SHADER, ShaderType.FRAGMENT, fragment),
                defines,
                layouts,
                base.getColorTargetStates().toArray(new ColorTargetState[0]),
                base.getDepthStencilState(),
                base.getPolygonMode(),
                base.isCull(),
                base.getVertexFormatBindings().toArray(new VertexFormat[0]),
                base.getPrimitiveTopology(),
                base.pushConstantSize(),
                base.getSortKey());
    }

    public static void invalidate() {
        lastBase = null;
        domePipeline = null;
        domeFailed = false;
        for (int q = 0; q < 3; q++) {
            directPipelines[q] = null;
            directFailed[q] = false;
        }
    }

    public static boolean isDomeDrawFailed() {
        return domeFailed;
    }

    private static void ensureForBase(RenderPipeline base) {
        if (base == lastBase) return;
        lastBase = base;
        domeFailed = false;
        for (int q = 0; q < 3; q++) {
            directFailed[q] = false;
        }
        var layouts = new ArrayList<BindGroupLayout>(base.getBindGroupLayouts().size() + 1);
        layouts.addAll(base.getBindGroupLayouts());
        layouts.add(DOME_SAMPLERS);
        domePipeline = new AuroraSkyPipeline(
                Identifier.fromNamespaceAndPath("aurora", "pipeline/borealis_dome"),
                DOME_FRAGMENT, base.getShaderDefines(), layouts, base);
        for (int q = 0; q < 3; q++) {
            directPipelines[q] = new AuroraSkyPipeline(
                    Identifier.fromNamespaceAndPath("aurora", "pipeline/borealis_" + q),
                    DIRECT_FRAGMENT,
                    base.getShaderDefines().withOverrides(ShaderDefines.builder().define("AURORA_QUALITY", q).build()),
                    base.getBindGroupLayouts(), base);
        }
    }

    public static CompiledRenderPipeline selectDome(RenderPipeline base) {
        if (!ShaderLoad.settled() || !AuroraSkyDome.ready()) return null;
        try {
            ensureForBase(base);
            if (domeFailed) return null;
            CompiledRenderPipeline compiled = RenderSystem.getCompiledPipelineNullable(domePipeline);
            if (compiled == null) {
                domeFailed = true;
                AuroraClient.LOGGER.warn("Aurora Sky dome pipeline unavailable, falling back to direct shader");
            }
            return compiled;
        } catch (RuntimeException | LinkageError failure) {
            domeFailed = true;
            AuroraClient.LOGGER.warn("Could not compile Aurora Sky dome pipeline, falling back to direct shader", failure);
            return null;
        }
    }

    public static CompiledRenderPipeline selectDirect(RenderPipeline base, int quality) {
        if (!ShaderLoad.settled()) return null;
        int slot = Math.clamp(quality, 0, 2);
        try {
            ensureForBase(base);
            if (directFailed[slot]) return null;
            CompiledRenderPipeline compiled = RenderSystem.getCompiledPipelineNullable(directPipelines[slot]);
            if (compiled == null) {
                directFailed[slot] = true;
                AuroraClient.LOGGER.warn("Aurora Sky direct pipeline (quality {}) unavailable, using regular sky", slot);
            }
            return compiled;
        } catch (RuntimeException | LinkageError failure) {
            directFailed[slot] = true;
            AuroraClient.LOGGER.warn("Could not compile Aurora Sky direct pipeline, using regular sky", failure);
            return null;
        }
    }
}
