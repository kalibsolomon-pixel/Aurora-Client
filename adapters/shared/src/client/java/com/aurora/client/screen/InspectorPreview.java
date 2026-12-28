package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.HitboxSettings;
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
import com.aurora.client.ui.util.NativeShapeRenderer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import org.joml.Matrix3x2f;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.Arrays;
import java.util.List;

/** Stable preview scenery from Aurora's captures, independent of the active resource pack. */
final class InspectorPreview extends FeatureSetting {
    enum Mode { ZOOM, CROSSHAIR, THEME }

    private static final Identifier[] SCENES = {
        Identifier.fromNamespaceAndPath("aurora", "textures/preview/polar_ocean.png"),
        Identifier.fromNamespaceAndPath("aurora", "textures/preview/cherry_grove.png"),
        Identifier.fromNamespaceAndPath("aurora", "textures/preview/violet_mesa.png")
    };
    private final Mode mode;
    private final InspectorHudPreview hudPreview;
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

    /** Returns a live HUD preview for supported feature IDs, or {@code null} when handled elsewhere or unsupported. */
    static InspectorPreview forFeature(String id) {
        InspectorHudPreview.Kind kind = InspectorHudPreview.forFeature(id);
        return kind == null ? null : new InspectorPreview(kind);
    }

    InspectorPreview(Mode mode) {
        super("Preview");
        this.mode = mode;
        this.hudPreview = null;
        this.label = switch (mode) {
            case ZOOM -> "Zoom preview";
            case CROSSHAIR -> "Crosshair preview";
            case THEME -> "Theme preview";
        };
        this.previewLabel = this.label;
        boolean zoom = mode == Mode.ZOOM;
        original = previousOriginal = zoom;
        choices = createChoices(zoom);
    }

    private InspectorPreview(InspectorHudPreview.Kind kind) {
        super("Preview");
        this.mode = null;
        this.hudPreview = new InspectorHudPreview(kind);
        this.label = kind.label;
        this.previewLabel = this.label;
        this.choices = createChoices(false);
    }

    void hitboxSelection(java.util.function.Supplier<HitboxSettings.Type> selection) {
        hudPreview.hitboxSelection = selection;
    }

    void resetTransientState() {
        scene = 0;
        previousScene = 0;
        boolean zoom = mode == Mode.ZOOM;
        original = previousOriginal = zoom;
        sight = Sight.NORMAL;
        fade.snap(1, 0L);
    }

