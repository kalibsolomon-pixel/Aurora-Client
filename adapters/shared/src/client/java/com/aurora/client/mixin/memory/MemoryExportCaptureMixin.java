package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryExport;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory's video export sizes the main render target to the chosen export
 * resolution, grabs each frame once the world is drawn and before the interface
 * is, and hands a scaled letterboxed preview to the GUI and swapchain when the
 * export size differs from the OS window. The interface's draw call takes
 * different arguments on each version, so {@code render} and
 * {@code GuiRenderer.render} are named without descriptors. Harmless alone:
 * acts only while an export runs (or restores the target once an export ends).
 */
@Mixin(GameRenderer.class)
public abstract class MemoryExportCaptureMixin {
    @Shadow @Final private GameRenderState gameRenderState;

    @Inject(method = "extractWindow", at = @At("TAIL"))
    private void aurora$memory$exportWindowState(CallbackInfo ci) {
        MemoryExport.applyWindowState(gameRenderState.windowRenderState);
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void aurora$memory$exportBeforeRender(CallbackInfo ci) {
        MemoryExport.beforeRender((GameRenderer) (Object) this, gameRenderState.windowRenderState);
    }

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render"))
    private void aurora$memory$exportCapture(CallbackInfo ci) {
        MemoryExport.capture();
        MemoryExport.preparePreview(gameRenderState.windowRenderState);
    }

    /** Exports that record the interface read their frame once it is drawn. */
    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render", shift = At.Shift.AFTER))
    private void aurora$memory$exportCaptureInterface(CallbackInfo ci) {
        MemoryExport.captureAfterInterface();
    }
}
