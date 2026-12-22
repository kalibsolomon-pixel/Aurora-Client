package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryExport;
import com.aurora.client.adapter.MemoryExportPreview;
import com.aurora.client.adapter.NativeUi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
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
    // The 1.21.11 window has no extracted state. The client owns the main target.
    @Inject(method = "render", at = @At("HEAD"))
    private void aurora$memory$exportBeforeRender(CallbackInfo ci) {
        if (!MemoryExport.beginFrame()) return;
        Minecraft mc = Minecraft.getInstance();
        int width = MemoryExport.overrideWidth() > 0 ? MemoryExport.overrideWidth() : mc.getWindow().getWidth();
        int height = MemoryExport.overrideHeight() > 0 ? MemoryExport.overrideHeight() : mc.getWindow().getHeight();
        var main = NativeUi.mainTarget(mc);
        if (width > 0 && height > 0 && (main.width != width || main.height != height)) {
            main.resize(width, height);
            mc.gameRenderer.resize(width, height);
        }
    }

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"))
    private void aurora$memory$exportCapture(CallbackInfo ci) {
        MemoryExport.capture();
        if (MemoryExport.needsPreview()) {
            Minecraft mc = Minecraft.getInstance();
            MemoryExportPreview.beginPreview(mc, NativeUi.mainTarget(mc));
        }
    }

    /** Exports that record the interface read their frame once it is drawn. */
    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V", shift = At.Shift.AFTER))
    private void aurora$memory$exportCaptureInterface(CallbackInfo ci) {
        MemoryExport.captureAfterInterface();
    }
}
