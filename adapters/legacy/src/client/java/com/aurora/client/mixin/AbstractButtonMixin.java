package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.screen.BrowserTheme;
import com.aurora.client.screen.IasTheme;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ToggleSwitch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Shared unified Button painting on the customized vanilla server and world screens.
 * Vanilla retains activation, focus traversal, narration and click sounds. Input
 * hooks only observe accepted presses and arm the shared animation; only painting
 * is cancelled. One painter lives with each vanilla widget and reuses its label.
 */
@Mixin(AbstractButton.class)
public abstract class AbstractButtonMixin {

    /** Shared CSS motion, one long-lived painter per vanilla widget. */
    @Unique private Button aurora$painter;
    @Unique private ToggleSwitch aurora$switch;

    /**
     * Press-observation state: the start stamp feeds the shared timeline
     * (rendering only), and the counter is the deterministic oracle that
     * exactly one observation fires per accepted activation (the vanilla
     * sound's own funnel — the mixin itself plays zero sounds).
     */
    @Unique private long aurora$pressStartMs = -1L;
    @Unique private int aurora$pressCount = 0;

    @Unique
    private boolean aurora$shouldApplyStyle() {
        if (!AuroraConfig.get().customTitleScreen) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || com.aurora.client.adapter.NativeUi.screen(mc) == null) return false;
        if (IasTheme.active(NativeUi.screen(mc))) {
            Class<?> type = getClass();
            return type == net.minecraft.client.gui.components.Button.Plain.class
                    || type == net.minecraft.client.gui.components.Checkbox.class
                    || type.getName().equals("ru.vidtu.ias.screen.PopupButton");
        }
        if (!BrowserTheme.applies(com.aurora.client.adapter.NativeUi.screen(mc))) return false;

