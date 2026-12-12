package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Asks before leaving the current world to watch a clip (Minecraft runs one world at a time). */
public final class MemoryConfirmScreen extends Screen implements ThemedScreen {
    private static final String EXPLANATION = "Watching a clip leaves your current world. "
            + "You can still save the buffered footage until you join another world.";
    private final String clip;
    private final String start;

    private final Screen parent;
    private final Runnable watch;
    private int x, y, w, h;

    public MemoryConfirmScreen(Screen parent, java.nio.file.Path file, long offsetMs, MemoryCamera.Mode camera, Runnable watch) {
        super(Component.literal("Leave to Watch?"));
        String name = file.getFileName().toString();
        clip = name.endsWith(MemoryClipFile.EXTENSION)
                ? name.substring(0, name.length() - MemoryClipFile.EXTENSION.length()) : name;
        start = "Start at " + MemoryTimelineView.formatPrecise(offsetMs)
                + (camera == MemoryCamera.Mode.FOLLOW ? MemoryText.SEPARATOR + "Follow your player" : "");
        this.parent = parent;
        this.watch = watch;
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override
    protected void init() {
        var frame = UiDensity.window(width, height);
        w = Math.min(356, frame.width());
        int lines = font.split(Component.literal(EXPLANATION), Math.max(1, w - 2 * UiDensity.TITLE_X)).size();
        h = Math.min(frame.height(), 128 + lines * 11);
        x = (width - w) / 2;
        y = (height - h) / 2;
        int bh = UiDensity.HEADER_BUTTON_H;
        int bottom = y + h - UiDensity.FRAME_EDGE - bh;
        int right = x + w - UiDensity.FRAME_EDGE;
        addRenderableWidget(ButtonWidget.semantic(right - 112, bottom, 112, bh, Component.literal("Leave and Watch"),
                "Leaves this world and plays the clip.", watch)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
        addRenderableWidget(ButtonWidget.semantic(right - 112 - 6 - 64, bottom, 64, bh, Component.literal("Cancel"),
                "Stay in this world.", this::onClose));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = AuroraTheme.RADIUS;
        int edge = UiDensity.TITLE_X;
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);
        g.text(font, AuroraFontRenderer.role(title.getString(), AuroraFontRenderer.Role.TITLE), x + edge,
                AuroraFontRenderer.roleTextY(font, y + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                ThemeManager.color(ThemeToken.ON_SURFACE), false);
        int top = y + UiDensity.HEADER + 6;
        int left = x + UiDensity.FRAME_EDGE;
        int inner = w - 2 * UiDensity.FRAME_EDGE;
        MaterialSurface.inset(g, left, top, inner, 34, AuroraTheme.RADIUS_SMALL, false);
        g.text(font, AuroraFontRenderer.ellipsize(font, clip, inner - 16, 0), left + 8, top + 6,
                ThemeManager.color(ThemeToken.ON_SURFACE), false);
        g.text(font, AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, start, inner - 16)),
                left + 8, AuroraFontRenderer.captionY(font, top + 19, -1),
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        int lineY = top + 43;
        for (var line : font.split(Component.literal(EXPLANATION), Math.max(1, w - 2 * edge))) {
            g.text(font, line, x + edge, lineY, ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
            lineY += 11;
        }
        super.extractRenderState(g, mx, my, delta);
    }

    @Override public Component getNarrationMessage() {
        return Component.literal(title.getString() + " " + clip + ". " + start + ". " + EXPLANATION);
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }

    @Override public boolean isPauseScreen() { return false; }
}
