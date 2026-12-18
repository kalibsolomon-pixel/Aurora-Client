package com.aurora.client.util;

import com.aurora.client.config.AuroraConfig;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.*;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** A mask substitution must retain native depth, vertex bindings and every OIT phase. */
class GlintPipelineTest {
    private static RenderPipeline armor(EntityRenderPipelineVariant variant) {
        return RenderPipelines.entity(new RenderPipelines.EntityParameters(variant, null));
    }

    @Test void hurtArmorRetainsVanillaLightingGlintAndDecalDepth() throws ReflectiveOperationException {
        var field = net.minecraft.client.renderer.rendertype.RenderType.class.getDeclaredField("nonOitPipeline");
        field.setAccessible(true);
        var texture = Identifier.fromNamespaceAndPath("minecraft", "test_armor");
        RenderPipeline[] nativePipelines = {armor(EntityRenderPipelineVariant.ARMOR_CUTOUT_NO_CULL),
                armor(EntityRenderPipelineVariant.ARMOR_CUTOUT_NO_CULL_GLINT), armor(EntityRenderPipelineVariant.ARMOR_DECAL_CUTOUT_NO_CULL)};
        RenderPipeline[] tintedPipelines = {(RenderPipeline) field.get(HitColorTrimRenderTypes.armor(texture, false)),
                (RenderPipeline) field.get(HitColorTrimRenderTypes.armor(texture, true)), (RenderPipeline) field.get(HitColorTrimRenderTypes.trim(texture, true))};
        for (int i = 0; i < nativePipelines.length; i++) {
            var original = nativePipelines[i];
            var tinted = tintedPipelines[i];
            assertFalse(tinted.getShaderDefines().flags().contains("NO_OVERLAY"));
            assertTrue(tinted.getShaderDefines().flags().contains("PER_FACE_LIGHTING"));
            assertEquals(original.getShaderDefines().flags().contains("GLINT"), tinted.getShaderDefines().flags().contains("GLINT"));
            assertEquals(original.getShaders(), tinted.getShaders());
            assertEquals(original.getDepthStencilState(), tinted.getDepthStencilState());
            assertEquals(original.getColorTargetStates(), tinted.getColorTargetStates());
            assertEquals(original.getVertexFormatBindings(), tinted.getVertexFormatBindings());
            assertEquals(original.getPrimitiveTopology(), tinted.getPrimitiveTopology());
            assertEquals(original.isCull(), tinted.isCull());
        }
    }

    @Test void combinedGlintPreservesNativeStateAndFeatureGates() {
        AuroraConfig cfg = AuroraConfig.get();
        boolean enabled = cfg.glintColorEnabled, alternative = cfg.glintColorAlternative,
                armor = cfg.glintColorTintArmor;
        try {
            var original = new PreparedRenderType("item", stage -> RenderPipelines.item(new RenderPipelines.ItemParameters(
                    ItemRenderPipelineVariant.TRANSLUCENT_GLINT, stage)), null, List.of());
            cfg.glintColorEnabled = false;
            cfg.glintColorAlternative = true;
            assertSame(original, GlintRenderTypes.alternative(original));
            cfg.glintColorEnabled = true;
            cfg.glintColorAlternative = false;
            assertSame(original, GlintRenderTypes.alternative(original));
            cfg.glintColorAlternative = true;
            var masked = GlintRenderTypes.alternative(original);
            preserved(original.pipelineProvider().apply(null), masked.pipelineProvider().apply(null));
            assertSame(original.textures(), masked.textures());
            assertSame(masked.pipelineProvider().apply(null), GlintRenderTypes.alternative(original).pipelineProvider().apply(null), "Reuse pipelines per frame");
            for (var stage : OitStage.values()) {
                preserved(original.pipelineProvider().apply(stage), masked.pipelineProvider().apply(stage));
                assertSame(masked.pipelineProvider().apply(stage), GlintRenderTypes.alternative(original).pipelineProvider().apply(stage));
            }
            var armorType = new PreparedRenderType("armor", stage -> armor(EntityRenderPipelineVariant.ARMOR_CUTOUT_NO_CULL_GLINT),
                    null, List.of());
            cfg.glintColorTintArmor = false;
            assertSame(armorType, GlintRenderTypes.alternative(armorType));
            cfg.glintColorTintArmor = true;
            preserved(armorType.pipelineProvider().apply(null), GlintRenderTypes.alternative(armorType).pipelineProvider().apply(null));
        } finally {
            cfg.glintColorEnabled = enabled;
            cfg.glintColorAlternative = alternative;
            cfg.glintColorTintArmor = armor;
        }
    }

    private static void preserved(RenderPipeline original, RenderPipeline masked) {
        assertEquals(original.getShaderDefines(), masked.getShaderDefines());
        assertEquals(original.getColorTargetStates(), masked.getColorTargetStates());
        assertEquals(original.getDepthStencilState(), masked.getDepthStencilState());
        assertEquals(original.getBindGroupLayouts(), masked.getBindGroupLayouts());
        assertEquals(original.getVertexFormatBindings(), masked.getVertexFormatBindings());
        assertEquals(original.getPrimitiveTopology(), masked.getPrimitiveTopology());
        assertEquals(original.getPolygonMode(), masked.getPolygonMode());
        assertEquals(original.isCull(), masked.isCull());
        assertEquals(original.pushConstantSize(), masked.pushConstantSize());
        assertEquals(original.getShaders().get(ShaderType.VERTEX), masked.getShaders().get(ShaderType.VERTEX));
        if (original.getShaderDefines().flags().contains("GLINT")) {
            assertEquals("aurora", masked.getShaders().get(ShaderType.FRAGMENT).getNamespace());
        }
    }
}
