package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Shown while a clip opens or a seek restarts the replay world, until the
 * world itself takes over: a small themed card with what is happening.
 * Vanilla's message screen wrapped "Seeking…" mid-word in Aurora's font.
 */
final class MemoryLoadingScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int PAD = 10;
    private static final int H = 9 + 2 * PAD;

    MemoryLoadingScreen(String message) {
        super(Component.literal(message));
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override public boolean isPauseScreen() { return false; }

    @Override public boolean shouldCloseOnEsc() { return false; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        String text = title.getString();
        int w = Math.min(width - 12, font.width(text) + 2 * PAD);
        int x = (width - w) / 2;
        int y = (height - H) / 2;
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, x, y, w, H, radius, MaterialSurface.frameInset(radius), width, height);
        g.text(font, MemoryText.fitParts(font, text, w - 2 * PAD), x + PAD, y + PAD, ThemeManager.color(ThemeToken.ON_SURFACE), false);
        super.extractRenderState(g, mouseX, mouseY, delta);
    }
}
