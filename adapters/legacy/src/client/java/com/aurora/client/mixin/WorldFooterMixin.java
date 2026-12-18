package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replace the final embossed separator after Minecraft has painted the active tab. */
@Mixin(CreateWorldScreen.class)
public abstract class WorldFooterMixin {
    @Shadow @Final private HeaderAndFooterLayout layout;

    @Inject(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/layouts/HeaderAndFooterLayout;getFooterHeight()I"), cancellable = true)
    private void aurora$footer(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
        if (!AuroraConfig.get().customTitleScreen) return;
        var screen = (CreateWorldScreen) (Object) this;
        int y = screen.height - layout.getFooterHeight();
        g.fill(0, y - 1, screen.width, y, MaterialSurface.color(ThemeToken.MATERIAL_BORDER));
        ci.cancel();
    }
}
