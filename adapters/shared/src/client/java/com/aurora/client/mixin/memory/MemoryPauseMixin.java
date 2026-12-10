package com.aurora.client.mixin.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.memory.MemoryViewerScreen;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While a Memory clip plays, Esc opens the viewer's controls instead of the
 * pause menu, whose Disconnect and Open to LAN have no meaning there.
 * Harmless alone: it acts only while the viewer is open.
 */
@Mixin(Minecraft.class)
public abstract class MemoryPauseMixin {
    @Inject(method = "pauseGame", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$controls(boolean suppressMenu, CallbackInfo ci) {
        if (!MemoryViewer.watching()) return;
        ci.cancel();
        Minecraft mc = (Minecraft) (Object) this;
        if (NativeUi.screen(mc) == null) NativeUi.setScreen(mc, new MemoryViewerScreen());
    }
}
