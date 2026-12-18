package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeKeyboard;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.text.EditHistory;
import com.aurora.client.ui.text.TextNavigation;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Editing is independent of field styling. Modern UI owns both shortcuts and navigation when installed. */
@Mixin(EditBox.class)
public abstract class TextEditingMixin {
    @Shadow private int cursorPos;
    @Shadow private int highlightPos;
    @Shadow public abstract String getValue();
    @Shadow protected abstract int findClickedPositionInText(MouseButtonEvent event);

    @Inject(method = "getCursorPos", at = @At("HEAD"), cancellable = true)
    private void aurora$moveCharacter(int amount, CallbackInfoReturnable<Integer> cir) {
        if (aurora$unicode()) {
            cir.setReturnValue(TextNavigation.move(getValue(), cursorPos, amount));
        }
    }

    // Mouse dragging, completion and an insertion next to a combining mark can all supply
    // an interior index. Keep both ends aligned before vanilla scrolls or calls responders.
    @ModifyVariable(method = {"setCursorPosition", "setHighlightPos"}, at = @At("HEAD"), argsOnly = true)
    private int aurora$alignCaret(int position) {
        return aurora$unicode() ? TextNavigation.snap(getValue(), position) : position;
    }

    @Inject(method = "getWordPosition(I)I", at = @At("HEAD"), cancellable = true)
    private void aurora$moveWord(int amount, CallbackInfoReturnable<Integer> cir) {
        if (aurora$unicode() && !getValue().startsWith("/")) {
            cir.setReturnValue(TextNavigation.word(getValue(), cursorPos, amount));
        }
    }

    @Inject(method = "selectWord", at = @At("HEAD"), cancellable = true)
    private void aurora$selectWord(MouseButtonEvent event, CallbackInfo ci) {
        if (!aurora$unicode() || getValue().startsWith("/")) return;
        var range = TextNavigation.selection(getValue(), findClickedPositionInText(event));
        EditBox self = (EditBox) (Object) this;
        self.moveCursorTo(range.start(), false);
        self.moveCursorTo(range.end(), true);
        ci.cancel();
    }

    // Allocated only on input, never from the render path. KTextField inherits these hooks.
    @Unique private EditHistory aurora$history;
    @Unique private EditHistory.State aurora$beforeEdit;
    @Unique private EditHistory.Kind aurora$editKind;
    @Unique private boolean aurora$restoring;

    @Unique
    private EditHistory.State aurora$textState() {
        // A programmatic setMaxLength can truncate the value before vanilla moves its caret.
        String value = getValue();
        return new EditHistory.State(value, Math.min(cursorPos, value.length()), Math.min(highlightPos, value.length()));
    }

    @Unique
    private boolean aurora$unicode() {
        return AuroraConfig.get().textEditingUnicode && !com.aurora.client.screen.AuroraAccountSwitcherApi.isPopupField(this);
    }

    @Unique
    private boolean aurora$canEdit() {
        EditBox self = (EditBox) (Object) this;
        return !com.aurora.client.screen.AuroraAccountSwitcherApi.isPopupField(self)
                && self.isVisible() && self.canConsumeInput()
                && (MaterialSurface.unified() || AuroraConfig.get().textEditingUndo);
    }

    @Unique
    private void aurora$beginEdit(EditHistory.Kind kind) {
        if (aurora$history == null) aurora$history = new EditHistory();
        aurora$beforeEdit = aurora$textState();
        aurora$editKind = kind;
    }

    @Unique
    private void aurora$finishEdit() {
        if (aurora$beforeEdit == null) return;
        aurora$history.record(aurora$beforeEdit, aurora$textState(), aurora$editKind,
                System.nanoTime() / 1_000_000L);
        aurora$beforeEdit = null;
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void aurora$historyKey(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (!aurora$canEdit()) {
            if (aurora$history != null) aurora$history.clear();
            aurora$beforeEdit = null;
            return;
        }
        boolean undo = NativeKeyboard.isUndoKey(event);
        boolean redo = NativeKeyboard.isRedoKey(event) && !event.hasShiftDown();
        if (event.hasControlDownWithQuirk() && !event.hasAltDown() && (undo || redo)) {
            if (aurora$history != null) {
                aurora$restore(redo || event.hasShiftDown() ? aurora$history.redo() : aurora$history.undo());
            }
            // Consume even empty history: the screen must not treat this as a command.
            cir.setReturnValue(true);
            return;
        }
        // A key transaction captures deletion, cut and paste as individual steps. Vanilla still
        // owns the operation, including platform modifiers, filtering and max-length handling.
        if (event.isPaste() || event.isCut()
                || event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE
                || event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_DELETE) {
            aurora$beginEdit(EditHistory.Kind.ATOMIC);
        } else if (event.isCopy() && aurora$history != null) {
            aurora$history.breakRun();
        }
    }

    @Inject(method = "keyPressed", at = @At("RETURN"))
    private void aurora$historyKeyDone(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        aurora$finishEdit();
    }

    @Inject(method = "charTyped", at = @At("HEAD"))
    private void aurora$historyCharacter(CharacterEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (aurora$canEdit()) aurora$beginEdit(EditHistory.Kind.TYPING);
    }

    @Inject(method = "charTyped", at = @At("RETURN"))
    private void aurora$historyCharacterDone(CharacterEvent event, CallbackInfoReturnable<Boolean> cir) {
        aurora$finishEdit();
    }

    @Unique
    private void aurora$restore(EditHistory.State state) {
        if (state == null) return;
        EditBox self = (EditBox) (Object) this;
        aurora$restoring = true;
        try {
            self.setValue(state.text()); // Keep responders (search, colour, etc.) in sync.
            if (self.getValue().equals(state.text())) {
                self.moveCursorTo(state.cursor(), false);
                self.setHighlightPos(state.anchor());
            } else {
                // A changed validator or max length rejected the old state; discard stale history.
                aurora$history.clear();
            }
        } finally {
            aurora$restoring = false;
        }
    }

    @Inject(method = {"setValue", "insertText"}, at = @At("HEAD"))
    private void aurora$programmaticValue(String value, CallbackInfo ci) {
        // Responder normalization during an input transaction belongs to that same edit.
        if (aurora$history != null && aurora$beforeEdit == null && !aurora$restoring) aurora$history.clear();
    }

    @Inject(method = "setMaxLength", at = @At("HEAD"))
    private void aurora$truncateHistory(int length, CallbackInfo ci) {
        if (aurora$history != null && length < getValue().length()) aurora$history.clear();
    }

    @Inject(method = {"setCursorPosition", "setHighlightPos"}, at = @At("HEAD"))
    private void aurora$historyCaret(int position, CallbackInfo ci) {
        if (aurora$history != null && aurora$beforeEdit == null) aurora$history.breakRun();
    }

    @Inject(method = "setFocused", at = @At("HEAD"))
    private void aurora$historyFocus(boolean focused, CallbackInfo ci) {
        if (aurora$history != null && focused != ((EditBox) (Object) this).isFocused()) aurora$history.breakRun();
    }
}
