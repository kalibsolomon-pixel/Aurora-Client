package com.aurora.client.util;

import com.aurora.client.config.AuroraConfig;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.resources.Identifier;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;

/** Preserve vanilla's combined glint / OIT passes; change only the mask composition. */
public final class GlintRenderTypes {
    private static final Map<RenderPipeline, RenderPipeline> PIPELINES = new IdentityHashMap<>();
    private GlintRenderTypes() {}

    public static PreparedRenderType alternative(PreparedRenderType original) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!(cfg.glintColorEnabled && cfg.glintColorAlternative)) return original;
        if (!cfg.glintColorTintArmor && original.name().contains("armor")) return original;
        var provider = original.pipelineProvider();
        RenderPipeline base = provider.apply(null);
        RenderPipeline pipeline = masked(base);
        if (pipeline == base) return original;
        return new PreparedRenderType(original.name(), stage -> stage == null ? pipeline : masked(provider.apply(stage)),
                original.dynamicTransforms(), original.textures());
    }

    private static final int MAX_PIPELINE_CACHE = 1024;
    private static RenderPipeline masked(RenderPipeline original) {
        RenderPipeline cached = PIPELINES.get(original);
        if (cached != null) return cached;
        boolean separate = original == RenderPipelines.GLINT;
        if (!separate && !original.getShaderDefines().flags().contains("GLINT")) {
            if (PIPELINES.size() < MAX_PIPELINE_CACHE) PIPELINES.put(original, original);
            return original;
        }
        Identifier fragment = original.getShaders().get(ShaderType.FRAGMENT);
        if (fragment == null || !fragment.getNamespace().equals("minecraft")) {
            if (PIPELINES.size() < MAX_PIPELINE_CACHE) PIPELINES.put(original, original);
            return original;
        }
        String path = fragment.getPath();
        if (!(path.equals("core/item") || path.equals("core/entity") || separate)) {
            if (PIPELINES.size() < MAX_PIPELINE_CACHE) PIPELINES.put(original, original);
            return original;
        }
        RenderPipeline created = new MaskedPipeline(original, separate);
        PIPELINES.put(original, created);
        return created;
    }

    private static final class MaskedPipeline extends RenderPipeline {
        MaskedPipeline(RenderPipeline base, boolean separate) {
            super(Identifier.fromNamespaceAndPath("aurora", base.getLocation().getPath() + "_masked"),
                    shaders(base, separate), base.getShaderDefines(), base.getBindGroupLayouts(),
                    colors(base, separate), base.getDepthStencilState(), base.getPolygonMode(), base.isCull(),
                    base.getVertexFormatBindings().toArray(com.mojang.blaze3d.vertex.VertexFormat[]::new),
                    base.getPrimitiveTopology(), base.pushConstantSize());
        }

        private static Map<ShaderType, Identifier> shaders(RenderPipeline base, boolean separate) {
            var shaders = new EnumMap<ShaderType, Identifier>(ShaderType.class);
            shaders.putAll(base.getShaders());
            shaders.put(ShaderType.FRAGMENT, Identifier.fromNamespaceAndPath("aurora", separate
                    ? "core/masked_glint" : base.getShaders().get(ShaderType.FRAGMENT).getPath() + "_masked_glint"));
            return shaders;
        }

        private static ColorTargetState[] colors(RenderPipeline base, boolean separate) {
            var colors = base.getColorTargetStates().toArray(ColorTargetState[]::new);
            if (separate) colors[0] = new ColorTargetState(java.util.Optional.of(new BlendFunction(
                    BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendFactor.ZERO, BlendFactor.ONE)),
                    colors[0].writeMask());
            return colors;
        }
    }
}