    private SegmentedControl createChoices(boolean zoom) {
        return new SegmentedControl(zoom ? new String[]{"Normal", "Zoom"} : new String[]{"Ocean", "Grove", "Mesa"},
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
        if (hudPreview != null) {
            preferredHeight = InspectorHudPreview.preferredHeight(h, hudPreview.kind());
            return;
        }
        // Allow room for the 1.5x frame and use a little of the short Zoom page's spare height.
        preferredHeight = mode == Mode.ZOOM ? Math.max(110, h + Math.max(0, h - 116)) : Math.min(128, h);
    }
    @Override public int baseHeight() {
        if (hudPreview != null) return InspectorHudPreview.preferredHeight(preferredHeight, hudPreview.kind());
        if (mode != Mode.CROSSHAIR) return preferredHeight;
        return sightHeight(Math.min(110, preferredHeight));
    }
    @Override public int height() { return baseHeight(); }

    // Leave a clear strip between the bottom arm and the scene controls.
    static int sightHeight(int preferred) {
        return Math.max(92, preferred);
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
    // Packed as 5 ints per strip (x, y, w, h, opacity) to avoid per-strip object allocations.
    private int[] stripData = new int[256];
    private int stripCount;
    private int clipWidth, clipHeight;
    private float clipRadius;
    private int themeTextStyle = Integer.MIN_VALUE;
    private Component themeCrosshairTitle, themeCrosshairSubtitle;

    private void addStrip(int l, int t, int r, int b, int color) {
        int base = stripCount * 5;
        if (base + 5 > stripData.length) stripData = Arrays.copyOf(stripData, stripData.length * 2);
        stripData[base] = l;
        stripData[base + 1] = t;
        stripData[base + 2] = r - l;
        stripData[base + 3] = b - t;
        stripData[base + 4] = color >>> 24;
        stripCount++;
    }

    private void updateClip(int width, int height, float radius) {
        if (width == clipWidth && height == clipHeight && radius == clipRadius) return;
        clipWidth = width;
        clipHeight = height;
        clipRadius = radius;
        // A deferred scene may still hold the previous silhouette after a resize.
        if (stripCount != 0) stripData = new int[stripData.length];
        stripCount = 0;
        ShapeRasterizer.drawRoundedRectAA(this::addStrip, 1, 0, 0, width, height, radius, -1);
    }

    private void scenery(GuiGraphicsExtractor g, int x, int y, int w, int index, double zoom, int alpha) {
        // Cover the frame without stretching. Keep Zoom's crop aligned with the Normal outline.
        int height = height();
        float units = Math.min(1152f / w, 576f / height);
        float u = w * units / (float) zoom, v = height * units / (float) zoom;
        int offset = zoom > 1 ? zoomTop(height, (int) Math.round(height / zoom)) : 0;
        float sourceY = (576 - height * units) / 2 + offset * units;
        if (alpha <= 0) return;
        float scale = MenuScaleContext.activeScale();
        int pw = Math.round(w * scale), ph = Math.round(height * scale);
        if (pw <= 0 || ph <= 0) return;
        updateClip(pw, ph, PREVIEW_RADIUS * scale);
        float du = u * (float) UV / pw, dv = v * (float) UV / ph;
        float baseU = (1152 - u) * .5f * UV, baseV = sourceY * UV;
        var pose = new Matrix3x2f(g.pose()).scale(1f / scale).translate(Math.round(x * scale), Math.round(y * scale));
        var scissor = g.scissorStack.peek();
        var bounds = new ScreenRectangle(0, 0, pw, ph).transformMaxBounds(pose);
        if (scissor != null) bounds = scissor.intersection(bounds);
        if (bounds == null) return;
        var resolved = com.aurora.client.ui.util.AsyncPreviewTextures.resolveOrNull(SCENES[index]);
        if (resolved == null) {
            MaterialSurface.cached(g, x, y, w, height, PREVIEW_RADIUS,
                    MaterialSurface.color(ThemeToken.MATERIAL_SUNKEN) | 0xff000000, 0, 0, false);
            return;
        }
        var setup = NativeShapeRenderer.sceneTexture(resolved);
        g.guiRenderState.addGuiElement(new Scene(pose, setup, scissor, bounds, stripData, stripCount,
                baseU, baseV, du, dv, alpha));
    }

    // All disjoint strips use the same texture. Submit one GUI element per scene so
    // layering does a single intersection search, including during a cross-fade.
    private record Scene(Matrix3x2f pose, TextureSetup textureSetup, ScreenRectangle scissorArea,
                         ScreenRectangle bounds, int[] data, int count, float baseU, float baseV,
                         float du, float dv, int alpha) implements NativeShapeRenderer.TexturedQuads {
        @Override public void buildVertices(VertexConsumer out) {
            for (int i = 0; i < count * 5; i += 5) {
                int x = data[i], y = data[i + 1], w = data[i + 2], h = data[i + 3];
                int tint = ((alpha * data[i + 4] + 127) / 255 << 24) | 0xffffff;
                float u = baseU + x * du, v = baseV + y * dv;
                float u0 = u / (1152 * UV), v0 = v / (576 * UV);
                float u1 = (u + Math.round(w * du)) / (1152 * UV);
                float v1 = (v + Math.round(h * dv)) / (576 * UV);
                out.addVertexWith2DPose(pose, x, y).setUv(u0, v0).setColor(tint);
                out.addVertexWith2DPose(pose, x, y + h).setUv(u0, v1).setColor(tint);
                out.addVertexWith2DPose(pose, x + w, y + h).setUv(u1, v1).setColor(tint);
                out.addVertexWith2DPose(pose, x + w, y).setUv(u1, v0).setColor(tint);
            }
        }
    }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int width, int mx, int my) {
        Minecraft mc = Minecraft.getInstance();
        var font = mc.font;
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
        if (hudPreview != null) {
            int stageX = left + 14;
            int stageY = y + 10;
            int stageW = Math.max(1, w - 28);
            int stageH = Math.max(1, height - 47);
            String emptyNotice;
            boolean wasDrawingHud = AuroraFontRenderer.isDrawingHud();
            AuroraFontRenderer.setDrawingHud(true);
            try {
                emptyNotice = hudPreview.render(g, mc, cfg, stageX, stageY, stageW, stageH);
            } finally {
                AuroraFontRenderer.setDrawingHud(wasDrawingHud);
            }
            if (emptyNotice != null) {
                String fitted = AuroraFontRenderer.ellipsizeCaption(font, emptyNotice, Math.max(1, stageW - 16));
                var caption = AuroraFontRenderer.caption(fitted);
                int pillW = font.width(caption) + 16;
                int pillH = 18;
                int pillX = stageX + (stageW - pillW) / 2;
                int pillY = stageY + (stageH - pillH) / 2;
                MaterialSurface.cached(g, pillX, pillY, pillW, pillH, 4, ThemeManager.withAlpha(face, 0xd8), 0, 0, false);
                g.text(font, caption, pillX + 8, AuroraFontRenderer.captionTextY(font, pillY, pillH),
                        MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
            }
        } else if (mode == Mode.CROSSHAIR) {
            drawCross(g, cfg, sight == Sight.REACH, cx, y + (height - 30) / 2, sightExtent(height));
        } else if (mode == Mode.THEME) {
            boolean detailed = height >= 82;
            int half = detailed ? 21 : 15;
            int center = Math.min(cy, y + height - 31 - half);
            int sk = AuroraFontRenderer.styleKey();
            if (themeTextStyle != sk || themeCrosshairTitle == null) {
                themeTextStyle = sk;
                themeCrosshairTitle = AuroraFontRenderer.role("Crosshair", AuroraFontRenderer.Role.HEADING);
                themeCrosshairSubtitle = AuroraFontRenderer.caption("Shape, size and color");
            }
            MaterialSurface.cached(g, cx - 98, center - half, 196, half * 2, 7,
                    MaterialSurface.color(ThemeToken.WINDOW_FILL), 0x44ffffff, 0, false);
            MaterialIconRenderer.drawIcon(g, font, FeatureIcons.get("crosshair"),
                    cx - 79, center, 16, MaterialSurface.inspectorInk());
            g.text(font, themeCrosshairTitle, cx - 62,
                    AuroraFontRenderer.roleTextY(font, center - (detailed ? 15 : 8), 16, AuroraFontRenderer.Role.HEADING), fg, false);
            if (detailed) g.text(font, themeCrosshairSubtitle, cx - 62,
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
        if (mode == Mode.CROSSHAIR) previewLabel = sight == Sight.NORMAL ? "Normal crosshair"
                : cfg.crosshairIndicatorEnabled ? "Reach Indicator" : "Reach Indicator (off)";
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

    /** The two crosshairs. The chosen one is drawn in the scene and edited in the rows below it. */
    enum Sight { NORMAL, REACH }
    private Sight sight = Sight.NORMAL;

    Sight sight() { return sight; }
    void sight(Sight value) { sight = value; }

    FeatureSetting sightSelector() {
        return new com.aurora.client.screen.setting.SegmentedSetting<>("Edit", Sight.class,
                () -> sight, value -> sight = value,
                value -> value == Sight.NORMAL ? "Normal crosshair" : "Reach Indicator").besideLabel()
                .description("Choose which crosshair to preview and edit. The Reach Indicator replaces the normal one when a target is in reach.");
    }

    private static final net.minecraft.resources.Identifier ATTACK_BACKGROUND =
            net.minecraft.resources.Identifier.withDefaultNamespace("hud/crosshair_attack_indicator_background");
    private static final net.minecraft.resources.Identifier ATTACK_PROGRESS =
            net.minecraft.resources.Identifier.withDefaultNamespace("hud/crosshair_attack_indicator_progress");

    private void drawCross(GuiGraphicsExtractor g, AuroraConfig cfg, boolean reach, int x, int y, int extent) {
        int span = reach ? CrosshairGeometry.span(cfg.crosshairIndicatorStyle, cfg.crosshairIndicatorSize,
                cfg.crosshairIndicatorThickness, cfg.crosshairIndicatorGap)
                : CrosshairGeometry.span(cfg.crosshairStyle, cfg.crosshairSize, cfg.crosshairThickness, cfg.crosshairGap);
        float zoom = Math.min(2f, (float) extent / Math.max(1, span));
        if (!cfg.crosshairAttackIndicatorEnabled) {
            CrosshairRenderer.drawConfigured(g, cfg, reach, x, y, zoom);
            return;
        }
        var layout = reach
                ? com.aurora.client.hud.CrosshairAttackIndicator.layout(cfg.crosshairAttackIndicatorSize,
                        cfg.crosshairIndicatorStyle, cfg.crosshairIndicatorSize, cfg.crosshairIndicatorThickness,
                        cfg.crosshairIndicatorGap, cfg.crosshairIndicatorCustomWidth, cfg.crosshairIndicatorCustomHeight)
                : com.aurora.client.hud.CrosshairAttackIndicator.layout(cfg.crosshairAttackIndicatorSize,
                        cfg.crosshairStyle, cfg.crosshairSize, cfg.crosshairThickness,
                        cfg.crosshairGap, cfg.crosshairCustomWidth, cfg.crosshairCustomHeight);
        zoom = Math.min(zoom, (extent / 2f + 14) / (layout.top() + 4 * layout.scale()));
        CrosshairRenderer.drawConfigured(g, cfg, reach, x, y, zoom);
        g.pose().pushMatrix();
        try {
            g.pose().translate(x, y + layout.top() * zoom);
            g.pose().scale(layout.scale() * zoom, layout.scale() * zoom);
            g.blitSprite(com.aurora.client.adapter.NativePipelines.CROSSHAIR, ATTACK_BACKGROUND, -8, 0, 16, 4);
            g.blitSprite(com.aurora.client.adapter.NativePipelines.CROSSHAIR, ATTACK_PROGRESS,
                    16, 4, 0, 0, -8, 0, 11, 4);
        } finally {
            g.pose().popMatrix();
        }
    }

    @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int width) {
        if (hudPreview != null && button == 0 && hudPreview.toggleKeyGroup(mx, my)) return true;
        return choices.mouseClicked(mx, my, button);
    }
}
