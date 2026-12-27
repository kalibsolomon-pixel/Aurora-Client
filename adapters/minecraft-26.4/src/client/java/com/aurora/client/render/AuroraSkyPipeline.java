package com.aurora.client.render;

import com.aurora.client.AuroraClient;
import com.aurora.client.ui.util.ShaderLoad;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;

/**
 * Sky disc pipelines on Minecraft 26.4. Supports both the cached dome draw pipeline and the
 * direct analytic fallback, caching compilation failures per subpass (COLOR_DEPTH and
 * improvedFog's COLOR_ONLY) until shader reload while letting vanilla own compiled lifetimes.
 */
public final class AuroraSkyPipeline extends RenderPipeline {
    private static final Identifier VERTEX_SHADER = Identifier.fromNamespaceAndPath("aurora", "core/borealis");
    private static final Identifier DIRECT_FRAGMENT = Identifier.fromNamespaceAndPath("aurora", "core/borealis");
    private static final Identifier DOME_FRAGMENT = Identifier.fromNamespaceAndPath("aurora", "core/borealis_dome");

    private static final BindGroupLayout DOME_SAMPLERS = BindGroupLayout.builder()
            .withUniform("SkyDomeA", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("SkyDomeB", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();

    private static final class SubpassEntry {
        boolean domeFailed;
        final boolean[] directFailed = new boolean[3];
    }

    private static RenderPipeline lastBase;
    private static RenderPipeline domePipeline;
    private static final RenderPipeline[] directPipelines = new RenderPipeline[3];
    private static final Map<RenderPassLayout.Subpass, SubpassEntry> subpassCache = new IdentityHashMap<>();
    private static RenderPassLayout.Subpass lastSubpass;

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
                base.pushConstantSize());
    }

    public static void invalidate() {
        lastBase = null;
        domePipeline = null;
        directPipelines[0] = directPipelines[1] = directPipelines[2] = null;
        subpassCache.clear();
        lastSubpass = null;
    }

    /** Records the active sky subpass so dome baking can stand down when that subpass failed and recover if fog mode switches. */
    public static void observeSubpass(RenderPassLayout.Subpass subpass) {
        lastSubpass = subpass;
    }

    /** True when dome draw compilation failed for the most recently observed sky subpass. */
    public static boolean isDomeDrawFailed() {
        RenderPassLayout.Subpass sp = lastSubpass;
        if (sp == null) return false;
        SubpassEntry entry = subpassCache.get(sp);
        return entry != null && entry.domeFailed;
    }

    private static void ensureForBase(RenderPipeline base) {
        if (base == lastBase) return;
        lastBase = base;
        subpassCache.clear();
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

    /** Selects the compiled cached-dome pipeline if ready for this subpass, else null. Caches only failures so vanilla owns compiled lifetimes. */
    public static CompiledRenderPipeline selectDome(RenderPipeline base, RenderPassLayout.Subpass subpass) {
        lastSubpass = subpass;
        if (!ShaderLoad.settled() || !AuroraSkyDome.ready()) return null;
        try {
            ensureForBase(base);
            SubpassEntry entry = subpassCache.computeIfAbsent(subpass, k -> new SubpassEntry());
            if (entry.domeFailed) return null;
            CompiledRenderPipeline compiled = RenderSystem.getCompiledPipelineNullable(domePipeline, subpass);
            if (compiled == null) {
                entry.domeFailed = true;
                AuroraClient.LOGGER.warn("Aurora Sky dome pipeline unavailable for subpass, falling back to direct shader");
            }
            return compiled;
        } catch (RuntimeException | LinkageError failure) {
            SubpassEntry entry = subpassCache.computeIfAbsent(subpass, k -> new SubpassEntry());
            entry.domeFailed = true;
            AuroraClient.LOGGER.warn("Could not compile Aurora Sky dome pipeline, falling back to direct shader", failure);
            return null;
        }
    }

    /** Selects the compiled direct analytic fallback pipeline for this quality and subpass, else null. */
    public static CompiledRenderPipeline selectDirect(RenderPipeline base, int quality, RenderPassLayout.Subpass subpass) {
        if (!ShaderLoad.settled()) return null;
        int slot = Math.clamp(quality, 0, 2);
        try {
            ensureForBase(base);
            SubpassEntry entry = subpassCache.computeIfAbsent(subpass, k -> new SubpassEntry());
            if (entry.directFailed[slot]) return null;
            CompiledRenderPipeline compiled = RenderSystem.getCompiledPipelineNullable(directPipelines[slot], subpass);
            if (compiled == null) {
                entry.directFailed[slot] = true;
                AuroraClient.LOGGER.warn("Aurora Sky direct pipeline (quality {}) unavailable, using regular sky", slot);
            }
            return compiled;
        } catch (RuntimeException | LinkageError failure) {
            SubpassEntry entry = subpassCache.computeIfAbsent(subpass, k -> new SubpassEntry());
            entry.directFailed[slot] = true;
            AuroraClient.LOGGER.warn("Could not compile Aurora Sky direct pipeline, using regular sky", failure);
            return null;
        }
    }
}
