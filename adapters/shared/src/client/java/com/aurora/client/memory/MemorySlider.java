package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.ui.component.Slider;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

/** Give an Aurora slider native keyboard focus, pointer capture and value narration in the editor. */
final class MemorySlider extends NativeGui.WidgetBase {
    private final Slider slider;
    private final Supplier<String> value;

    MemorySlider(int x, int y, int width, int height, String label, Slider slider, Supplier<String> value) {
        super(x, y, width, height, Component.literal(label));
        this.slider = slider.canonicalStates();
        this.value = value;
        slider.layout(x + 5, y + height / 2 - 10, width - 10, 20);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        return slider.mouseClicked(event.x(), event.y(), event.button());
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return slider.mouseDragged(event.x(), event.y(), event.button(), dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        return slider.mouseReleased(event.x(), event.y(), event.button());
    }

    @Override public boolean keyPressed(KeyEvent event) {
        return isFocused() && slider.onKeyPress(event.key(), event.hasShiftDown() ? InputConstants.MOD_SHIFT : 0);
    }

    @Override protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, getMessage().copy().append(" " + value.get()));
        output.add(NarratedElementType.USAGE, Component.literal("Adjust with the arrow keys. Hold Shift for larger steps."));
    }

    @Override protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        slider.focusedVisual(isFocused()).render(g, slider.getX(), slider.getY(), slider.getWidth(), slider.getHeight(), mx, my);
    }
}
