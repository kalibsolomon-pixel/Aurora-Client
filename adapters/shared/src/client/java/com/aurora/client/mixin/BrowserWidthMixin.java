package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.BrowserTheme;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Leave a gutter for the scrollbar inside the footer-width panel. */
@Mixin({ServerSelectionList.class, WorldSelectionList.class})
public abstract class BrowserWidthMixin {
    @Inject(method = "getRowWidth", at = @At("HEAD"), cancellable = true)
    private void aurora$rowWidth(CallbackInfoReturnable<Integer> cir) {
        if (AuroraConfig.get().customTitleScreen)
            cir.setReturnValue(BrowserTheme.LIST_WIDTH - 24);
    }
}
