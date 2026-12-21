package com.aurora.client.ui.text;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.util.NametagStyle;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;

import java.util.List;

/** Carry the intended filter until Minecraft actually prepares the glyphs, including deferred tab rows. */
public record PlayerNameText(Component name, int filter) implements Component, FormattedCharSequence {
    private static final int TAB = -1;
    private static final int NONE = -2;
    private static int current = NONE;

    public static boolean enabled() {
        return AuroraConfig.get().textRendererMode == AuroraConfig.TextRendererMode.ALL_TEXT
                && SdfTextSupport.isSdfStyle(AuroraFontRenderer.getActiveStyle());
    }

    public static Component tab(Component name) {
        return name != null && enabled() ? new PlayerNameText(name, TAB) : name;
    }

    public static int worldFilter(Minecraft client, double distanceSq) {
        double height = 9 * NametagStyle.VANILLA_BASE_SCALE * NametagStyle.clampScale(AuroraConfig.get().effectiveNametagScale());
        double halfFov = Math.toRadians(client.options.fov().get()) * 0.5;
        return filterFor(height * client.getWindow().getHeight() / (2 * Math.tan(halfFov) * Math.sqrt(distanceSq)));
    }

    public static int filterFor(double pixels) {
        // Geometric midpoints between the 12, 24, 48 and 96 px coverage filters.
        return pixels < 17 ? 0 : pixels < 34 ? 1 : pixels < 68 ? 2 : 3;
    }

    static boolean tabRow() { return current == TAB && RenderSystem.isOnRenderThread(); }
    static int worldTier() { return current >= 0 && RenderSystem.isOnRenderThread() ? current : NONE; }

    @Override public Style getStyle() { return name.getStyle(); }
    @Override public ComponentContents getContents() { return name.getContents(); }
    @Override public List<Component> getSiblings() { return name.getSiblings(); }
    @Override public FormattedCharSequence getVisualOrderText() { return this; }

    @Override public boolean accept(FormattedCharSink sink) {
        var text = name.getVisualOrderText();
        if (!RenderSystem.isOnRenderThread()) return text.accept(sink);
        int previous = current;
        current = filter;
        try {
            return text.accept(sink);
        } finally {
            current = previous;
        }
    }
}
