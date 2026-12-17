package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.BrowserTheme;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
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
    @Unique private static final Component AURORA_SCANNING = Component.translatable("lanServer.scanning");

    @Unique
    private boolean aurora$browser() {
        return ((Object) this instanceof ServerSelectionList || (Object) this instanceof WorldSelectionList)
                && AuroraConfig.get().customTitleScreen;
    }

    // Keep the native thumbnail and hit box together. The pitch includes both
    // the card padding and the space before its neighbour, including during drag.
    @ModifyVariable(method = "addEntry(Lnet/minecraft/client/gui/components/AbstractSelectionList$Entry;I)I",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int aurora$paddedPitch(int height) {
        return aurora$browser() ? height + 8 : height;
    }

    @Inject(method = "getFirstEntryY", at = @At("RETURN"), cancellable = true)
    private void aurora$headroom(CallbackInfoReturnable<Integer> cir) {
        if (aurora$browser()) cir.setReturnValue(cir.getReturnValueI() + 8);
    }

    @Inject(method = "contentHeight", at = @At("RETURN"), cancellable = true)
    private void aurora$footroom(CallbackInfoReturnable<Integer> cir) {
        if (aurora$browser()) cir.setReturnValue(cir.getReturnValueI() + 8);
    }

    @Inject(method = "extractListBackground", at = @At("HEAD"), cancellable = true)
    private void aurora$listWell(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (!aurora$browser()) return;
        var list = (AbstractSelectionList<?>) (Object) this;
        int inset = (list.getWidth() - BrowserTheme.LIST_WIDTH) / 2;
        MaterialSurface.cached(g, list.getX() + inset, list.getY(), BrowserTheme.LIST_WIDTH,
                list.getHeight(), MaterialSurface.WINDOW_RADIUS, MaterialSurface.color(ThemeToken.MATERIAL_PANEL),
                MaterialSurface.color(ThemeToken.MATERIAL_BORDER), 0, false);
        ci.cancel();
    }

    @Inject(method = "extractListSeparators", at = @At("HEAD"), cancellable = true)
    private void aurora$hideSeparators(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (aurora$browser()) ci.cancel();
    }

    @Inject(method = "extractItem", at = @At("HEAD"), cancellable = true)
    private void aurora$row(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta,
                            @Coerce LayoutElement entry, CallbackInfo ci) {
        if (!aurora$browser()) return;
        var list = (AbstractSelectionList<?>) (Object) this;
        if (entry instanceof ServerSelectionList.LANHeader) {
            var font = Minecraft.getInstance().font;
            boolean empty = list.children().size() == 1;
            int cx = list.getX() + list.getWidth() / 2;
            int cy = empty ? list.getY() + list.getHeight() / 2 : entry.getY() + 18;
            int muted = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
            if (empty && list.getHeight() >= 76) {
                AuroraFontRenderer.drawCentered(g, font, "Add a server or connect directly", cx, cy - 25,
                        MaterialSurface.color(ThemeToken.ON_BACKGROUND));
                cy += 8;
            }
            String label = AURORA_SCANNING.getString();
            AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.ellipsize(font, label, entry.getWidth(), 0),
                    cx, cy - 8, muted);
            int phase = AuroraConfig.get().reducedMotion ? -1 : (int) (System.nanoTime() / 400_000_000L % 3);
            for (int i = 0; i < 3; i++)
                MaterialSurface.cached(g, cx - 9 + i * 7, cy + 8, 4, 4, 2,
                        i == phase ? MaterialSurface.inspectorInk() : muted, 0, 0, false);
            ci.cancel();
            return;
        }
        boolean selected = list.getSelected() == entry;
        boolean hover = mouseX >= entry.getX() && mouseX < entry.getX() + entry.getWidth()
                && mouseY >= entry.getY() && mouseY < entry.getY() + entry.getHeight();
        int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        MaterialSurface.cached(g, entry.getX() - 4, entry.getY() - 2, entry.getWidth() + 8,
                entry.getHeight() - 4, MaterialSurface.CARD_RADIUS,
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
