package com.aurora.client.mixin;

import com.aurora.client.screen.WindowModes;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Restore the user's regular bounds before vanilla saves them for F11. */
@Mixin(Window.class)
public class WindowMixin {
    @Inject(method = "updateFullscreenIfChanged", at = @At("HEAD"))
    private void aurora$beforeFullscreen(CallbackInfo ci) {
        if (WindowModes.active() && Minecraft.getInstance().options.fullscreen().get()) WindowModes.restore();
    }
}
