package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryExport;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * While Memory exports at a chosen resolution, the camera's perspective
 * projection and culling frustum follow the export dimensions rather than the
 * OS window, so landscape and vertical exports keep exact square pixels and
 * proper frustum bounds. Harmless alone: acts only while an export override is active.
 */
@Mixin(Camera.class)
public abstract class MemoryExportCameraMixin {
    @Redirect(method = {"update", "createProjectionMatrixForCulling"},
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;getWidth()I"))
    private int aurora$memory$exportCameraWidth(Window window) {
        int override = MemoryExport.overrideWidth();
        return override > 0 ? override : window.getWidth();
    }

    @Redirect(method = {"update", "createProjectionMatrixForCulling"},
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;getHeight()I"))
    private int aurora$memory$exportCameraHeight(Window window) {
        int override = MemoryExport.overrideHeight();
        return override > 0 ? override : window.getHeight();
    }
}
