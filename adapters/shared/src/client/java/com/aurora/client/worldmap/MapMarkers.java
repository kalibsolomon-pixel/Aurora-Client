package com.aurora.client.worldmap;

import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.config.AuroraConfig.WaypointMarker;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiLayerCache;
import com.aurora.client.ui.util.NativeIconGeometry;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;

/** Mapping silhouettes use Aurora's physical-pixel rasterizer and tintable cached layers.
 * The current pose is resolved before painting: fractional HUD scales retain native edges. */
public final class MapMarkers {
    private static final int MAX_TEMPLATES = 128, MAX_PIXELS = 4 * 1024 * 1024;
    private static final Long2ObjectLinkedOpenHashMap<Template> templates = new Long2ObjectLinkedOpenHashMap<>(2);
    private static final int KEEP_FRAMES = 120;
    private static int pixels;
    private static final long[] lastArrowPose = {Long.MIN_VALUE, Long.MIN_VALUE};
    private static final class Template {
        final UiLayerCache cache = new UiLayerCache();
        final int width, height;
        long used;
        Template(int width, int height) { this.width = width; this.height = height; }
    }
    private MapMarkers() {}
    public static float density(GuiGraphicsExtractor g) {
        return Minecraft.getInstance().getWindow().getGuiScale() * (float) Math.hypot(g.pose().m00(), g.pose().m01());
    }
    public static int pixelX(GuiGraphicsExtractor g, float x, float y) {
        return Math.round((g.pose().m00() * x + g.pose().m10() * y + g.pose().m20()) * Minecraft.getInstance().getWindow().getGuiScale());
    }
    public static int pixelY(GuiGraphicsExtractor g, float x, float y) {
        return Math.round((g.pose().m01() * x + g.pose().m11() * y + g.pose().m21()) * Minecraft.getInstance().getWindow().getGuiScale());
    }
    public static void blitPixels(GuiGraphicsExtractor g, UiLayerCache cache, int x, int y, int width, int height, int tint) {
        blitPixels(g, cache, x, y, width, height, tint, Minecraft.getInstance().getWindow().getGuiScale());
    }
    public static void blitPixels(GuiGraphicsExtractor g, UiLayerCache cache, int x, int y, int width, int height, int tint, float gui) {
        float inv = 1f / gui;
        g.pose().pushMatrix(); g.pose().identity(); g.pose().scale(inv, inv);
        cache.blitDevice(g, x, y, width, height, tint);
        g.pose().popMatrix();
    }
    /** Snaps a label's baseline to the device grid, preserving the configured font/scale. */
    public static void text(GuiGraphicsExtractor g, net.minecraft.client.gui.Font font, String text,
                            float x, float y, int color, boolean shadow) {
        float gui = Minecraft.getInstance().getWindow().getGuiScale();
        float scale = density(g) / gui;
        int px = pixelX(g, x, y), py = pixelY(g, x, y);
        g.pose().pushMatrix(); g.pose().identity(); g.pose().translate(px / gui, py / gui); g.pose().scale(scale, scale);
        g.text(font, text, 0, 0, color, shadow);
        g.pose().popMatrix();
    }
    /** Run even when the last map closes and no more marker draws arrive. */
    public static void beginFrame(long frame) {
        // Every hit moves to the back, so a live oldest entry means all later entries are live too.
        while (!templates.isEmpty() && frame - oldest().used > KEEP_FRAMES) {
            removeOldest().cache.dispose();
        }
    }

    private static Template oldest() {
        return templates.get(templates.firstLongKey());
    }

    private static Template removeOldest() {
        Template old = templates.removeFirst();
        pixels -= old.width * old.height;
        return old;
    }

