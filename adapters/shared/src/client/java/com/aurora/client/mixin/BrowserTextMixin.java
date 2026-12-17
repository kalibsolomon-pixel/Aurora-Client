package com.aurora.client.mixin;

import com.aurora.client.screen.BrowserTheme;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;

/** Native labels and Aurora widgets share the same flat typography on menu surfaces. */
@Mixin(GuiTextRenderState.class)
public abstract class BrowserTextMixin {
    @ModifyVariable(method = "<init>",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static boolean aurora$menuShadow(boolean shadow) {
        return shadow && !BrowserTheme.flatLabels();
    }
}
