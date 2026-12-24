package com.aurora.client.hud.module;

import com.aurora.client.hud.HudTextPainter;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import java.util.Arrays;
import java.util.Objects;

/** HUD slots retain vanilla's language-aware shaped text between frames. */
final class HudTextCache {
    private String[] values;
    private Component[] components;
    private Style style;
    private HudTextPainter.Slot[] prepared;

    // Keep stable labels on the existing language, transform and resource-aware path.
    void draw(int slot, GuiGraphicsExtractor graphics, Font font, String value, int x, int y, int color) {
        Component label = text(slot, value);
        HudTextPainter.draw(preparedSlot(slot), graphics, font, label, x, y, color);
    }

    HudTextPainter.Slot preparedSlot(int slot) {
        if (prepared == null) prepared = new HudTextPainter.Slot[components.length];
        if (slot >= prepared.length) prepared = Arrays.copyOf(prepared, Math.max(slot + 1, prepared.length * 2));
        if (prepared[slot] == null) prepared[slot] = new HudTextPainter.Slot();
        return prepared[slot];
    }

    HudTextCache(int slots) {
        values = new String[slots];
        components = new Component[slots];
    }

    Component text(int slot, String value) {
        return text(slot, value, AuroraFontRenderer.getActiveStyle());
    }

    Component text(int slot, String value, Style activeStyle) {
        if (slot >= components.length) {
            int capacity = Math.max(slot + 1, components.length * 2);
            components = Arrays.copyOf(components, capacity);
            values = Arrays.copyOf(values, capacity);
        }
        if (style != activeStyle && !Objects.equals(style, activeStyle)) {
            Arrays.fill(components, null);
            style = activeStyle;
        }
        if (components[slot] == null || (values[slot] != value && !value.equals(values[slot]))) {
            values[slot] = value;
            var component = Component.literal(value);
            components[slot] = activeStyle == null ? component : component.withStyle(activeStyle);
        }
        return components[slot];
    }
}