        // Match concrete classes only. Custom buttons and image buttons render their
        // own content, except for the explicitly supported account switcher.
        return ((Object) this).getClass() == net.minecraft.client.gui.components.Button.Plain.class
                || ((Object) this).getClass() == net.minecraft.client.gui.components.CycleButton.class
                || aurora$isAccountSwitcher();
    }

    /**
     * IAS places its button at {@code height - 30}, 2 px above vanilla's bottom
     * row, which a raised face makes visible. Snap it onto the row of the
     * vanilla button it sits beside (within 4 px); a position the player set
     * in IAS's config that is not beside a row stays where it is. Moves the
     * widget, not only the face, so the hit area matches.
     */
    @Unique
    private static void aurora$alignToRow(AbstractButton self) {
        Minecraft mc = Minecraft.getInstance();
        if (!(com.aurora.client.adapter.NativeUi.screen(mc) instanceof JoinMultiplayerScreen screen)) return;
        for (var child : screen.children()) {
            if (child.getClass() != net.minecraft.client.gui.components.Button.Plain.class) continue;
            var row = (AbstractButton) child;
            int dy = row.getY() - self.getY();
            if (dy != 0 && Math.abs(dy) <= 4 && row.getX() + row.getWidth() <= self.getX()) {
                self.setY(row.getY());
                return;
            }
        }
    }

    /** IAS's multiplayer-screen button: drawn as an icon-only Aurora button, still IAS's widget. */
    @Unique
    private boolean aurora$isAccountSwitcher() {
        Minecraft mc = Minecraft.getInstance();
        return com.aurora.client.adapter.NativeUi.screen(mc) instanceof JoinMultiplayerScreen
                && com.aurora.client.screen.AuroraAccountSwitcherApi.isMultiplayerButton((AbstractButton) (Object) this);
    }

    @Inject(method = "extractWidgetRenderState", at = @At("HEAD"), cancellable = true)
    private void aurora$renderCustomWidget(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (aurora$shouldApplyStyle()) {
            AbstractButton self = (AbstractButton) (Object) this;
            // Pointer-only hover target, gated by vanilla's authoritative
            // active flag — disabled buttons have no hover target (the
            // shared Button's contract; an in-flight hover eases back to
            // rest on the enable→disable transition).
            // The whole visual — press-scale pose, token radius, colors,
            // focus hairline, centered label — is the shared painter's. Its
            // primary treatment follows the translated action key.
            // The account switcher shows only a glyph; IAS keeps its tooltip.
            // The World tab labels these compact booleans separately. Full-width
            // cycle buttons carry the setting name and must keep their text.
            if (self instanceof net.minecraft.client.gui.components.Checkbox box) {
                if (aurora$switch == null) aurora$switch = new ToggleSwitch(box::selected, value -> {}).capsule();
                IasTheme.checkbox(ctx, box, aurora$switch, mouseX, mouseY);
                ci.cancel();
                return;
            }
            if (self instanceof CycleButton<?> cycle && cycle.getValue() instanceof Boolean
                    && self.getWidth() <= 48 && NativeUi.screen(Minecraft.getInstance())
                    instanceof net.minecraft.client.gui.screens.worldselection.CreateWorldScreen) {
                if (aurora$switch == null) {
                    aurora$switch = new ToggleSwitch(() -> Boolean.TRUE.equals(cycle.getValue()), value -> {}).capsule();
                }
                aurora$switch.disabled(!self.active).focusedVisual(self.isFocused())
                        .renderOverlay(ctx, self.getRight() - 32, self.getY() + (self.getHeight() - 14) / 2f, 28, 14, mouseX, mouseY);
                ci.cancel();
                return;
            }
            boolean account = aurora$isAccountSwitcher();
            if (aurora$painter == null) {
                aurora$painter = new Button(account ? net.minecraft.network.chat.Component.empty() : self.getMessage(), () -> {});
                if (BrowserTheme.listScreen(NativeUi.screen(Minecraft.getInstance()))) aurora$painter.theming(Button.Theming.MENU);
                if (account) aurora$painter.icon(com.aurora.client.screen.IconCatalog.glyph("switch_account"));
            }
            if (account) aurora$alignToRow(self);
            else {
                aurora$painter.label(self.getMessage());
                var screen = NativeUi.screen(Minecraft.getInstance());
                boolean ias = IasTheme.active(screen);
                aurora$painter.primary(self.active && (ias ? IasTheme.primary(self.getMessage()) : BrowserTheme.primary(screen, self.getMessage())));
                aurora$painter.destructive(self.active && (ias ? IasTheme.destructive(self.getMessage()) : BrowserTheme.destructive(self.getMessage())));
            }
            aurora$painter.focused(self.isFocused()).disabled(!self.active);
            aurora$painter.renderOverlay(ctx,self.getX(),self.getY(),self.getWidth(),self.getHeight(),mouseX,mouseY);
            ci.cancel();
        }
    }

    /**
     * Press observation, pointer path (mouseClicked → playDownSound +
     * onClick in the vanilla bytecode). HEAD, never cancellable: vanilla's
     * own click sound and onPress proceed untouched.
     */
    @Inject(method = "onClick", at = @At("HEAD"))
    private void aurora$observePointerPress(MouseButtonEvent ev, boolean dbl, CallbackInfo ci) {
        if (aurora$shouldApplyStyle()) {
            aurora$pressStartMs = System.currentTimeMillis();
            aurora$pressCount++;
            if (aurora$painter != null) aurora$painter.triggerPressAnimation();
        }
    }

    /**
     * Press observation, keyboard path (keyPressed's selection branch →
     * playDownSound + onPress; onClick is NOT called on that path). The
     * gate mirrors vanilla's own selection check so a non-selection key or
     * an inactive button never arms the animation. keyPressed returns
     * boolean, so the observation hook carries a CallbackInfoReturnable —
     * still never set to a value (vanilla's routing decides).
     */
    @Inject(method = "keyPressed", at = @At("HEAD"))
    private void aurora$observeKeyboardPress(KeyEvent ev,
                                             org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> ci) {
        if (aurora$shouldApplyStyle() && ev.isSelection()
                && ((AbstractButton) (Object) this).isActive()) {
            aurora$pressStartMs = System.currentTimeMillis();
            aurora$pressCount++;
            if (aurora$painter != null) aurora$painter.triggerPressAnimation();
        }
    }
}
