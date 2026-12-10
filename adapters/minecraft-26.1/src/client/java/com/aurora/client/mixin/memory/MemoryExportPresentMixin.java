package com.aurora.client.mixin.memory;

import com.aurora.client.adapter.MemoryExportPreview;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Redirects GUI rendering and screen presentation to the window-sized
 * letterboxed preview target while Memory exports at a different size than the
 * OS window (Minecraft 26.1.2). Harmless alone: acts only during preview presentation.
 */
@Mixin(Minecraft.class)
public abstract class MemoryExportPresentMixin {
    @Inject(method = "getMainRenderTarget", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$previewTarget(CallbackInfoReturnable<RenderTarget> cir) {
        RenderTarget preview = MemoryExportPreview.presentingTarget();
        if (preview != null) cir.setReturnValue(preview);
    }

    @Redirect(method = "renderFrame",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;blitToScreen()V"))
    private void aurora$memory$presentPreview(RenderTarget target) {
        RenderTarget preview = MemoryExportPreview.presentingTarget();
        (preview != null ? preview : target).blitToScreen();
    }

    @Inject(method = "renderFrame", at = @At("RETURN"))
    private void aurora$memory$endPreview(CallbackInfo ci) {
        MemoryExportPreview.endPresent();
    }
}
