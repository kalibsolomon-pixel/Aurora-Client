package com.aurora.client.mixin;

import com.aurora.client.screen.IasTheme;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.ListStateView;
import com.aurora.client.ui.util.WordWrap;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.MultiLineLabel;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep IAS's own screen lifecycle, including its status messages and security prompts. */
@Pseudo
@Mixin(targets = {
        "ru.vidtu.ias.screen.AccountScreen", "ru.vidtu.ias.screen.ConfigScreen",
        "ru.vidtu.ias.screen.AddPopupScreen", "ru.vidtu.ias.screen.DeletePopupScreen",
        "ru.vidtu.ias.screen.OfflinePopupScreen", "ru.vidtu.ias.screen.LoginPopupScreen",
        "ru.vidtu.ias.screen.MicrosoftPopupScreen", "ru.vidtu.ias.screen.MicrosoftCryptPopupScreen"
}, remap = false)
public abstract class IasScreenMixin implements IasTheme.Host {
    @Unique private IasTheme aurora$window;

    @Inject(method = "init()V", at = @At("RETURN"))
    private void aurora$layout(CallbackInfo ci) {
        aurora$window = unifiedTheme() ? new IasTheme((Screen) (Object) this) : null;
    }

    // Fit the localized confirmation in the wider dialog without splitting long names.
    @WrapOperation(method = "init()V", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/MultiLineLabel;create(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;I)Lnet/minecraft/client/gui/components/MultiLineLabel;"))
    private MultiLineLabel aurora$confirmation(Font font, Component message, int width, Operation<MultiLineLabel> original) {
        if (!unifiedTheme() || !"ias.delete.confirm".equals(IasTheme.key(message))) return original.call(font, message, width);
        var lines = WordWrap.lines(message.getString(), 200, 5, font::width);
        return MultiLineLabel.create(font, lines.stream().map(Component::literal).toArray(Component[]::new));
    }

    // Only dialogs override this method. Avoid recursing into another menu-scaled glass pass.
    @Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true, require = 0)
    private void aurora$dialogBackdrop(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
        if (aurora$window == null || !unifiedTheme()) return;
        GlassSurface.renderMenuPanorama((Screen) (Object) this, g, delta);
        ci.cancel();
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void aurora$paintWindow(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
        if (aurora$window != null && unifiedTheme()) aurora$window.paint((Screen) (Object) this, g);
    }

    // Undo IAS's half-size tip pose for legibility. Keep its own localized warning and line breaks.
    @WrapOperation(method = "extractRenderState", require = 0, at = @At(value = "INVOKE", ordinal = 0,
            target = "Lru/vidtu/ias/platform/IStonecutter;renderMultilineLabelCentered(Lnet/minecraft/client/gui/components/MultiLineLabel;Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V"))
    private void aurora$passwordTip(MultiLineLabel label, GuiGraphicsExtractor g, int x, int y, Operation<Void> original) {
        if (aurora$window == null || !unifiedTheme() || !aurora$window.login()) {
            original.call(label, g, x, y);
            return;
        }
        g.pose().pushMatrix();
        try {
            g.pose().scale(2f, 2f);
            original.call(label, g, x / 2, y / 2 + 2);
        } finally {
            g.pose().popMatrix();
        }
    }

    // Only the two authentication screens check the error state, and only outside password entry.
    @ModifyExpressionValue(method = "extractRenderState", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/lang/Float;isFinite(F)Z"))
    private boolean aurora$progress(boolean error, GuiGraphicsExtractor g) {
        if (!error && aurora$window != null && unifiedTheme()) {
            Screen screen = (Screen) (Object) this;
            ListStateView.drawSpinner(g, screen.width / 2, screen.height / 2 - 54);
        }
        return error;
    }

    @WrapWithCondition(method = "extractRenderState", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V"))
    private boolean aurora$nativeHeading(GuiGraphicsExtractor g, Font font, Component title, int x, int y, int color) {
        return aurora$window == null || !unifiedTheme();
    }
}
