package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.CrosshairGeometry;
import com.aurora.client.hud.CrosshairRenderer;
import com.aurora.client.screen.setting.FeatureSetting;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ToggleSwitch;
import com.aurora.client.ui.component.SegmentedControl;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.CubicBezier;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.ui.util.ShapeRasterizer;
import com.aurora.client.ui.util.Motion;
import com.aurora.client.ui.util.TimedTransition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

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
    private final SegmentedControl choices;
    private final ToggleSwitch sample = new ToggleSwitch(() -> true, value -> {}).capsule();
    private final TimedTransition fade = new TimedTransition(Motion.MICRO_MS, CubicBezier.EASE_OUT, 1);
    private int scene, previousScene;
    private boolean previousOriginal;
    private double shownZoom = Double.NaN;
    private String previewLabel;
    private int preferredHeight;
    private boolean original;
    private boolean shownOriginal;

    InspectorPreview(Mode mode) {
        super("Preview");
        this.mode = mode;
        this.label = switch (mode) {
            case ZOOM -> "Zoom preview";
            case CROSSHAIR -> "Crosshair preview";
            case THEME -> "Theme preview";
        };
        boolean zoom = mode == Mode.ZOOM;
        original = previousOriginal = zoom;
        choices = new SegmentedControl(zoom ? new String[]{"Normal", "Zoom"} : new String[]{"Valley", "Camp", "Forest"},
                () -> zoom ? (original ? 0 : 1) : scene,
                index -> {
                    previousScene = scene;
                    previousOriginal = original;
                    if (zoom) original = index == 0;
                    else scene = index;
                    fade.snap(0, System.nanoTime());
                }).trackHeight(20).glassEnabled(false);
    }

    void resize(int h) {
        // Allow room for the 1.5x frame and use a little of the short Zoom page's spare height.
        preferredHeight = mode == Mode.ZOOM ? Math.max(110, h + Math.max(0, h - 116)) : Math.min(128, h);
    }
    @Override public int baseHeight() {
        if (mode != Mode.CROSSHAIR) return preferredHeight;
        // Keep the selector under the pointer when the editor opens or closes.
        return sightHeight(Math.min(110, preferredHeight), AuroraConfig.get().crosshairIndicatorEnabled);
    }
    @Override public int height() { return baseHeight(); }

    // Leave a clear strip between the bottom arm and the scene controls.
    static int sightHeight(int preferred, boolean dual) {
        return Math.max(dual ? 100 : 92, preferred);
    }

    static int sightExtent(int height) {
        return Math.max(1, height - 70);
    }
    @Override public List<SemanticActionControl> interactionControls() {
        return choices.interactionControls(label);
    }

    /** Preserve a gutter above the scene controls even at the widest magnified field. */
    static int zoomTop(int height, int fieldHeight) {
        return Math.max(0, Math.min((height - fieldHeight) / 2, height - 32 - fieldHeight));
    }

    private static final int PREVIEW_RADIUS = MaterialSurface.CARD_RADIUS;
    // Sub-texel UV units keep a thin strip at high zoom from sampling a whole source row.
    private static final int UV = 1024;

    // Reuse the same antialiased silhouette as the frame, including partial edge pixels.
    // Geometry changes on resize, never on a scene switch, zoom or cross-fade.
    private record Strip(int x, int y, int w, int h, int opacity) {}
    private final ArrayList<Strip> strips = new ArrayList<>();
    private int clipWidth, clipHeight;
    private float clipRadius;

    private void updateClip(int width, int height, float radius) {
        if (width == clipWidth && height == clipHeight && radius == clipRadius) return;
        clipWidth = width;
        clipHeight = height;
        clipRadius = radius;
        strips.clear();
        ShapeRasterizer.drawRoundedRectAA((l, t, r, b, color) ->
                strips.add(new Strip(l, t, r - l, b - t, color >>> 24)),
                1, 0, 0, width, height, radius, -1);
    }

    private void scenery(GuiGraphicsExtractor g, int x, int y, int w, int index, double zoom, int alpha) {
        // Frame Camp on the hillside so a white sight does not vanish against the tent.
        // Zoom around the river bend, keeping the point of interest fixed across magnifications.
        int height = height();
        boolean magnifier = mode == Mode.ZOOM;
        int u = Math.max(1, (int) Math.round((index == 0 ? 1024 : 720) / zoom));
        int sourceX = index == 0 ? 512 : 660;
        int v = Math.max(1, Math.round(u * (float) height / w));
        float sourceY;
        if (magnifier) {
            float normalHeight = 1024f * height / w;
            int offset = zoom > 1 ? zoomTop(height, (int) Math.round(height / zoom)) : 0;
            sourceY = 628 - normalHeight / 2 + offset * normalHeight / height;
        } else {
            sourceY = (index == 0 ? 600 : 512) - v * .5f;
        }
        sourceY = Math.clamp(sourceY, 0f, 1024f - v);
        if (alpha <= 0) return;
        float scale = MenuScaleContext.activeScale();
        int pw = Math.round(w * scale), ph = Math.round(height * scale);
        updateClip(pw, ph, PREVIEW_RADIUS * scale);
        float du = u * (float) UV / pw, dv = v * (float) UV / ph;
        g.pose().pushMatrix();
        try {
            g.pose().scale(1f / scale, 1f / scale);
            g.pose().translate(Math.round(x * scale), Math.round(y * scale));
            for (int i = 0; i < strips.size(); i++) {
                Strip strip = strips.get(i);
                int tint = ((alpha * strip.opacity + 127) / 255 << 24) | 0xffffff;
                g.blit(RenderPipelines.GUI_TEXTURED, SCENES[index], strip.x, strip.y,
                        (sourceX - u * .5f) * UV + strip.x * du, sourceY * UV + strip.y * dv,
                        strip.w, strip.h, Math.round(strip.w * du), Math.round(strip.h * dv),
                        1024 * UV, 1024 * UV, tint);
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int width, int mx, int my) {
        var font = Minecraft.getInstance().font;
        var cfg = AuroraConfig.get();
        int height = height();
        boolean compactSight = mode == Mode.CROSSHAIR && height < 100;
        int left = x + 8, w = width - 16, cx = left + w / 2, cy = y + height / 2;
        double zoom = mode == Mode.ZOOM && !original ? cfg.zoomLevel : 1;
        int opacity = Math.round(255 * fade.update(1, System.nanoTime(), cfg.reducedMotion));
        if (opacity < 255) scenery(g, left, y, w, previousScene,
                mode == Mode.ZOOM && !previousOriginal ? cfg.zoomLevel : 1, 255);
        scenery(g, left, y, w, scene, zoom, opacity);
        MaterialSurface.cached(g, left, y, w, height, PREVIEW_RADIUS, 0, 0x33ffffff, 0, false);
        int fg = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int face = MaterialSurface.color(ThemeToken.MATERIAL_SUNKEN) | 0xff000000;
        if (mode == Mode.CROSSHAIR) {
            boolean dual = cfg.crosshairIndicatorEnabled;
            int extent = sightExtent(height);
            drawCross(g, cfg, false, dual ? cx - w / 6 : cx, cy, extent);
            if (dual) drawCross(g, cfg, true, cx + w / 6, cy, extent);
        } else if (mode == Mode.THEME) {
            boolean detailed = height >= 82;
            int half = detailed ? 21 : 15;
            int center = Math.min(cy, y + height - 31 - half);
            MaterialSurface.cached(g, cx - 98, center - half, 196, half * 2, 7,
                    MaterialSurface.color(ThemeToken.WINDOW_FILL), 0x44ffffff, 0, false);
            MaterialIconRenderer.drawIcon(g, font, FeatureIcons.get("crosshair"),
                    cx - 79, center, 16, MaterialSurface.inspectorInk());
            g.text(font, AuroraFontRenderer.role("Crosshair", AuroraFontRenderer.Role.HEADING), cx - 62,
                    AuroraFontRenderer.roleTextY(font, center - (detailed ? 15 : 8), 16, AuroraFontRenderer.Role.HEADING), fg, false);
            if (detailed) g.text(font, AuroraFontRenderer.caption("Shape, size and color"), cx - 62,
                    AuroraFontRenderer.captionTextY(font, center + 1, 14),
                    MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
            sample.renderOverlay(g, cx + 58, center - 7, 28, 14, -1, -1);
        }
        if (mode == Mode.ZOOM && original) {
            // Outline the crop seen in Zoom. A dark keyline keeps it legible on snow.
            int fw = Math.max(2, (int) Math.round(w / cfg.zoomLevel));
            int fh = Math.max(2, (int) Math.round(height / cfg.zoomLevel));
            int fx = left + (w - fw) / 2, fy = y + zoomTop(height, fh);
            MaterialSurface.cached(g, fx - 1, fy - 1, fw + 2, fh + 2, 3, 0, 0xb0000000, 0, false);
            MaterialSurface.cached(g, fx, fy, fw, fh, 2, 0, MaterialSurface.inspectorInk(), 0, false);
        }
        if (cfg.zoomLevel != shownZoom || original != shownOriginal) {
            shownZoom = cfg.zoomLevel;
            shownOriginal = original;
            previewLabel = mode == Mode.ZOOM ? (original ? "Zoom area" : label) + "  " + shownZoom + "×" : label;
        }
        int bw = mode == Mode.ZOOM ? 116 : compactSight ? 136 : w < 400 ? 156 : 174;
        int bx = left + w - bw - 7, by = y + height - 27;
        int labelWidth = font.width(previewLabel) + 30;
        if (left + labelWidth + 14 <= bx && (mode != Mode.THEME || height >= 88)) {
            MaterialSurface.cached(g, left + 7, by + 1, labelWidth, 18, 4, ThemeManager.withAlpha(face, 0xe0), 0, 0, false);
            MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph(mode == Mode.ZOOM ? "zoom_in" : "visibility"),
                    left + 18, by + 10, 11, fg);
            g.text(font, previewLabel, left + 29, AuroraFontRenderer.textY(font, by, 20), fg, false);
        }
        choices.layout(bx, by, bw, 20);
        choices.renderOverlay(g, bx, by, bw, 20, mx, my);
    }

    private void drawCross(GuiGraphicsExtractor g, AuroraConfig cfg, boolean reach, int x, int y, int extent) {
        int span = reach ? CrosshairGeometry.span(cfg.crosshairIndicatorStyle, cfg.crosshairIndicatorSize,
                cfg.crosshairIndicatorThickness, cfg.crosshairIndicatorGap)
                : CrosshairGeometry.span(cfg.crosshairStyle, cfg.crosshairSize, cfg.crosshairThickness, cfg.crosshairGap);
        CrosshairRenderer.drawConfigured(g, cfg, reach, x, y, Math.min(2f, (float) extent / Math.max(1, span)));
    }

    @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int width) {
        return choices.mouseClicked(mx, my, button);
    }
}
