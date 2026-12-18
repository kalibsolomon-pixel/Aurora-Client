package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.screen.BrowserTheme;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.ManageServerScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep native widgets, validation, narration and callbacks. Position the fields and their
 * labels together so the form stays centered even at very low GUI scales. */
@Mixin({ManageServerScreen.class, DirectJoinServerScreen.class})
public abstract class ServerFormMixin extends Screen {
    protected ServerFormMixin(Component title) {
        super(title);
    }

    @Inject(method = "init()V", at = @At("TAIL"))
    private void aurora$placeForm(CallbackInfo ci) {
        if (!BrowserTheme.applies(this)) return;
        int y = height / 2;
        int fieldY = y - ((Object) this instanceof ManageServerScreen ? 60 : 26);
        int actionY = y + ((Object) this instanceof ManageServerScreen ? 45 : 12);
        for (var child : children()) {
            if (child instanceof EditBox field) {
                field.setY(fieldY);
                fieldY += 38;
            } else if (child instanceof CycleButton<?> cycle) {
                cycle.setY(y + 8);
            } else if (child instanceof AbstractButton button) {
                button.setY(actionY);
                actionY += 25;
            }
        }
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void aurora$renderForm(GuiGraphicsExtractor g, CallbackInfo ci) {
        int mx = g.mouseX(), my = g.mouseY();
        float delta = g.partialTicks();
        if (!BrowserTheme.applies(this)) return;
        super.extractRenderState(g);
        int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int muted = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        int titleY = height / 2 - ((Object) this instanceof ManageServerScreen ? 89 : 56);
        AuroraFontRenderer.drawCentered(g, font, title.getString(), width / 2, titleY, ink);
        for (var child : children()) {
            if (child instanceof EditBox field) {
                g.text(font, field.getMessage(), field.getX(), field.getY() - 10, muted, false);
                NativeGui.render(field, g, mx, my, delta);
            }
        }
        ci.cancel();
    }
}
