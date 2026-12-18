package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.BrowserTheme;
import com.aurora.client.screen.IasTheme;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ScrollbarChrome;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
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
        if (IasTheme.accountList(this)) return 24;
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

    // Vanilla clamps the unscaled list to the GUI viewport before applying its pose.
    @Inject(method = "enableScissor", at = @At("HEAD"), cancellable = true)
    private void aurora$accountClip(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (!IasTheme.accountList(this)) return;
        var list = (AbstractSelectionList<?>) (Object) this;
        com.aurora.client.ui.util.MenuScaleContext.enableScissor(g, list.getX(), list.getY() + 2,
                list.getRight(), list.getBottom() - 2);
        ci.cancel();
    }

    @Inject(method = "extractListBackground", at = @At("HEAD"), cancellable = true)
    private void aurora$listWell(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (IasTheme.accountList(this)) {
            ci.cancel(); // The inset is part of the account manager frame.
            return;
        }
        if (!aurora$browser()) return;
        var list = (AbstractSelectionList<?>) (Object) this;
        int inset = (list.getWidth() - BrowserTheme.LIST_WIDTH) / 2;
        boolean scanningOnly = list.children().size() == 1 && list.children().getFirst() instanceof ServerSelectionList.LANHeader;
        int height = scanningOnly ? Math.min(76, list.getHeight()) : list.getHeight();
        int top = list.getY() + (list.getHeight() - height) / 2;
        MaterialSurface.cached(g, list.getX() + inset, top, BrowserTheme.LIST_WIDTH,
                height, MaterialSurface.WINDOW_RADIUS, ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.MATERIAL_PANEL), 0xd0),
                MaterialSurface.color(ThemeToken.MATERIAL_BORDER), 0, false);
        ci.cancel();
    }

    @Unique
    private static int aurora$lane(AbstractSelectionList<?> list) {
        if (IasTheme.accountList(list)) return list.getRight() - 10;
        return list.getX() + (list.getWidth() - BrowserTheme.LIST_WIDTH) / 2 + BrowserTheme.LIST_WIDTH - 8;
    }

    // Move vanilla's drag target with the painted thumb. Keep the entire native input width.
    @Inject(method = "scrollBarX", at = @At("HEAD"), cancellable = true)
    private void aurora$scrollX(CallbackInfoReturnable<Integer> cir) {
        if (aurora$browser() || IasTheme.accountList(this)) cir.setReturnValue(aurora$lane((AbstractSelectionList<?>) (Object) this));
    }

    @WrapWithCondition(method = "extractWidgetRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/AbstractSelectionList;extractScrollbar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V"))
    private boolean aurora$scrollbar(AbstractSelectionList<?> list, GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (!aurora$browser() && !IasTheme.accountList(this)) return true;
        int max = list.maxScrollAmount();
        int track = list.getHeight() - 16;
        if (max > 0 && track > 0) {
            int left = aurora$lane(list), x = left + (list.scrollbarWidth() - 3) / 2, y = list.getY() + 8;
            double size = Math.clamp(track * (double) list.getHeight() / (list.getHeight() + max), Math.min(16, track), track);
            var thumb = ScrollbarChrome.thumb(y, track, size, list.scrollAmount() / max,
                    com.aurora.client.ui.util.MenuScaleContext.activeScale());
            boolean hot = mouseX >= left && mouseX < left + list.scrollbarWidth() && mouseY >= y && mouseY < y + track;
            ScrollbarChrome.track(g, x, y, track, ThemeToken.ON_BACKGROUND);
            ScrollbarChrome.draw(g, x, thumb, hot, ThemeToken.ON_BACKGROUND);
        }
        return false;
    }

    @Inject(method = "extractListSeparators", at = @At("HEAD"), cancellable = true)
    private void aurora$hideSeparators(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (aurora$browser() || IasTheme.accountList(this)) ci.cancel();
    }

    @Inject(method = "extractItem", at = @At("HEAD"), cancellable = true)
    private void aurora$row(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta,
                            @Coerce LayoutElement entry, CallbackInfo ci) {
        if (IasTheme.accountList(this)) {
            var accounts = (AbstractSelectionList<?>) (Object) this;
            int left = entry.getX(), top = entry.getY();
            boolean hover = mouseX >= left && mouseX < left + entry.getWidth() && mouseY >= top && mouseY < top + entry.getHeight();
            MaterialSurface.selection(g, left - 2, top, entry.getWidth() + 4, entry.getHeight() - 2,
                    MaterialSurface.CARD_RADIUS, accounts.getSelected() == entry, hover ? 1 : 0, true);
            return;
        }
        if (!aurora$browser()) return;
        var list = (AbstractSelectionList<?>) (Object) this;
        if (entry instanceof ServerSelectionList.LANHeader) {
            var font = Minecraft.getInstance().font;
            boolean empty = list.children().size() == 1;
            int cx = list.getX() + list.getWidth() / 2;
            int cy = empty ? list.getY() + list.getHeight() / 2 : entry.getY() + 18;
            int muted = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
            if (empty && list.getHeight() >= 76) {
                String hint = AuroraFontRenderer.ellipsize(font, "Add a server or connect directly", entry.getWidth(), 0);
                AuroraFontRenderer.drawCentered(g, font, hint, cx, cy - 23,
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
        LayoutElement selection = list.getSelected();
        boolean selected = selection == entry;
        boolean hover = mouseX >= entry.getX() && mouseX < entry.getX() + entry.getWidth()
                && mouseY >= entry.getY() && mouseY < entry.getY() + entry.getHeight();
        int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int x = entry.getX(), y = entry.getY(), w = entry.getWidth();
        boolean followsSelection = selection != null && selection.getY() + selection.getHeight() == y;
        if (!selected && !followsSelection && entry != list.children().getFirst()) {
            g.fill(x + 4, y - 5, x + w - 4, y - 4, ThemeManager.withAlpha(ink, 0x23));
        }
        if (selected || hover) {
            MaterialSurface.cached(g, x - 4, y - 2, w + 8, entry.getHeight() - 4, MaterialSurface.CARD_RADIUS,
                    selected ? MaterialSurface.inspectorSelection() : ThemeManager.withAlpha(ink, 0x12),
                    selected ? MaterialSurface.inspectorInk() : 0, 0, false);
        }
    }

    @Inject(method = "extractSelection", at = @At("HEAD"), cancellable = true)
    private void aurora$replaceSelection(GuiGraphicsExtractor g, @Coerce LayoutElement entry, int color,
                                         CallbackInfo ci) {
        if (aurora$browser() || IasTheme.accountList(this)) ci.cancel();
    }
}
