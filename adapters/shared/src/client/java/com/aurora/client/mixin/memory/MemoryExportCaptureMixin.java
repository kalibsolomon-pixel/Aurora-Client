package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryExport;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory's video export grabs each frame once the world is drawn and before
 * the interface is: the game builds its interface before drawing the world,
 * so this is the one point where the frame holds the world alone. The
 * interface's draw call takes different arguments on each version, so the
 * target names it without them. Harmless alone: it acts only while an
 * export runs.
 */
@Mixin(GameRenderer.class)
public abstract class MemoryExportCaptureMixin {
    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render"))
    private void aurora$memory$exportCapture(CallbackInfo ci) {
        MemoryExport.capture();
    }
}
