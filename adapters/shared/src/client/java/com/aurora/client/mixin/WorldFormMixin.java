package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.tabs.GridLayoutTab;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Align native children on tab changes and resizes, before hit testing or painting. */
@Mixin(GridLayoutTab.class)
public abstract class WorldFormMixin {
    @Shadow @Final protected GridLayout layout;

    @Inject(method = "doLayout", at = @At("TAIL"))
    private void aurora$worldForm(ScreenRectangle area, CallbackInfo ci) {
        if (!AuroraConfig.get().customTitleScreen
                || !(NativeUi.screen(Minecraft.getInstance()) instanceof CreateWorldScreen)) return;
        // Keep the native tab anchor. Only the width and the left inset need correcting.
        if (layout.getWidth() != 310) return;
        layout.visitWidgets(widget -> {
            if (widget instanceof EditBox && widget.getWidth() == 308) widget.setWidth(310);
            if (widget instanceof StringWidget
                    && widget.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text) {
                if ("selectWorld.mapFeatures".equals(text.getKey()) || "selectWorld.bonusItems".equals(text.getKey())) {
                    widget.setX(layout.getX() + 8);
                    widget.setMessage(widget.getMessage().copy().withColor(MaterialSurface.color(ThemeToken.ON_BACKGROUND)));
                } else if ("selectWorld.enterSeed".equals(text.getKey())) {
                    widget.setMessage(widget.getMessage().copy().withColor(MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY)));
                }
            }
        });
    }
}
