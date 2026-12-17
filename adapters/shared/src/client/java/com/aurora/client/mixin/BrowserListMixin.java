package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Paint visible entries after the reorder hook has applied its drag offset. */
@Mixin(value = AbstractSelectionList.class, priority = 950)
public abstract class BrowserListMixin {
    @Unique
    private boolean aurora$browser() {
        return ((Object) this instanceof ServerSelectionList || (Object) this instanceof WorldSelectionList)
                && AuroraConfig.get().customTitleScreen;
    }

    @Inject(method = "extractListBackground", at = @At("HEAD"), cancellable = true)
    private void aurora$listWell(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (!aurora$browser()) return;
        var list = (AbstractSelectionList<?>) (Object) this;
        int inset = Math.max(2, (list.getWidth() - list.getRowWidth()) / 2 - 12);
        MaterialSurface.cached(g, list.getX() + inset, list.getY(), list.getWidth() - inset * 2,
                list.getHeight(), MaterialSurface.WINDOW_RADIUS, MaterialSurface.color(ThemeToken.MATERIAL_PANEL),
                MaterialSurface.color(ThemeToken.MATERIAL_BORDER), 0, false);
        ci.cancel();
    }

    @Inject(method = "extractListSeparators", at = @At("HEAD"), cancellable = true)
    private void aurora$hideSeparators(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (aurora$browser()) ci.cancel();
    }

    @Inject(method = "extractItem", at = @At("HEAD"))
    private void aurora$row(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta,
                            @Coerce LayoutElement entry, CallbackInfo ci) {
        if (!aurora$browser()) return;
        var list = (AbstractSelectionList<?>) (Object) this;
        boolean selected = list.getSelected() == entry;
        boolean hover = mouseX >= entry.getX() && mouseX < entry.getX() + entry.getWidth()
                && mouseY >= entry.getY() && mouseY < entry.getY() + entry.getHeight();
        int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        MaterialSurface.cached(g, entry.getX() - 4, entry.getY() + 1, entry.getWidth() + 8,
                entry.getHeight() - 2, MaterialSurface.CARD_RADIUS,
                selected ? MaterialSurface.inspectorSelection() : ThemeManager.withAlpha(ink, 0x10),
                selected ? MaterialSurface.inspectorInk() : ThemeManager.withAlpha(ink, hover ? 0x66 : 0x18),
                0, false);
    }

    @Inject(method = "extractSelection", at = @At("HEAD"), cancellable = true)
    private void aurora$replaceSelection(GuiGraphicsExtractor g, @Coerce LayoutElement entry, int color,
                                         CallbackInfo ci) {
        if (aurora$browser()) ci.cancel();
    }
}
