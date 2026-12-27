package com.aurora.client.render;

import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;

/** Sky disc pipelines on Minecraft 26.2 (cached dome + direct analytic fallback). */
public final class AuroraSkyPipeline extends RenderPipeline {
    private static final Identifier VERTEX_SHADER = Identifier.fromNamespaceAndPath("aurora", "core/borealis");
    private static final Identifier DIRECT_FRAGMENT = Identifier.fromNamespaceAndPath("aurora", "core/borealis");
    private static final Identifier DOME_FRAGMENT = Identifier.fromNamespaceAndPath("aurora", "core/borealis_dome");

    private static final BindGroupLayout DOME_SAMPLERS = BindGroupLayout.builder()
            .withSampler("SkyDomeA")
            .withSampler("SkyDomeB")
            .build();

    public static final AuroraSkyPipelineCache<RenderPipeline> CACHE = new AuroraSkyPipelineCache<>((base, quality) -> {
        var sky = new AuroraSkyPipeline(
                Identifier.fromNamespaceAndPath("aurora", "pipeline/borealis_" + quality),
                DIRECT_FRAGMENT,
                base.getShaderDefines().withOverrides(ShaderDefines.builder().define("AURORA_QUALITY", quality).build()),
                base.getBindGroupLayouts(), base);
        return sky.ready() ? sky : null;
    });

    public static final AuroraSkyPipelineCache<RenderPipeline> DOME_CACHE = new AuroraSkyPipelineCache<>((base, unused) -> {
        var layouts = new ArrayList<BindGroupLayout>(base.getBindGroupLayouts().size() + 1);
        layouts.addAll(base.getBindGroupLayouts());
        layouts.add(DOME_SAMPLERS);
        var sky = new AuroraSkyPipeline(
                Identifier.fromNamespaceAndPath("aurora", "pipeline/borealis_dome"),
                DOME_FRAGMENT, base.getShaderDefines(), layouts, base);
        return sky.ready() ? sky : null;
    }, "Aurora Sky dome pipeline", "falling back to direct shader");

    private AuroraSkyPipeline(Identifier location, Identifier fragment, ShaderDefines defines,
                              List<BindGroupLayout> layouts, RenderPipeline base) {
        super(location,
                VERTEX_SHADER, fragment, defines,
                layouts,
                base.getColorTargetStates().clone(),
                base.getDepthStencilState(),
                base.getPolygonMode(),
                base.isCull(),
                base.getVertexFormatBindings().clone(),
                base.getPrimitiveTopology(),
                base.getSortKey());
    }

    public static void invalidate() {
        CACHE.invalidate();
        DOME_CACHE.invalidate();
    }

    public static boolean isDomeDrawFailed() {
        return DOME_CACHE.isFailed(0);
    }

    public static RenderPipeline selectDome(RenderPipeline base) {
        if (!AuroraSkyDome.ready()) return null;
        RenderPipeline selected = DOME_CACHE.select(base, 0);
        return selected != base ? selected : null;
    }

    private boolean ready() {
        var compiled = RenderSystem.getDevice().precompilePipeline(this);
        return compiled != null && compiled.isValid();
    }
}
