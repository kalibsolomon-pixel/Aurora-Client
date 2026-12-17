package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.CrosshairGeometry;
import com.aurora.client.hud.CrosshairRenderer;
import com.aurora.client.screen.setting.FeatureSetting;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ToggleSwitch;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Sample resource-pack scenery, never a readback of the player's world. */
final class InspectorPreview extends FeatureSetting {
    enum Mode { ZOOM, CROSSHAIR, THEME }

    private static final Identifier[] SCENES = {
        Identifier.withDefaultNamespace("textures/gui/title/background/panorama_3.png"),
        Identifier.withDefaultNamespace("textures/gui/title/background/panorama_1.png"),
        Identifier.withDefaultNamespace("textures/gui/title/background/panorama_2.png")
    };
    private final Mode mode;
    private final String label;
    private final SemanticActionControl cycle;
    private final ToggleSwitch sample = new ToggleSwitch(() -> true, value -> {}).capsule();
    private int scene;
    private int height;
    private boolean original;

    InspectorPreview(Mode mode) {
        super("Preview");
        this.mode = mode;
        this.label = switch (mode) {
            case ZOOM -> "Zoom preview";
            case CROSSHAIR -> "Crosshair preview";
            case THEME -> "Theme preview";
        };
        cycle = new SemanticActionControl(SemanticAction.button(Component.literal("Preview"),
                () -> Component.literal(mode == Mode.ZOOM ? "Compare with normal view" : "Change scenery"),
                () -> Component.literal(caption()), () -> true, () -> {
                    if (mode == Mode.ZOOM) original = !original;
                    else scene = (scene + 1) % SCENES.length;
                }), MinecraftSemanticFeedback.INSTANCE, null, SemanticActionControl.PointerRouting.MANUAL);
    }

    void resize(int h) { height = h; }
    @Override public int baseHeight() { return height; }
    @Override public int height() { return height; }
    @Override public SemanticActionControl interactionControl() { return cycle; }

    private String caption() {
        if (mode == Mode.ZOOM) return original ? "1×" : AuroraConfig.get().zoomLevel + "×";
        return "Scene " + (scene + 1) + " / " + SCENES.length;
    }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int width, int mx, int my) {
        var font = Minecraft.getInstance().font;
        var cfg = AuroraConfig.get();
        int left = x + 8, w = width - 16, cx = left + w / 2, cy = y + height / 2;
        double zoom = mode == Mode.ZOOM && !original ? cfg.zoomLevel : 1;
        int u = Math.max(1, (int) (1024 / zoom)), v = Math.max(1, u * height / w);
        // Aim below the horizon so magnifying the panorama keeps terrain in view.
        float sourceY = Math.min(1024 - v, (scene == 0 ? 600 : 512) - v / 2f);
        g.blit(RenderPipelines.GUI_TEXTURED, SCENES[scene], left, y, (1024 - u) / 2f, sourceY,
                w, height, u, v, 1024, 1024, -1);
        int fg = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int face = MaterialSurface.color(ThemeToken.MATERIAL_SUNKEN) | 0xff000000;
        if (mode == Mode.CROSSHAIR) {
            boolean dual = cfg.crosshairIndicatorEnabled;
            drawCross(g, cfg, false, dual ? cx - w / 6 : cx, cy);
            if (dual) drawCross(g, cfg, true, cx + w / 6, cy);
        } else if (mode == Mode.THEME) {
            MaterialSurface.cached(g, cx - 84, cy - 16, 168, 32, 7,
                    MaterialSurface.color(ThemeToken.WINDOW_FILL), 0, 0, false);
            g.text(font, "Crosshair", cx - 72, AuroraFontRenderer.textY(font, cy - 16, 32), fg, false);
            sample.renderOverlay(g, cx + 45, cy - 7, 26, 14, -1, -1);
        }
        String text = caption() + (mode == Mode.ZOOM ? "  •  Compare" : "  ›");
        int bw = font.width(text) + 18, bx = left + w - bw - 6, by = y + height - 24;
        int labelWidth = font.width(label) + 30;
        if (left + labelWidth + 14 <= bx && height >= 88) {
            MaterialSurface.cached(g, left + 6, by, labelWidth, 18, 9, face, 0, 0, false);
            com.aurora.client.ui.util.MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph("visibility"),
                    left + 17, by + 9, 11, fg);
            g.text(font, label, left + 28, AuroraFontRenderer.textY(font, by, 18), fg, false);
        }
        cycle.setBounds(bx, by, bw, 18);
        cycle.updatePointer(mx, my);
        MaterialSurface.cached(g, bx, by, bw, 18, 9, face,
                cycle.isFocused() ? MaterialSurface.color(ThemeToken.ACCENT) : 0, 0, false);
        g.text(font, text, bx + 9, AuroraFontRenderer.textY(font, by, 18),
                cycle.isMouseOver(mx, my) ? MaterialSurface.color(ThemeToken.ACCENT) : fg, false);
    }

    private void drawCross(GuiGraphicsExtractor g, AuroraConfig cfg, boolean reach, int x, int y) {
        int span = reach ? CrosshairGeometry.span(cfg.crosshairIndicatorStyle, cfg.crosshairIndicatorSize,
                cfg.crosshairIndicatorThickness, cfg.crosshairIndicatorGap)
                : CrosshairGeometry.span(cfg.crosshairStyle, cfg.crosshairSize, cfg.crosshairThickness, cfg.crosshairGap);
        CrosshairRenderer.drawConfigured(g, cfg, reach, x, y, Math.min(2f, (height - 8f) / Math.max(1, span)));
    }

    @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int width) {
        return cycle.activateFromPointer(mx, my, button);
    }
}
