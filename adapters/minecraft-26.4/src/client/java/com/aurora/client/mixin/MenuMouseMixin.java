package com.aurora.client.mixin;

import com.aurora.client.ui.util.MenuScaleContext;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** 26.4 reads the pointer from the extractor, including during deferred tooltip extraction. */
@Mixin(GuiGraphicsExtractor.class)
abstract class MenuMouseMixin {
    @ModifyReturnValue(method = {"mouseX", "mouseY"}, at = @At("RETURN"))
    private int aurora$menuCoordinate(int value) {
        var space = MenuScaleContext.currentSpace();
        return value < 0 || space == null || space.isIdentity() ? value : space.toAuroraInt(value);
    }
}
