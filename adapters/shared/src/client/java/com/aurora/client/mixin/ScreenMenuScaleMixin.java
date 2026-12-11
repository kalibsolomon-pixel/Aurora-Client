package com.aurora.client.mixin;

import com.aurora.client.ui.util.MenuScale;
import com.aurora.client.ui.util.MenuScaleContext;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

/**
 * Gives windowed Aurora screens their own coordinate space (Aurora units) scaled by Menu size
 * (ADR 0011):
 * <ul>
 *   <li>{@code init(int, int)} and {@code resize(int, int)} receive Aurora-unit dimensions so
 *       every windowed host's layout runs in Aurora units.</li>
 *   <li>{@code extractBackground} runs in Minecraft's GUI units (so menu panoramas and fallback
 *       backdrops fill the screen untouched), then a single uniform pose scale {@code k = menuScale / guiScale}
 *       wraps {@code extractRenderState} and {@code extractDeferredElements}, with mouse coordinates
 *       converted once from GUI units to Aurora units.</li>
 * </ul>
 *
 * <p>Fail-soft (ADR 0004): if this mixin or {@code MouseMenuScaleMixin} fails to apply,
 * {@link MenuScaleContext#appliesTo(Screen)} returns {@code false} and screens draw at {@code k = 1}.
 */
@Mixin(Screen.class)
public abstract class ScreenMenuScaleMixin {

    @Shadow public int width;
    @Shadow public int height;

    @Unique private boolean aurora$setupMenuScaled;
    @Unique private MenuScale.Space aurora$renderSpace;
    @Unique private boolean aurora$bgSwapped;
    @Unique private int aurora$savedAuroraW;
    @Unique private int aurora$savedAuroraH;
    @Unique private boolean aurora$posePushed;
    @Unique private boolean aurora$contextEntered;

    @ModifyVariable(method = {"init(II)V", "resize(II)V"}, at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private int aurora$menuScaleInitWidth(int originalWidth) {
        Screen self = (Screen) (Object) this;
        if (!MenuScaleContext.appliesTo(self)) return originalWidth;
        return MenuScaleContext.resolveCurrent().auroraWidth();
    }

    @ModifyVariable(method = {"init(II)V", "resize(II)V"}, at = @At("HEAD"), argsOnly = true, ordinal = 1, require = 0)
    private int aurora$menuScaleInitHeight(int originalHeight) {
        Screen self = (Screen) (Object) this;
        if (!MenuScaleContext.appliesTo(self)) return originalHeight;
        return MenuScaleContext.resolveCurrent().auroraHeight();
    }

    @Inject(method = {"init(II)V", "resize(II)V"}, at = @At("HEAD"), require = 0)
    private void aurora$enterSetupMenuScale(int width, int height, CallbackInfo ci) {
        Screen self = (Screen) (Object) this;
        if (!aurora$setupMenuScaled && MenuScaleContext.appliesTo(self)) {
            MenuScaleContext.enter(MenuScaleContext.resolveCurrent());
            aurora$setupMenuScaled = true;
        }
    }

    @Inject(method = {"init(II)V", "resize(II)V"}, at = @At("RETURN"), require = 0)
    private void aurora$exitSetupMenuScale(int width, int height, CallbackInfo ci) {
        if (aurora$setupMenuScaled) {
            aurora$setupMenuScaled = false;
            MenuScaleContext.exit();
        }
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
            at = @At("HEAD"), require = 0)
    private void aurora$beforeBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta,
                                         CallbackInfo ci) {
        Screen self = (Screen) (Object) this;
        aurora$renderSpace = null;
        aurora$bgSwapped = false;
        aurora$posePushed = false;
        aurora$contextEntered = false;
        if (!MenuScaleContext.appliesTo(self)) return;

        MenuScale.Space space = MenuScaleContext.resolveCurrent();
        if (this.width != space.auroraWidth() || this.height != space.auroraHeight()) {
            self.resize(space.guiWidth(), space.guiHeight());
        }
        aurora$renderSpace = space;
        aurora$savedAuroraW = this.width;
        aurora$savedAuroraH = this.height;
        // Backdrop (menu panorama / vanilla fallback) renders in Minecraft GUI units.
        this.width = space.guiWidth();
        this.height = space.guiHeight();
        aurora$bgSwapped = true;
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V"),
            require = 0)
    private void aurora$beforeContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta,
                                      CallbackInfo ci) {
        if (aurora$bgSwapped) {
            this.width = aurora$savedAuroraW;
            this.height = aurora$savedAuroraH;
            aurora$bgSwapped = false;
        }
        MenuScale.Space space = aurora$renderSpace;
        if (space == null) return;
        MenuScaleContext.enter(space);
        aurora$contextEntered = true;
        if (!space.isIdentity()) {
            graphics.pose().pushMatrix();
            graphics.pose().scale(space.factor(), space.factor());
            aurora$posePushed = true;
        }
    }

    @ModifyArgs(method = "extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V"),
            require = 0)
    private void aurora$scaleRenderMouse(Args args) {
        MenuScale.Space space = aurora$renderSpace;
        if (space == null || space.isIdentity()) return;
        args.set(1, space.toAuroraInt((Integer) args.get(1)));
        args.set(2, space.toAuroraInt((Integer) args.get(2)));
    }

    @ModifyArgs(method = "extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;extractDeferredElements(IIF)V"),
            require = 0)
    private void aurora$scaleDeferredMouse(Args args) {
        MenuScale.Space space = aurora$renderSpace;
        if (space == null || space.isIdentity()) return;
        args.set(0, space.toAuroraInt((Integer) args.get(0)));
        args.set(1, space.toAuroraInt((Integer) args.get(1)));
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
            at = @At("RETURN"), require = 0)
    private void aurora$afterContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta,
                                     CallbackInfo ci) {
        if (aurora$bgSwapped) {
            this.width = aurora$savedAuroraW;
            this.height = aurora$savedAuroraH;
            aurora$bgSwapped = false;
        }
        if (aurora$posePushed) {
            graphics.pose().popMatrix();
            aurora$posePushed = false;
        }
        if (aurora$contextEntered) {
            MenuScaleContext.exit();
            aurora$contextEntered = false;
        }
        aurora$renderSpace = null;
    }
}
