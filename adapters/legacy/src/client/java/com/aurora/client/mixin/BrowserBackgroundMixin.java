package com.aurora.client.mixin;

import com.aurora.client.screen.BrowserTheme;
import com.aurora.client.screen.IasTheme;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leave layout, narration, server connections and save management to Minecraft. */
@Mixin(Screen.class)
public abstract class BrowserBackgroundMixin {
    @Inject(method = "extractPanorama", at = @At("HEAD"), cancellable = true)
    private void aurora$menuPanorama(GuiGraphicsExtractor g, float delta, CallbackInfo ci) {
        if (BrowserTheme.menuPanorama(g, (Screen) (Object) this)) ci.cancel();
    }

    @Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
    private void aurora$background(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        Screen screen = (Screen) (Object) this;
        if (IasTheme.active(screen)) {
            com.aurora.client.ui.component.GlassSurface.renderMenuPanorama(screen, g, delta);
            ci.cancel();
            return;
        }
        if (!BrowserTheme.applies(screen)) return;
        BrowserTheme.background(g, screen);
        ci.cancel();
    }
}
