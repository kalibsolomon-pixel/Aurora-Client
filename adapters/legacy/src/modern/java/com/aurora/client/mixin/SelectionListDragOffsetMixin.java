package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.ListDragHook;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.layouts.LayoutElement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While a list's rows are being dragged ({@link ListDragHook}), each row draws shifted by its
 * parting offset, and the dragged row is left out because its floating card stands in for it.
 * Every other list, and this one when no drag runs, draws untouched: one identity check per row.
 * The entry is taken as {@link LayoutElement} ({@code @Coerce}) because {@code Entry} is protected.
 */
@Mixin(AbstractSelectionList.class)
public abstract class SelectionListDragOffsetMixin {
    @Unique private boolean aurora$shifted;

    @Inject(method = "extractItem", at = @At("HEAD"), cancellable = true)
    private void aurora$partRows(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a,
                                 @Coerce LayoutElement entry, CallbackInfo ci) {
        aurora$shifted = false;
        if (!AuroraConfig.get().serverListDragReorder || !ListDragHook.owns(this)) return;
        int index = ListDragHook.index(entry.getY());
        if (ListDragHook.hides(index)) { ci.cancel(); return; }
        float offset = ListDragHook.offset(index);
        if (offset == 0f) return;
        graphics.pose().pushMatrix();
        graphics.pose().translate(0f, offset);
        aurora$shifted = true;
    }

    @Inject(method = "extractItem", at = @At("RETURN"))
    private void aurora$restore(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a,
                                @Coerce LayoutElement entry, CallbackInfo ci) {
        if (!aurora$shifted) return;
        graphics.pose().popMatrix();
        aurora$shifted = false;
    }
}
