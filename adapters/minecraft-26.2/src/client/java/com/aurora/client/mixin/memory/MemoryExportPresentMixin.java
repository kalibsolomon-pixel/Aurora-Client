package com.aurora.client.mixin.memory;

import com.aurora.client.adapter.MemoryExportPreview;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Redirects GUI rendering and swapchain presentation to the window-sized
 * letterboxed preview target while Memory exports at a different size than the
 * OS window (Minecraft 26.2). Harmless alone: acts only during preview presentation.
 */
@Mixin(GameRenderer.class)
public abstract class MemoryExportPresentMixin {
    @Inject(method = "mainRenderTarget", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$previewTarget(CallbackInfoReturnable<RenderTarget> cir) {
        RenderTarget preview = MemoryExportPreview.presentingTarget();
        if (preview != null) cir.setReturnValue(preview);
    }
}
