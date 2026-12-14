package com.aurora.client.util;

import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

/**
 * Overlay-aware decal trims retain vanilla's equal-depth test and armor view offset,
 * without vanilla {@code ARMOR_DECAL_CUTOUT_NO_CULL}'s {@code NO_OVERLAY} define so
 * decal trims actually tint with Hit Color on 26.2 (matching 26.3).
 */
public final class HitColorTrimRenderTypes {
    private HitColorTrimRenderTypes() {}

    public static RenderType decal() { return Holder.DECAL; }

    private static final class Holder {
        private static final RenderPipeline DECAL_PIPELINE = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("aurora", "pipeline/hit_color_trim_decal"))
                .withBindGroupLayout(BindGroupLayouts.SAMPLER1)
                .withShaderDefine("ALPHA_CUTOUT", 0.1F)
                .withShaderDefine("PER_FACE_LIGHTING")
                .withCull(false)
                .withColorTargetState(ColorTargetState.DEFAULT)
                .withDepthStencilState(new DepthStencilState(CompareOp.EQUAL, false))
                .build();

        private static final RenderType DECAL = RenderType.create("aurora_hit_color_trim_decal",
                RenderSetup.builder(DECAL_PIPELINE)
                        .withTexture("Sampler0", Sheets.ARMOR_TRIMS_SHEET)
                        .useLightmap().useOverlay()
                        .setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
                        .affectsCrumbling()
                        .setOutline(RenderSetup.OutlineProperty.AFFECTS_OUTLINE)
                        .createRenderSetup());
    }
}
