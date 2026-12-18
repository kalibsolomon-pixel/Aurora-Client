package com.aurora.client.mixin.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.memory.MemoryExport;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.memory.MemoryViewerScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While a Memory clip plays, Esc opens the viewer's controls instead of the
 * pause menu, whose Disconnect and Open to LAN have no meaning there.
 * While a video export runs, Esc cancels it, and losing the window's focus
 * (which also asks to pause) does nothing, so the export carries on.
 * Vanilla keys that would open a screen with nothing to show in a clip
 * (chat on T, which the viewer uses to pick a target; social interactions,
 * advancements, the inventory, saved hotbars on C, the viewer's camera key)
 * are swallowed while a clip plays.
 * Harmless alone: it acts only while the viewer is open.
 */
@Mixin(Minecraft.class)
public abstract class MemoryPauseMixin {
    @Inject(method = "pauseGame", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$controls(boolean suppressMenu, CallbackInfo ci) {
        if (!MemoryViewer.watching()) return;
        ci.cancel();
        Minecraft mc = (Minecraft) (Object) this;
        if (MemoryExport.active()) {
            if (mc.isWindowActive()) MemoryExport.cancel();
            return;
        }
        if (NativeUi.screen(mc) == null) NativeUi.setScreen(mc, new MemoryViewerScreen());
    }

    @Inject(method = "handleKeybinds", at = @At("HEAD"))
    private void aurora$memory$keys(CallbackInfo ci) {
        if (!MemoryViewer.watching()) return;
        Options options = ((Minecraft) (Object) this).options;
        for (KeyMapping key : new KeyMapping[]{options.keyChat, options.keyCommand, options.keySocialInteractions,
                options.keyAdvancements, options.keyInventory, options.keySaveHotbarActivator, options.keyLoadHotbarActivator}) {
            while (key.consumeClick()) {
                // Dropped: the viewer's own keys handle these presses.
            }
        }
    }
}
