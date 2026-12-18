package com.aurora.client.mixin;

import com.aurora.client.screen.IasTheme;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

/** Keep the original face, active-account colors, movement controls and security indicators. */
@Pseudo
@Mixin(targets = "ru.vidtu.ias.screen.AccountEntry", remap = false)
public abstract class IasEntryMixin {
    // The pipeline type varies between adapters. Both warning and reorder sprites use the same bounds.
    @ModifyArgs(method = "extractContent", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite"))
    private void aurora$centerSprite(Args args) {
        if (!IasTheme.active()) return;
        LayoutElement row = (LayoutElement) this;
        args.set(3, row.getY() + (row.getHeight() - 2 - args.<Integer>get(5)) / 2);
        // IAS hit-tests arrows from the row right, but draws from the two-pixel content inset.
        if (args.<Integer>get(4) == 11) args.set(2, args.<Integer>get(2) + 2);
    }

    @WrapOperation(method = "extractContent", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/PlayerFaceExtractor;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/entity/player/PlayerSkin;III)V"))
    private void aurora$portrait(GuiGraphicsExtractor g, PlayerSkin skin, int x, int y, int size, Operation<Void> original) {
        if (IasTheme.active()) original.call(g, skin, x + 3, y + 1, 16);
        else original.call(g, skin, x, y, size);
    }

    @WrapOperation(method = "extractContent", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V"))
    private void aurora$label(GuiGraphicsExtractor g, Font font, String name, int x, int y, int color, Operation<Void> original) {
        if (!IasTheme.active()) {
            original.call(g, font, name, x, y, color);
            return;
        }
        LayoutElement row = (LayoutElement) this;
        String fitted = AuroraFontRenderer.ellipsize(font, name, row.getWidth() - 64, 0);
        g.text(font, fitted, x + 15, AuroraFontRenderer.textY(font, y, 18),
                color == -1 ? MaterialSurface.color(ThemeToken.ON_BACKGROUND) : color, false);
    }
}
