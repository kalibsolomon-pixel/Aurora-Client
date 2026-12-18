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
 * A square, icon-only action (the title screen's top bar). Vanilla keeps
 * pointer, keyboard, focus, click sound and narration; the name doubles as
 * the tooltip. The face is the raised, bevelled control of
 * {@link MaterialSurface#control} (owner, 2026-11-18); hover blends its cached
 * state templates and lifts the icon colour, focus is the ring.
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
        MaterialSurface.control(g, x, y, w, h, r, false, !this.active, false, t, 0f);
        // The ring is for keyboard focus; a mouse click focuses too, and must not leave a ring behind.
        if (isFocused() && this.active && Minecraft.getInstance().getLastInputType().isKeyboard()) RenderUtil.drawRoundedOutlineAA(g, x - 2, y - 2, w + 4, h + 4,
                MaterialSurface.outsetRadius(r, 2), 1, MaterialSurface.color(ThemeToken.ACCENT));
        if (brand) {
            int size = Math.round(w) - 6;
            AuroraBrand.draw(g, Math.round(x) + 3, Math.round(y) + 3, size);
            return;
        }
        Font font = Minecraft.getInstance().font;
        int color = AuroraAnim.lerpArgb(ThemeManager.color(ThemeToken.MATERIAL_TEXT_SECONDARY),
                ThemeManager.color(ThemeToken.MATERIAL_TEXT), t);
        if (font != null) MaterialIconRenderer.drawIcon(g, font, glyph.get(), x + w / 2f, y + h / 2f, ICON_EM, color);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput builder) {
        this.defaultButtonNarrationText(builder);
    }
}
