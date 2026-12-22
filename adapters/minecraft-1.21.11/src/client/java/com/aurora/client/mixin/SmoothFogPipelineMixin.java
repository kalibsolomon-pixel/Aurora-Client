package com.aurora.client.mixin;

import com.aurora.client.render.SmoothFogPipelines;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Smooth Fog's draw half (1.21.11). Priority 1050 ensures it runs after
 * {@link GradientDitherPipelineMixin} so both effects compose in one pass.
 */
@Mixin(targets = "com.mojang.blaze3d.opengl.GlRenderPass", priority = 1050)
public abstract class SmoothFogPipelineMixin {
    @ModifyVariable(method = "setPipeline(Lcom/mojang/blaze3d/pipeline/RenderPipeline;)V", at = @At("HEAD"), argsOnly = true)
    private RenderPipeline aurora$smoothFog(RenderPipeline pipeline) {
        return SmoothFogPipelines.select(pipeline);
    }
}
