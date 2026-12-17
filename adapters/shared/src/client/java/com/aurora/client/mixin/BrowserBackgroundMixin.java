package com.aurora.client.mixin;

import com.aurora.client.screen.BrowserTheme;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leave layout, narration, server connections and save management to Minecraft. */
@Mixin(Screen.class)
public abstract class BrowserBackgroundMixin {
    @Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
    private void aurora$background(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        Screen screen = (Screen) (Object) this;
        if (!BrowserTheme.applies(screen)) return;
        BrowserTheme.background(g, screen);
        ci.cancel();
    }
}