    public static void dispose() {
        for (Template t : templates.values()) t.cache.dispose();
        templates.clear(); pixels = 0; java.util.Arrays.fill(lastArrowPose, Long.MIN_VALUE);
    }
    private static void layer(GuiGraphicsExtractor g, float cx, float cy, float width, float height,
                               float radius, int kind, int color) {
        layer(g, cx, cy, width, height, radius, kind, color, 0);
    }
    private static void layer(GuiGraphicsExtractor g, float cx, float cy, float width, float height,
                               float radius, int kind, int color, int direction) {
        long frame = GlassSurface.frame();
        float d = density(g), gui = Minecraft.getInstance().getWindow().getGuiScale();
        int pw = Math.max(2, Math.round(width * d)), ph = Math.max(2, Math.round(height * d));
        int canvasW = NativeIconGeometry.canvasSize(pw, 1) + 2;
        int canvasH = NativeIconGeometry.canvasSize(ph, 1) + 2;
        int pr = Math.round(radius * d), stroke = Math.max(1, Math.round(d * .75f));
        long key = (long) pw << 44 | (long) ph << 28
                | (kind == 4 ? (long) direction << 8 | 4 : (long) pr << 16 | (long) stroke << 8 | kind);
        Template t = templates.getAndMoveToLast(key);
        if (t == null) {
            // Release only entries from completed frames; never a texture referenced this frame.
            while ((templates.size() >= MAX_TEMPLATES || pixels + canvasW * canvasH > MAX_PIXELS)
                    && !templates.isEmpty() && oldest().used != frame) {
                removeOldest().cache.retire();
            }
            if (pixels + canvasW * canvasH > MAX_PIXELS || templates.size() >= MAX_TEMPLATES) {
                // Same engine/quality when an unusually large HUD exhausts the bounded cache.
                float x = pixelX(g, cx, cy) / gui, y = pixelY(g, cx, cy) / gui;
                g.pose().pushMatrix(); g.pose().identity();
                paint(g, x - pw / gui / 2, y - ph / gui / 2, pw / gui, ph / gui, pr / gui, stroke / gui, kind, color, direction);
                g.pose().popMatrix(); return;
            }
            t = new Template(canvasW, canvasH); t.cache.ensureSize(canvasW, canvasH); t.cache.clear();
            RenderUtil.RectSink previous = RenderUtil.beginCapture(t.cache.sink());
            // RenderUtil captures at the active menu scale, which can differ from the HUD scale.
            float raster = MenuScaleContext.activeScale();
            try { paint(g, (canvasW - pw) / (2 * raster), (canvasH - ph) / (2 * raster),
                    pw / raster, ph / raster, pr / raster, stroke / raster, kind, -1, direction); }
            finally { RenderUtil.endCapture(previous); }
            t.cache.commit(key); templates.putAndMoveToLast(key, t); pixels += canvasW * canvasH;
        }
        t.used = frame;
        blitPixels(g, t.cache, pixelX(g, cx, cy) - t.width / 2, pixelY(g, cx, cy) - t.height / 2, t.width, t.height, color);
    }
    private static void paint(GuiGraphicsExtractor g, float x, float y, float w, float h, float r, float stroke, int kind, int color, int direction) {
        if (kind == 1) RenderUtil.drawRoundedOutlineAA(g, x, y, w, h, r, stroke, color);
        else if (kind == 2) {
            RenderUtil.drawRoundedRectAA(g, x + w * .4f, y, w * .2f, h, w * .1f, color);
            RenderUtil.drawRoundedRectAA(g, x, y + h * .4f, w, h * .2f, h * .1f, color);
        } else if (kind == 3) {
            RenderUtil.drawTriangleAA(g, x + w / 2, y, x + w, y + h / 2, x, y + h / 2, color);
            RenderUtil.drawTriangleAA(g, x, y + h / 2, x + w, y + h / 2, x + w / 2, y + h, color);
        } else if (kind == 4) {
            double angle = direction * Math.PI / 32768;
            arrow(g, x + w / 2, y + h / 2, (float) Math.cos(angle), (float) Math.sin(angle), w * 6 / 14, 0xE0181A1F);
            arrow(g, x + w / 2, y + h / 2, (float) Math.cos(angle), (float) Math.sin(angle), w * 4.25f / 14, -1);
        } else RenderUtil.drawRoundedRectAA(g, x, y, w, h, r, color);
    }
    public static void waypoint(GuiGraphicsExtractor g, float x, float y, Waypoint waypoint, boolean selected) {
        int color = waypoint.color | 0xFF000000;
        String glyph = IconCatalog.glyph(waypoint.icon);
        boolean square = glyph.isEmpty() && waypoint.marker == WaypointMarker.SQUARE;
        if (selected) layer(g, x, y, 12, 12, square ? 2.5f : 6, 1, 0xFFFFFFFF);
        // Give very dark markers a light backing so their shape remains legible.
        int backing = darkMarker(color) ? 0xFFE2E6ED : 0xD0181A1F;
        if (!glyph.isEmpty()) {
            layer(g, x, y, 10, 10, 5, 0, backing);
            float gui = Minecraft.getInstance().getWindow().getGuiScale();
            float em = 9 * density(g) / gui;
            float cx = pixelX(g, x, y) / gui, cy = pixelY(g, x, y) / gui;
            g.pose().pushMatrix();
            g.pose().identity();
            boolean drawn = MaterialIconRenderer.drawIconBudgeted(g, Minecraft.getInstance().font, glyph, cx, cy, em, color);
            g.pose().popMatrix();
            if (drawn) return;
        } else layer(g, x, y, 8, 8, square ? 1.5f : 4, 0, backing);
        int kind = waypoint.death || waypoint.marker == WaypointMarker.CROSS ? 2 : square ? 0 : 3;
        layer(g, x, y, 5, 5, square ? .75f : 0, kind, color);
    }
    private static boolean darkMarker(int color) {
        return 3 * ((color >> 16) & 255) + 6 * ((color >> 8) & 255) + (color & 255) < 660;
    }
    public static void dot(GuiGraphicsExtractor g, float x, float y, int color) { layer(g, x, y, 3, 3, 1.5f, 0, color); }
    public static void labelPlate(GuiGraphicsExtractor g, float cx, float cy, float width, float height, int color) {
        float radius = AuroraTheme.RADIUS_SMALL * .5f;
        layer(g, cx, cy, width, height, radius, 0, 0xB0181A1F);
        layer(g, cx, cy, width, height, radius, 1, 0xD0000000 | (color & 0xffffff));
    }
    /** Independent square-edged plates for a waypoint's item and caption. */
    public static void hudPlate(GuiGraphicsExtractor g, int x, int y, int width, int height,
                                int color, WaypointLabel label, boolean selected) {
        float cx = x + width * .5f, cy = y + height * .5f;
        int ink = darkMarker(color) ? 0xFFE2E6ED : color | 0xFF000000;
        int fill = switch (label.background()) {
            case TINT -> 0xBC000000 | ((color & 0xFEFEFE) >>> 1);
            case DARK -> 0xC4101217;
            case NONE -> 0;
        };
        if (fill != 0) layer(g, cx, cy, width, height, 0, 0, fill);
        if (label.outline()) {
            layer(g, cx, cy, width, height, 0, 1, ink);
            if (selected) layer(g, cx, cy, width - 2, height - 2, 0, 1, 0xB0FFFFFF);
        }
    }
    public static void player(GuiGraphicsExtractor g, float x, float y, double dx, double dz) {
        player(g, x, y, dx, dz, 0);
    }
    public static void minimapPlayer(GuiGraphicsExtractor g, float x, float y, double dx, double dz) {
        player(g, x, y, dx, dz, 1);
    }
    private static void player(GuiGraphicsExtractor g, float x, float y, double dx, double dz, int view) {
        float d = density(g), gui = Minecraft.getInstance().getWindow().getGuiScale(), scale = d / gui;
        int direction = directionCode(dx, dz);
        long pose = (long) Math.round(14 * d) << 32 | direction;
        boolean unchanged = lastArrowPose[view] == pose;
        lastArrowPose[view] = pose;
        if (unchanged) {
            layer(g, x, y, 14, 14, 0, 4, -1, direction);
            return;
        }
        float cx = pixelX(g, x, y) / gui, cy = pixelY(g, x, y) / gui;
        g.pose().pushMatrix(); g.pose().identity();
        arrow(g, cx, cy, (float) dx, (float) dz, 6 * scale, 0xE0181A1F);
        arrow(g, cx, cy, (float) dx, (float) dz, 4.25f * scale, 0xFFFFFFFF);
        g.pose().popMatrix();
    }
    /** Sub-hundredth-pixel equivalence at supported sizes, avoiding floating-point
     * cancellation noise in heading-up mode. Turning arrows still rasterize live. */
    static int directionCode(double dx, double dy) {
        return (int) Math.round(Math.atan2(dy, dx) * 32768 / Math.PI) & 65535;
    }
    private static void arrow(GuiGraphicsExtractor g, float x, float y, float dx, float dy, float size, int color) {
        RenderUtil.drawTriangleAA(g, x + dx * size, y + dy * size,
                x - dx * size * .6f - dy * size * .6f, y - dy * size * .6f + dx * size * .6f,
                x - dx * size * .6f + dy * size * .6f, y - dy * size * .6f - dx * size * .6f, color);
    }
}
