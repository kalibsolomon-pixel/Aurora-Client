package com.aurora.client.mixin;

import com.aurora.client.screen.IasTheme;
import com.aurora.client.ui.util.MenuScaleContext;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

/** The picture-in-picture skin renderer ignores the current GUI pose. Convert only its final draw bounds. */
@Mixin(PlayerSkinWidget.class)
public abstract class IasSkinMixin {
    // The first parameter changed model type on 26.2. The scale and rectangle stayed at the same indices.
    @ModifyArgs(method = "extractWidgetRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;skin"))
    private void aurora$preview(Args args) {
        var space = MenuScaleContext.currentSpace();
        if (space == null || space.isIdentity() || !IasTheme.active()) return;
        args.set(2, args.<Float>get(2) * space.factor());
        for (int i = 6; i < 10; i++) args.set(i, Math.round(args.<Integer>get(i) * space.factor()));
    }
}
