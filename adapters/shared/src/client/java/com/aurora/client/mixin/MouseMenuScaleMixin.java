package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.ui.util.MenuScale;
import com.aurora.client.ui.util.MenuScaleContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

/**
 * Converts pointer coordinates and drag deltas from Minecraft GUI units into Aurora units once,
 * where {@link MouseHandler} dispatches them to a menu-scaled Aurora screen (ADR 0011).
 *
 * <p>Fail-soft (ADR 0004): if this mixin fails to apply, {@link MenuScaleContext#mixinsHealthy()}
 * reports false and windowed screens fall back to {@code k = 1}.
 */
@Mixin(MouseHandler.class)
public abstract class MouseMenuScaleMixin {

    @Shadow @Final private Minecraft minecraft;

    @Unique
    private MenuScale.Space aurora$activeSpace() {
        Screen screen = NativeUi.screen(this.minecraft);
        if (!MenuScaleContext.appliesTo(screen)) return null;
        MenuScale.Space space = MenuScaleContext.resolveCurrent();
        return space.isIdentity() ? null : space;
    }

    @Unique
    private MouseButtonEvent aurora$scaleEvent(MouseButtonEvent event) {
        MenuScale.Space space = aurora$activeSpace();
        if (space == null) return event;
        return new MouseButtonEvent(space.toAurora(event.x()), space.toAurora(event.y()), event.buttonInfo());
    }

    @ModifyArg(method = "onButton",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z"),
            index = 0, require = 0)
    private MouseButtonEvent aurora$scaleClick(MouseButtonEvent event) {
        return aurora$scaleEvent(event);
    }

    @ModifyArg(method = "onButton",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;mouseReleased(Lnet/minecraft/client/input/MouseButtonEvent;)Z"),
            index = 0, require = 0)
    private MouseButtonEvent aurora$scaleRelease(MouseButtonEvent event) {
        return aurora$scaleEvent(event);
    }

    @ModifyArgs(method = "onScroll",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;mouseScrolled(DDDD)Z"),
            require = 0)
    private void aurora$scaleScroll(Args args) {
        MenuScale.Space space = aurora$activeSpace();
        if (space == null) return;
        args.set(0, space.toAurora((Double) args.get(0)));
        args.set(1, space.toAurora((Double) args.get(1)));
    }

    @ModifyArgs(method = "handleAccumulatedMovement",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;mouseMoved(DD)V"),
            require = 0)
    private void aurora$scaleMove(Args args) {
        MenuScale.Space space = aurora$activeSpace();
        if (space == null) return;
        args.set(0, space.toAurora((Double) args.get(0)));
        args.set(1, space.toAurora((Double) args.get(1)));
    }

    @ModifyArgs(method = "handleAccumulatedMovement",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;mouseDragged(Lnet/minecraft/client/input/MouseButtonEvent;DD)Z"),
            require = 0)
    private void aurora$scaleDrag(Args args) {
        MenuScale.Space space = aurora$activeSpace();
        if (space == null) return;
        MouseButtonEvent event = args.get(0);
        args.set(0, new MouseButtonEvent(space.toAurora(event.x()), space.toAurora(event.y()), event.buttonInfo()));
        args.set(1, space.toAurora((Double) args.get(1)));
        args.set(2, space.toAurora((Double) args.get(2)));
    }
}
