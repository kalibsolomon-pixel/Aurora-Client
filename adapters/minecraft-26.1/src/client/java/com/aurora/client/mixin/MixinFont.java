package com.aurora.client.mixin;

import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.FontHook;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Font.class, priority = 1500)
public abstract class MixinFont {

    @Inject(method = "drawInBatch(Ljava/lang/String;FFIZLorg/joml/Matrix4fc;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/gui/Font$DisplayMode;II)V",
            at = @At("HEAD"), cancellable = true)
    private void drawInBatchStringIntercept(String text, float x, float y, int color, boolean dropShadow,
                                            org.joml.Matrix4fc matrix, net.minecraft.client.renderer.MultiBufferSource bufferSource,
                                            net.minecraft.client.gui.Font.DisplayMode displayMode, int backgroundColor, int light, CallbackInfo ci) {
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style != null && text != null) {
            ((Font) (Object) this).drawInBatch(AuroraFontRenderer.styledLiteral(text, style),
                    x, y, color, dropShadow, matrix, bufferSource, displayMode, backgroundColor, light);
            ci.cancel();
        }
    }

    @ModifyVariable(method = "drawInBatch(Lnet/minecraft/network/chat/Component;FFIZLorg/joml/Matrix4fc;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/gui/Font$DisplayMode;II)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Component modifyDrawInBatchComponent(Component component) {
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style != null && component != null && component.getStyle().getFont() == AuroraFontRenderer.DEFAULT_FONT) {
            return AuroraFontRenderer.styledCopy(component, style);
        }
        return component;
    }

    @ModifyVariable(method = "drawInBatch(Lnet/minecraft/util/FormattedCharSequence;FFIZLorg/joml/Matrix4fc;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/gui/Font$DisplayMode;II)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private FormattedCharSequence modifyDrawInBatchSequence(FormattedCharSequence text) {
        return FontHook.modifySequence(text);
    }

    @Inject(method = "prepareText(Ljava/lang/String;FFIZI)Lnet/minecraft/client/gui/Font$PreparedText;",
            at = @At("HEAD"), cancellable = true)
    private void prepareTextStringIntercept(String text, float x, float y, int color, boolean dropShadow, int light,
                                            CallbackInfoReturnable<Font.PreparedText> cir) {
        Font.PreparedText prepared = FontHook.prepareTextString((Font) (Object) this, text, x, y, color, dropShadow, light);
        if (prepared != null) cir.setReturnValue(prepared);
    }

    @ModifyVariable(method = "prepareText(Lnet/minecraft/util/FormattedCharSequence;FFIZZI)Lnet/minecraft/client/gui/Font$PreparedText;",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private FormattedCharSequence modifyPrepareTextSequence(FormattedCharSequence sequence) {
        return FontHook.modifySequence(sequence);
    }

    @Inject(method = "width(Ljava/lang/String;)I", at = @At("HEAD"), cancellable = true)
    private void aurora$widthString(String text, CallbackInfoReturnable<Integer> cir) {
        int w = FontHook.widthString((Font) (Object) this, text);
        if (w >= 0) cir.setReturnValue(w);
    }

    @Inject(method = "width(Lnet/minecraft/util/FormattedCharSequence;)I", at = @At("HEAD"), cancellable = true)
    private void aurora$widthCharSequence(FormattedCharSequence text, CallbackInfoReturnable<Integer> cir) {
        int w = FontHook.widthCharSequence((Font) (Object) this, text);
        if (w >= 0) cir.setReturnValue(w);
    }

    @Inject(method = "width(Lnet/minecraft/network/chat/FormattedText;)I", at = @At("HEAD"), cancellable = true)
    private void aurora$widthFormatted(FormattedText text, CallbackInfoReturnable<Integer> cir) {
        int w = FontHook.widthFormatted((Font) (Object) this, text);
        if (w >= 0) cir.setReturnValue(w);
    }

    @Inject(method = "plainSubstrByWidth(Ljava/lang/String;I)Ljava/lang/String;", at = @At("HEAD"), cancellable = true)
    private void aurora$plainSubstrByWidth(String text, int maxWidth, CallbackInfoReturnable<String> cir) {
        String s = FontHook.plainSubstrByWidth((Font) (Object) this, text, maxWidth, false);
        if (s != null) cir.setReturnValue(s);
    }

    @Inject(method = "plainSubstrByWidth(Ljava/lang/String;IZ)Ljava/lang/String;", at = @At("HEAD"), cancellable = true)
    private void aurora$plainSubstrByWidthTail(String text, int maxWidth, boolean tail, CallbackInfoReturnable<String> cir) {
        String s = FontHook.plainSubstrByWidth((Font) (Object) this, text, maxWidth, tail);
        if (s != null) cir.setReturnValue(s);
    }

    @Inject(method = "split(Lnet/minecraft/network/chat/FormattedText;I)Ljava/util/List;", at = @At("HEAD"), cancellable = true)
    private void aurora$split(FormattedText text, int maxWidth, CallbackInfoReturnable<java.util.List<FormattedCharSequence>> cir) {
        java.util.List<FormattedCharSequence> lines = FontHook.split((Font) (Object) this, text, maxWidth);
        if (lines != null) cir.setReturnValue(lines);
    }

    @Inject(method = "wordWrapHeight(Lnet/minecraft/network/chat/FormattedText;I)I", at = @At("HEAD"), cancellable = true)
    private void aurora$wordWrapHeight(FormattedText text, int maxWidth, CallbackInfoReturnable<Integer> cir) {
        int h = FontHook.wordWrapHeight((Font) (Object) this, text, maxWidth);
        if (h >= 0) cir.setReturnValue(h);
    }
}
