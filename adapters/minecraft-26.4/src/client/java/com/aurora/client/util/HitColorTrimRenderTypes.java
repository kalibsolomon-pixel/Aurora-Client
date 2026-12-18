package com.aurora.client.util;

import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.resources.Identifier;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;

/** Native armor lighting, glint and decal depth, with the hurt-overlay sampler enabled. */
public final class HitColorTrimRenderTypes {
    private HitColorTrimRenderTypes() {}
    private record Key(Identifier texture, boolean decal, boolean glint) {}
    private static final Map<Key, RenderType> TYPES = new HashMap<>();

    public static RenderType armor(Identifier texture, boolean glint) { return type(new Key(texture, false, glint)); }
    public static RenderType trim(Identifier texture, boolean decal) { return type(new Key(texture, decal, false)); }

    private static RenderType type(Key key) {
        return TYPES.computeIfAbsent(key, k -> {
            var builder = RenderSetup.nonOitBuilder(k.decal ? Pipelines.DECAL : k.glint ? Pipelines.GLINT : Pipelines.ARMOR)
                    .withTexture("Sampler0", k.texture).useLightmap().useOverlay()
                    .setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
                    .affectsCrumbling().setOutline(RenderSetup.OutlineProperty.AFFECTS_OUTLINE);
            if (k.glint) builder.withTexture("GlintSampler", ItemFeatureRenderer.ENCHANTED_GLINT_ARMOR)
                    .setTextureTransform(TextureTransform.ARMOR_ENTITY_GLINT_TEXTURING);
            return RenderType.create("aurora_hit_color_armor", builder.createRenderSetup());
        });
    }

    private static RenderPipeline pipeline(String name, boolean decal, boolean glint) {
        var variant = decal ? EntityRenderPipelineVariant.ARMOR_DECAL_CUTOUT_NO_CULL
                : glint ? EntityRenderPipelineVariant.ARMOR_CUTOUT_NO_CULL_GLINT : EntityRenderPipelineVariant.ARMOR_CUTOUT_NO_CULL;
        var base = RenderPipelines.entity(new RenderPipelines.EntityParameters(variant, null));
        var defines = base.getShaderDefines();
        var flags = new java.util.HashSet<>(defines.flags());
        flags.remove("NO_OVERLAY");
        var layouts = new java.util.ArrayList<>(base.getBindGroupLayouts());
        if (!layouts.contains(BindGroupLayouts.SAMPLER1)) layouts.add(BindGroupLayouts.SAMPLER1);
        return new RenderPipeline(Identifier.fromNamespaceAndPath("aurora", "pipeline/hit_color_" + name),
                base.getShaders(), new net.minecraft.client.renderer.ShaderDefines(defines.values(), flags), layouts,
                base.getColorTargetStates().toArray(ColorTargetState[]::new), base.getDepthStencilState(),
                base.getPolygonMode(), base.isCull(), base.getVertexFormatBindings().toArray(com.mojang.blaze3d.vertex.VertexFormat[]::new),
                base.getPrimitiveTopology(), base.pushConstantSize()) {};
    }

    private static final class Pipelines {
        static final RenderPipeline ARMOR = pipeline("armor", false, false);
        static final RenderPipeline DECAL = pipeline("trim_decal", true, false);
        static final RenderPipeline GLINT = pipeline("armor_glint", false, true);
    }
}
