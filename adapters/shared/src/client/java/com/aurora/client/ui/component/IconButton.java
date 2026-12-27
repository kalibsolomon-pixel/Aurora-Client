package com.aurora.client.ui.component;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraBrand;
import com.aurora.client.ui.util.CubicBezier;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.Motion;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.TimedTransition;
import com.aurora.client.util.AuroraAnim;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

/**
 * A circular, icon-only floating action (title screen's top bar and the pause
 * screen's Memory shortcuts). Vanilla keeps pointer, keyboard, focus, click
 * sound and narration; the name doubles as the tooltip. Always renders with
 * Aurora's flat translucent capsule treatment (never the legacy 3D bevel path),
 * matching {@code AuroraTitleScreen.AccountCard} so buttons stay consistent
 * on vanilla screens such as {@code PauseScreen}.
 */
public class IconButton extends NativeGui.ButtonBase {
    private static final float ICON_EM = 12f;
    private final Supplier<String> glyph;
    private final boolean brand;
    private final Runnable onPress;
    private final TimedTransition hover = new TimedTransition(Motion.MICRO_MS, CubicBezier.EASE);

    private IconButton(int x, int y, int size, Component name, Supplier<String> glyph, boolean brand, Runnable onPress) {
        super(x, y, size, size, name);
        this.glyph = glyph;
        this.brand = brand;
        this.onPress = onPress;
    }

    /** A Material Symbols glyph; the supplier lets a toggle swap its icon (Fullscreen). */
    public static IconButton glyph(int x, int y, int size, Component name, Supplier<String> glyph, Runnable onPress) {
        return new IconButton(x, y, size, name, glyph, false, onPress);
    }

    /** The Aurora mark, untinted. */
    public static IconButton brand(int x, int y, int size, Component name, Runnable onPress) {
        return new IconButton(x, y, size, name, () -> "", true, onPress);
    }

    @Override
    public void onPress(InputWithModifiers input) {
        if (onPress != null) onPress.run();
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (isHovered()) TooltipPresenter.offer(this, getMessage().getString(), getX(), getY(), getWidth(), getHeight());
        else if (isFocused() && this.active) TooltipPresenter.offerFocused(this, getMessage().getString(), getX(), getY(), getWidth(), getHeight());
        float t = hover.update(this.active && isHovered() ? 1 : 0, System.nanoTime(), AuroraConfig.get().reducedMotion);
        float x = getX(), y = getY(), w = getWidth(), h = getHeight();
        float r = Math.min(w, h) / 2f;
        int fill = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.MATERIAL_PANEL), !this.active ? 0x60 : 0xa0);
        int border = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.MATERIAL_TEXT),
                !this.active ? 0x24 : t > 0 ? 0x98 : 0x44);
        MaterialSurface.cached(g, x, y, w, h, r, fill, border, 0, false);
        // The ring is for keyboard focus; a mouse click focuses too, and must not leave a ring behind.
        if (isFocused() && this.active && Minecraft.getInstance().getLastInputType().isKeyboard()) RenderUtil.drawRoundedOutlineAA(g, x - 2, y - 2, w + 4, h + 4,
                MaterialSurface.outsetRadius(r, 2), 1, ThemeManager.color(ThemeToken.ACCENT_MARKER));
        if (brand) {
            int size = Math.round(w) - 6;
            AuroraBrand.draw(g, Math.round(x) + 3, Math.round(y) + 3, size);
            return;
        }
        Font font = Minecraft.getInstance().font;
        int color = !this.active ? ThemeManager.color(ThemeToken.MATERIAL_TEXT_MUTED)
                : AuroraAnim.lerpArgb(ThemeManager.color(ThemeToken.MATERIAL_TEXT_SECONDARY),
                        ThemeManager.color(ThemeToken.MATERIAL_TEXT), t);
        if (font != null) MaterialIconRenderer.drawIcon(g, font, glyph.get(), x + w / 2f, y + h / 2f, ICON_EM, color);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput builder) {
        this.defaultButtonNarrationText(builder);
    }
}
