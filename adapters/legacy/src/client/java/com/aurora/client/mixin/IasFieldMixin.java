package com.aurora.client.mixin;

import com.aurora.client.screen.IasTheme;
import com.aurora.client.ui.component.MaterialSurface;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Paint only the surround. IAS's formatter and native EditBox own every glyph, including masking. */
@Pseudo
@Mixin(targets = "ru.vidtu.ias.screen.PopupBox", remap = false)
public abstract class IasFieldMixin {
    @Inject(method = "extractWidgetRenderState", at = @At("HEAD"))
    private void aurora$well(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
        if (!IasTheme.active()) return;
        EditBox box = (EditBox) (Object) this;
        MaterialSurface.inspectorField(g, box.getX() - 3, box.getY(), box.getWidth() + 6, box.getHeight(), box.isFocused());
    }

    @WrapWithCondition(method = "extractWidgetRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;fill(IIIII)V"))
    private boolean aurora$nativeBorder(GuiGraphicsExtractor g, int x, int y, int right, int bottom, int color) {
        return !IasTheme.active();
    }
}
