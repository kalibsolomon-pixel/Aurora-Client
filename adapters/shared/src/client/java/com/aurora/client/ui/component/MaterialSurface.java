package com.aurora.client.ui.component;

import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.ui.util.NativeShapeRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.SwitchGeometry;
import com.aurora.client.ui.util.UiLayerCache;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.util.AuroraShapes;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.Minecraft;
import com.aurora.client.theme.MaterialLighting.Glaze;
import com.aurora.client.theme.MaterialLighting.Profile;
import com.aurora.client.theme.UnifiedPalette;
import com.aurora.client.theme.WindowBevel;

/** Shared cached material for parent faces, embedded controls and opaque floating layers.
 * The parent alone captures the backdrop before dim; its neutral face/boundary
 * is painted after dim. Selection is a soft wash and one accent edge, primary is a readable
 * strong action. No child allocates another blur output. Control lighting is baked into opaque templates.
 */
public final class MaterialSurface {

    private MaterialSurface() {}

    /** Local neutral tint over a parent material; not a second opacity control. */
    static final int EMBEDDED_ALPHA = 0x24;

    /** Windowed tools share the inspector chrome without taking on its two-pane layout. */
    public static final int WINDOW_RADIUS = 10;

    public static final int CARD_RADIUS = 7;
    public static final int FIELD_RADIUS = 4;

    /** Visual treatment is independent of menu scaling and the parent's glass pass. */
    public static boolean inspector() {
        return unified();
    }

    private static long inkGeneration = Long.MIN_VALUE;
    private static int ink, thumb, selection, selectionBorder, inactiveTrack;

    public static int inspectorSelectionBorder() {
        refreshInspectorColors();
        return selectionBorder;
    }

    public static int inspectorSelection() {
        refreshInspectorColors();
        return selection;
    }

    public static int inspectorTrack() {
        refreshInspectorColors();
        return inactiveTrack | 0xff000000;
    }

    public static int inspectorThumb() {
        refreshInspectorColors();
        return thumb;
    }

    /** Markers need 3:1, but navigation and small headings need stronger contrast against the tinted section behind them. */
    public static int inspectorInk() {
        refreshInspectorColors();
        return ink;
    }

    private static void refreshInspectorColors() {
        long generation = ThemeManager.generation();
        if (generation != inkGeneration) {
            int marker = color(ThemeToken.ACCENT);
            int text = color(ThemeToken.ON_BACKGROUND);
            int background = AuroraAnim.lerpArgb(color(ThemeToken.MATERIAL_PANEL), text, .08f);
            // Resolve once per theme. A zero-value slider still needs a visible travel range.
            inactiveTrack = background;
            for (int i = 1; i <= 20 && UnifiedPalette.contrast(inactiveTrack, background) < 3.25; i++) {
                inactiveTrack = AuroraAnim.lerpArgb(background, text, i / 20f);
            }
            ink = marker;
            for (int i = 1; i <= 10 && UnifiedPalette.contrast(ink, background) < 7; i++) {
                ink = AuroraAnim.lerpArgb(marker, text, i / 10f);
            }
            // A subdued accent should not make an active destination dimmer than its neighbors.
            if (UnifiedPalette.contrast(ink, background) < UnifiedPalette.contrast(text, background) * .8)
                ink = text;
            // Keep the selection keyline subtle and reserve the solid ring for focus.
            boolean subdued = UnifiedPalette.contrast(marker, background) < 3;
            selection = subdued ? ThemeManager.withAlpha(ink, 0x12) : selectedFill();
            selectionBorder = ThemeManager.withAlpha(ink, subdued ? 0x48 : 0x36);
            int onAccent = color(ThemeToken.ON_ACCENT);
            int tinted = AuroraAnim.lerpArgb(onAccent, color(ThemeToken.MATERIAL_PANEL), .7f);
            thumb = UnifiedPalette.contrast(tinted, marker) >= 4.5 ? tinted : onAccent;
            inkGeneration = generation;
        }
    }

    /** Shared outline and corner treatment for editable values, including key and color fields. */
    public static float fieldRadius() {
        return inspector() ? FIELD_RADIUS : AuroraTheme.RADIUS_SMALL;
    }

    public static void inspectorField(GuiGraphicsExtractor g, float x, float y, float w, float h, boolean focused) {
        inspectorField(g, x, y, w, h, fieldRadius(), focused);
    }

    public static void inspectorField(GuiGraphicsExtractor g, float x, float y, float w, float h,
                                      float radius, boolean focused) {
        int border = focused ? ThemeManager.withAlpha(inspectorInk(), radius >= h / 2f ? 0x98 : 0xff)
                : ThemeManager.withAlpha(color(ThemeToken.ON_BACKGROUND), 0x38);
        cached(g, x, y, w, h, radius, color(ThemeToken.MATERIAL_SUNKEN) | 0xff000000, border, 0, false);
    }

    private static net.minecraft.client.gui.screens.Screen lastUnifiedScreen;
    private static long lastUnifiedGen = Long.MIN_VALUE;
    private static boolean lastUnifiedValue;
    private static int warmupUnifiedDepth;

    /** Temporarily enables unified inspector treatment during off-screen title warmup measurement. */
    public static void enterWarmupUnifiedScope() { warmupUnifiedDepth++; }
    public static void exitWarmupUnifiedScope() { if (warmupUnifiedDepth > 0) warmupUnifiedDepth--; }

    /** Production screen context; includes the explicitly Aurora-styled vanilla selection screens. */
    public static boolean unified() {
        if (warmupUnifiedDepth > 0) return true;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return false;
        var screen = com.aurora.client.adapter.NativeUi.screen(mc);
        long gen = ThemeManager.generation();
        if (screen == lastUnifiedScreen && gen == lastUnifiedGen) return lastUnifiedValue;
        boolean value = screen instanceof ThemedScreen ts && ts.unifiedTheme()
                || com.aurora.client.screen.BrowserTheme.applies(screen);
        lastUnifiedScreen = screen;
        lastUnifiedGen = gen;
        lastUnifiedValue = value;
        return value;
    }

    /** Compatibility mapping for material-aware painters. */
    public static int color(ThemeToken token) {
        if (!unified()) return ThemeManager.color(token);
        ThemeToken role = switch (token) {
            case BACKGROUND -> ThemeToken.MATERIAL_CANVAS;
            case SURFACE, WINDOW_FILL -> ThemeToken.MATERIAL_PANEL;
            case SURFACE_VARIANT -> ThemeToken.MATERIAL_RAISED;
            case SURFACE_INSET -> ThemeToken.MATERIAL_SUNKEN;
            case BORDER -> ThemeToken.MATERIAL_BORDER;
            // A window's edge is one step stronger than an inner border (2026-11-14), so its
            // silhouette survives a night scene at the factory 33% Background Opacity.
            case WINDOW_OUTLINE -> ThemeToken.MATERIAL_BORDER_STRONG;
            case BORDER_HOVER -> ThemeToken.MATERIAL_BORDER_STRONG;
            case ON_BACKGROUND, ON_SURFACE -> ThemeToken.MATERIAL_TEXT;
            case ON_BACKGROUND_SECONDARY -> ThemeToken.MATERIAL_TEXT_SECONDARY;
            case ON_BACKGROUND_MUTED, ON_BACKGROUND_FAINT -> ThemeToken.MATERIAL_TEXT_MUTED;
            case ACCENT -> ThemeToken.ACCENT_MARKER;
            default -> token;
        };
        int result = ThemeManager.color(role);
        return token == ThemeToken.WINDOW_FILL ? ThemeManager.color(token) : result;
    }

    /** Outside focus follows the corner family: Square must remain exactly square. */
    public static float outsetRadius(float radius,float outset) {
        return radius==0 ? 0 : radius+outset;
    }

    /** Band cap for a window whose content keeps the shared frame room ({@code UiDensity.FRAME_EDGE}). */
    public static float frameInset(float radius) {
        return WindowBevel.frameInset(radius);
    }

    public static float windowCornerClearance(float radius, float horizontal, float vertical) {
        return WindowBevel.cornerClearance(radius, horizontal, vertical);
    }

    /** Parent finish, after the dim and before content, including when glass capture declined. */
    public static void parent(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius, float contentInset) {
        windowFinish(g, x, y, w, h, radius, contentInset, 1, ThemeToken.WINDOW_FILL);
    }

    /** Parent finish with animated window-open/close visibility alpha (zero re-rasterization). */
    public static void parent(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius, float contentInset, float visibility) {
        windowFinish(g, x, y, w, h, radius, contentInset, visibility, ThemeToken.WINDOW_FILL);
    }

    private static final int WINDOW_PIXEL_BUDGET = 1024 * 1024;

    public static void embeddedFrame(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius,
                                     float contentInset) {
        windowFinish(g, x, y, w, h, radius, contentInset, 1, null);
    }

    /** The fill token also supplies the bevel colour. A null token draws only the window rim. */
    private static void windowFinish(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius,
                                     float contentInset, float visibility, ThemeToken body) {
        if (w <= 0 || h <= 0 || visibility <= 0) return;
        var theme = ThemeManager.current();
        int windowFill = theme.color(body == null ? ThemeToken.WINDOW_FILL : body);
        int fill = body == null ? 0 : windowFill;
        float guiScale = com.aurora.client.ui.util.MenuScaleContext.activeScale();
        int scaleKey = com.aurora.client.ui.util.MenuScaleContext.activeScaleKey();
        int outline = theme.color(ThemeToken.MATERIAL_BORDER_STRONG);
        int pad = WindowBevel.SHADOW_PAD;
        int logicalW = Math.round(w) + 2 * pad, logicalH = Math.round(h) + 2 * pad;
        double scale = Math.min(guiScale, Math.sqrt((double) WINDOW_PIXEL_BUDGET / ((double) logicalW * logicalH)));
        int fullDevW = Math.max(1, (int) Math.round(logicalW * scale));
        int fullDevH = Math.max(1, (int) Math.round(logicalH * scale));
        double pixelSize = Math.max((double) logicalW / fullDevW, (double) logicalH / fullDevH);
        float band = (float) WindowBevel.rasterBandWidth(Math.min(w, h), radius, contentInset, pixelSize);
        // The next glass pass bends the backdrop across exactly this band (windows with their own capture).
        if (body == ThemeToken.WINDOW_FILL) WindowBevel.rememberBand(x, y, w, h, band);
        int capPx = WindowBevel.sliceCapPixels(w, h, radius, band, pixelSize, pad, logicalW, fullDevW);
        int tint = (Math.round(visibility * 255) << 24) | 0xffffff;
        if (capPx > 0) {
            var cache = ensureWindowThreeSlice(w, h, radius, band, pixelSize, windowFill, fill, outline,
                    theme.blurRadius(), pad, logicalW, logicalH, fullDevW, fullDevH, capPx, scaleKey);
            cache.blitWindowThreeSlice(g, Math.round(x) - pad, Math.round(y) - pad, logicalW, logicalH,
                    fullDevW, capPx, capPx, tint);
            return;
        }
        long version = ThemeManager.generation() * 65537L + scaleKey;
        int recipe = Float.floatToIntBits(band) | Integer.MIN_VALUE;
        var cache = TEMPLATES.get(version, fullDevW, fullDevH, w, h, radius, recipe, true, fill, outline);
        if (!cache.isCurrent(version)) {
            cache.ensureSize(fullDevW, fullDevH);
            var finish = WindowBevel.finish(windowFill, outline, theme.blurRadius());
            var raster = new WindowBevel.Raster(w, h, radius, band, pixelSize, finish);
            cache.windowFace(raster, fill, pad, logicalW, logicalH);
            cache.commit(version);
        }
        cache.blitAt(g, Math.round(x) - pad, Math.round(y) - pad, logicalW, logicalH, tint);
    }

    private static UiLayerCache ensureWindowThreeSlice(float w, float h, float radius, float band, double pixelSize,
                                                       int windowFill, int fill, int outline, int blurRadius,
                                                       int pad, int logicalW, int logicalH, int fullDevW, int fullDevH,
                                                       int capPx, int scaleKey) {
        int sliceDevW = capPx + 4 + capPx;
        long version = ThemeManager.generation() * 65537L + scaleKey;
        int recipe = (Float.floatToIntBits(band) & ~1) | Integer.MIN_VALUE | 1;
        var cache = TEMPLATES.get(version, sliceDevW, fullDevH, w, h, radius, recipe, true, fill, outline);
        if (!cache.isCurrent(version)) {
            cache.ensureSize(sliceDevW, fullDevH);
            var finish = WindowBevel.finish(windowFill, outline, blurRadius);
            var raster = new WindowBevel.Raster(w, h, radius, band, pixelSize, finish);
            cache.windowFaceThreeSlice(raster, fill, pad, logicalW, logicalH, fullDevW, capPx, capPx);
            cache.commit(version);
        }
        return cache;
    }

    /** A panel-tone fill under a floating container's text (the HUD editor guide), at {@code alpha}
     * of opaque: keeps its contrast steady where the world behind the window tint changes. */
    public static void panelBacking(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius, float alpha) {
        if (alpha <= 0f) return;
        RenderUtil.drawRoundedRectAA(g, x, y, w, h, radius,
                ThemeManager.withAlpha(color(ThemeToken.MATERIAL_PANEL), Math.round(255 * Math.min(1f, alpha))));
    }

    /** Fixed outline attenuation; independent of Background Opacity. */
    public static final float WINDOW_OUTLINE_ALPHA = .55f;
    public static int windowOutline() {
        int token = color(ThemeToken.WINDOW_OUTLINE);
        return ThemeManager.withAlpha(token, Math.round((token >>> 24) * WINDOW_OUTLINE_ALPHA));
    }

    /** Depth tuning, owner ruling 2026-11-17: HSL points, cached curvature and directional shadows. */
    private static final float PEER_HOVER_ALPHA = .16f;

    private enum Light {
        FLAT(0,0,Profile.FLAT), RAISED(6,0,Profile.RAISED),
        HOVER(8,2,Profile.RAISED), PRESSED(-3,2,Profile.PRESSED),
        INSET(1,5,Profile.INSET), TRACK(3,7,Profile.INSET),
        PRIMARY(6,-4,Profile.RAISED), PRIMARY_LIGHT(3,-4,Profile.RAISED),
        MODULE_ON(14,6,Profile.RAISED), MODULE_OFF(-5,-5,Profile.FLAT),
        MODULE_ON_HOVER(19,11,Profile.RAISED), MODULE_OFF_HOVER(0,0,Profile.FLAT),
        KNOB(0,0,Profile.DOME,1,.23f), OVERLAY(5,-3,Profile.RAISED,2,.28f),
        MODULE_SHADOW(0,0,Profile.FLAT,2,.11f), CONTROL_SHADOW(0,0,Profile.FLAT,1,.08f),
        /** A card lifted by a drag: deeper and softer than any resting elevation. */
        LIFT(0,0,Profile.FLAT,5,.34f);
        final float top, bottom, elevation, shadowAlpha;
        final Profile profile;
        Light(float top,float bottom,Profile profile) { this(top,bottom,profile,0,0); }
        Light(float top,float bottom,Profile profile,float elevation,float shadowAlpha) {
            this.top=top;this.bottom=bottom;this.profile=profile;
            this.elevation=elevation;this.shadowAlpha=shadowAlpha;
        }
        /** Tiered ceramic (owner, 2026-12-07): emphasis faces are glazed, neutral raised faces satin. */
        Glaze glaze() {
            return switch(this) {
                case PRIMARY,PRIMARY_LIGHT,MODULE_ON,MODULE_ON_HOVER,KNOB -> Glaze.CERAMIC;
                case RAISED,HOVER,OVERLAY -> Glaze.SATIN;
                default -> Glaze.NONE;
            };
        }
    }

    /** Stable endpoint templates; transitions blend textures rather than issuing live face fills. */
    public static void control(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,
                               boolean selected,boolean disabled,boolean primary,float hover,float press) {
        if (inspector() && !primary) {
            int ink = color(ThemeToken.ON_BACKGROUND);
            cached(g, x, y, w, h, Math.max(radius, Math.min(6, h / 2)),
                    selected ? inspectorSelection() : ThemeManager.withAlpha(ink, disabled ? 0x08 : 0x10),
                    selected ? inspectorInk() : ThemeManager.withAlpha(ink, hover > 0 && !disabled ? 0x60 : 0x18),
                    0, false);
            return;
        }
        int base=ThemeManager.color(disabled ? ThemeToken.MATERIAL_PANEL : primary ? ThemeToken.ACTION_STRONG : ThemeToken.MATERIAL_RAISED);
        int over=ThemeManager.color(primary ? ThemeToken.ACTION_HOVER : ThemeToken.MATERIAL_HOVER);
        int down=ThemeManager.color(primary ? ThemeToken.ACTION_PRESSED : ThemeToken.MATERIAL_PRESSED);
        controlColors(g,x,y,w,h,radius,base,over,down,selected,disabled,primary,hover,press,200);
    }

    /** Colour endpoints also support the existing destructive button behaviour. */
    public static void controlColors(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,
                                     int base,int over,int down,boolean selected,boolean disabled,boolean primary,
                                     float hover,float press,int kind) {
        if(!disabled && press<1) cached(g,x,y,w,h,radius,0,0,80,false,1-press,Light.CONTROL_SHADOW);
        // contrast against black = (luminance + .05)/.05; >11 means ON_ACTION luminance >.5.
        Light actionLight=UnifiedPalette.contrast(ThemeManager.color(ThemeToken.ON_ACTION),0xff000000)>11
                ? Light.PRIMARY_LIGHT : Light.PRIMARY;
        int edge=selected && !disabled ? ThemeManager.color(ThemeToken.ACCENT_MARKER) : 0;
        int state=kind+(selected ? 8 : 0);
        // A settled state needs one face blit; stacking both endpoints would double AA coverage.
        // Disabled keeps its raised form in the panel tone, without the shadow (2026-11-17): a flat
        // panel-tone face vanished into the window, so an unavailable "+" read as a bare glyph.
        if(disabled || hover<1 && press<1)
            depth(g,x,y,w,h,radius,base,edge,state,primary && !disabled ? actionLight : Light.RAISED,1);
        if(disabled) return;
        if(hover>0 && press<1) depth(g,x,y,w,h,radius,over,edge,state+1,primary ? actionLight : Light.HOVER,Math.min(1,hover));
        if(press>0) depth(g,x,y,w,h,radius,down,edge,state+2,Light.PRESSED,Math.min(1,press));
    }

    public static void inset(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,boolean disabled) {
        depth(g,x,y,w,h,radius,ThemeManager.color(disabled ? ThemeToken.MATERIAL_PANEL : ThemeToken.MATERIAL_SUNKEN),
                0,240,disabled ? Light.FLAT : Light.INSET,1);
        if(disabled) disabledWell(g,x,y,w,h,radius);
    }

    /** Slider wells use the brighter +3 -> +7 recipe; accent fill remains the caller's. */
    public static void sliderTrack(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,boolean disabled) {
        depth(g,x,y,w,h,radius,ThemeManager.color(disabled ? ThemeToken.MATERIAL_PANEL : ThemeToken.MATERIAL_SUNKEN),
                0,241,disabled ? Light.FLAT : Light.TRACK,1);
        if(disabled) disabledWell(g,x,y,w,h,radius);
    }

    /**
     * Aurora Launcher's groove between rows and groups (polish sweep 2026-12-11): one dark device
     * pixel (black 45%) over one light device pixel (white 6%), a cut into the surface rather than
     * a drawn line. Snapped to device pixels at any Menu size; {@code y} is the groove's top.
     */
    public static void groove(GuiGraphicsExtractor g, float x, float y, float w) {
        float s = com.aurora.client.ui.util.MenuScaleContext.activeScale();
        int dx = Math.round(x * s), dy = Math.round(y * s), dr = Math.round((x + w) * s);
        g.pose().pushMatrix();
        g.pose().scale(1 / s, 1 / s);
        g.fill(dx, dy, dr, dy + 1, 0x73000000);
        g.fill(dx, dy + 1, dr, dy + 2, 0x0FFFFFFF);
        g.pose().popMatrix();
    }

    /** Wash on the OFF well: a step lighter than the glass it sits in, so the well reads. */
    private static final int WELL_WASH_ALPHA = 0x16;

    /**
     * A disabled well keeps its outline (polish sweep 2026-12-11): the flat panel fill alone matched
     * the window, so a disabled switch or slider showed only its knob and read as a stray square,
     * and a disabled text field vanished.
     */
    private static void disabledWell(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius) {
        RenderUtil.drawRoundedRectAA(g,x,y,w,h,radius,ThemeManager.withAlpha(color(ThemeToken.ON_BACKGROUND),WELL_WASH_ALPHA));
    }

    /** One snapped origin for the well, its rim and the thumb, even at fractional menu scales. */
    static void switchTrack(GuiGraphicsExtractor g, float x, float y, float w, float h,
                            float on, float hover, boolean disabled, boolean focused) {
        float scale = MenuScaleContext.activeScale();
        int height = Math.max(6, Math.round(h * scale));
        int width = Math.max(height, Math.round(w * scale));
        int gap = SwitchGeometry.inset(height, focused && !disabled);
        int diameter = height - 2 * gap;
        int travel = SwitchGeometry.travel(width, height, on);
        int well = color(ThemeToken.MATERIAL_SUNKEN);
        int accent = color(ThemeToken.ACCENT);
        int face = AuroraAnim.lerpArgb(well, accent, disabled ? .35f * on : on);
        int edge = AuroraAnim.lerpArgb(face, color(ThemeToken.ON_BACKGROUND),
                disabled ? .2f : (.45f * (1 - on) + .18f * hover));
        int off = AuroraAnim.lerpArgb(KNOB_FACE, color(ThemeToken.MATERIAL_PANEL), .28f);
        int knob = disabled ? color(ThemeToken.ON_BACKGROUND_MUTED) : AuroraAnim.lerpArgb(off, inspectorThumb(), on);

        int originX = Math.round((x + w * .5f) * scale - width * .5f);
        int originY = Math.round((y + h * .5f) * scale - height * .5f);
        int rim = edge == face ? 0 : Math.max(1, Math.round(scale * .6f));

        // GPU SDF fast path: zero NativeImage / DynamicTexture allocations for switch capsules.
        if (!RenderUtil.isCapturing()) {
            float inv = 1f / scale;
            float ox = originX * inv, oy = originY * inv;
            float outerR = (height * .5f) * inv;
            boolean ok = rim == 0 || NativeShapeRenderer.draw(g, scale, ox, oy, width * inv, height * inv, outerR, 0f, edge | 0xff000000, false);
            if (ok) {
                float innerW = (width - 2 * rim) * inv, innerH = (height - 2 * rim) * inv;
                ok = NativeShapeRenderer.draw(g, scale, ox + rim * inv, oy + rim * inv, innerW, innerH, innerH * .5f, 0f, face | 0xff000000, false);
                if (ok) {
                    float d = diameter * inv;
                    if (NativeShapeRenderer.draw(g, scale, ox + (gap + travel) * inv, oy + gap * inv, d, d, d * .5f, 0f, knob | 0xff000000, false)) {
                        return;
                    }
                }
            }
        }

        g.pose().pushMatrix();
        try {
            g.pose().scale(1f / scale, 1f / scale);
            // Snap the center after sizing so odd rows and half-pixel heights stay aligned.
            g.pose().translate(originX, originY);
            if (rim > 0) capsule(g, 0, 0, width, height, edge);
            capsule(g, rim, rim, width - 2 * rim, height - 2 * rim, face);
            capsule(g, gap + travel, gap, diameter, diameter, knob);
        } finally {
            g.pose().popMatrix();
        }
    }

    /** Two slices of one mask keep the fill and well on exactly the same scanlines. */
    static void inspectorSlider(GuiGraphicsExtractor g, float x, float y, float w, float h,
                                float progress, int fill, int grip, boolean disabled) {
        float scale = MenuScaleContext.activeScale();
        int width = Math.max(1, Math.round(w * scale)), height = Math.max(1, Math.round(h * scale));
        int gripWidth = Math.min(width, Math.max(1, Math.round(3 * scale)));
        int overhang = Math.round(5 * scale);
        int left = Math.round((width - gripWidth) * progress);
        int split = left + gripWidth / 2;
        int well = disabled ? color(ThemeToken.MATERIAL_PANEL) | 0xff000000 : inspectorTrack();
        if (disabled) fill = AuroraAnim.lerpArgb(well, fill | 0xff000000, (fill >>> 24) / 255f);
        int originX = Math.round(x * scale);
        int originY = Math.round((y + h * .5f) * scale - height * .5f);

        // GPU SDF fast path: draws the split track and grip capsule with zero off-screen mask textures.
        if (!RenderUtil.isCapturing()) {
            float inv = 1f / scale;
            float ox = originX * inv, oy = originY * inv;
            float lw = width * inv, lh = height * inv, lr = lh * .5f;
            float gw = gripWidth * inv, gh = (height + 2 * overhang) * inv;
            float gx = ox + left * inv, gy = oy - overhang * inv;
            int fillOpaque = fill | 0xff000000;
            int splitLogical = Math.round(ox + split * inv);
            int topClip = (int) Math.floor(oy) - 2, botClip = (int) Math.ceil(oy + lh) + 2;
            int leftClip = (int) Math.floor(ox) - 2, rightClip = (int) Math.ceil(ox + lw) + 2;
            boolean ok = true;
            if (split > 0 && splitLogical > leftClip) {
                g.enableScissor(leftClip, topClip, splitLogical, botClip);
                ok = NativeShapeRenderer.draw(g, scale, ox, oy, lw, lh, lr, 0f, fillOpaque, false);
                g.disableScissor();
            }
            if (ok && split < width && rightClip > splitLogical) {
                g.enableScissor(splitLogical, topClip, rightClip, botClip);
                ok = NativeShapeRenderer.draw(g, scale, ox, oy, lw, lh, lr, 0f, well | 0xff000000, false);
                g.disableScissor();
            }
            if (ok && NativeShapeRenderer.draw(g, scale, gx, gy, gw, gh, Math.min(gw, gh) * .5f, 0f, grip | 0xff000000, false)) {
                return;
            }
        }

        g.pose().pushMatrix();
        try {
            g.pose().scale(1f / scale, 1f / scale);
            g.pose().translate(originX, originY);
            var mask = capsuleMask(width, height);
            mask.blitSlice(g, 0, split, fill);
            mask.blitSlice(g, split, width, well);
            capsule(g, left, -overhang, gripWidth, height + 2 * overhang, grip);
        } finally {
            g.pose().popMatrix();
        }
    }

    private static void capsule(GuiGraphicsExtractor g, int x, int y, int width, int height, int tint) {
        capsuleMask(width, height).blitAt(g, x, y, width, height, tint | 0xff000000);
    }

    // A single neutral template per physical size. Sliding and recoloring never invalidate it.
    private static UiLayerCache capsuleMask(int width, int height) {
        long version = ThemeManager.generation();
        var mask = TEMPLATES.get(version, width, height, width, height, height * .5f, 395, false, -1, 0);
        if (!mask.isCurrent(version)) {
            mask.ensureSize(width, height);
            mask.writeArgb((ix, iy) -> SwitchGeometry.mask(width, height, ix, iy));
            mask.commit(version);
        }
        return mask;
    }

    /**
     * The slider knob's face (2026-12-11): Aurora Launcher's soft silver rather than pure
     * white. White left the ceramic lip and sheen no headroom, so every knob clipped to a flat
     * sticker brighter than the text; at about 87% lightness the upper-left light resolves.
     */
    public static final int KNOB_FACE = 0xFFD6DAE6;

    /** Same-size dome: circular SDF at capsule radius, machined square at radius zero. */
    public static void knob(GuiGraphicsExtractor g,float x,float y,float size,float radius,int fill,boolean disabled) {
        depth(g,x,y,size,size,radius,fill,0,250,disabled ? Light.FLAT : Light.KNOB,1);
    }

    public static void module(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,boolean on,float hover) {
        if(on) cached(g,x,y,w,h,radius,0,0,262,false,1,Light.MODULE_SHADOW);
        int face=ThemeManager.withAlpha(ThemeManager.color(ThemeToken.MATERIAL_RAISED),255);
        if(hover<1) depth(g,x,y,w,h,radius,face,0,260,on ? Light.MODULE_ON : Light.MODULE_OFF,1);
        if(hover>0) depth(g,x,y,w,h,radius,face,0,261,on ? Light.MODULE_ON_HOVER : Light.MODULE_OFF_HOVER,Math.min(1,hover));
    }

    /** Text-only peer hover, independent of the sidebar's unchanged treatment. */
    public static void peerHover(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,float hover) {
        if(hover>0) depth(g,x,y,w,h,radius,ThemeManager.color(ThemeToken.MATERIAL_HOVER),0,270,Light.FLAT,PEER_HOVER_ALPHA*Math.min(1,hover));
    }

    private static void depth(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,
                              int fill,int edge,int kind,Light light,float opacity) {
        cached(g,x,y,w,h,radius,ThemeManager.withAlpha(fill,255),edge,kind,false,opacity,light);
    }

    public static int selectedFill() { return ThemeManager.color(ThemeToken.SELECTION_SOFT); }

    /** Same role geometry and backing for success/decline. Child roles never sample. */
    public static void selection(GuiGraphicsExtractor g, float x, float y, float w, float h,
                                 float radius, boolean selected, float hover) {
        selection(g,x,y,w,h,radius,selected,hover,false);
    }

    /**
     * {@code flatRest}: an unselected peer has no resting face and only gains the neutral
     * face while hovered (sidebar items inside an already-material window, §11.11).
     */
    public static void selection(GuiGraphicsExtractor g, float x, float y, float w, float h,
                                 float radius, boolean selected, float hover, boolean flatRest) {
        if(!flatRest) {
            control(g,x,y,w,h,radius,selected,false,false,hover,0);
            return;
        }
        if(flatRest && !selected) {
            if(hover<=0) return;
            int face = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.MATERIAL_HOVER),
                    Math.round((ThemeManager.color(ThemeToken.WINDOW_FILL) >>> 24) * Math.min(1f,hover)));
            RenderUtil.drawRoundedRectAA(g,x,y,w,h,radius,face);
            return;
        }
        int neutral = AuroraAnim.lerpArgb(color(ThemeToken.SURFACE_VARIANT),
                ThemeManager.color(ThemeToken.MATERIAL_HOVER), hover);
        neutral = ThemeManager.withAlpha(neutral, ThemeManager.color(ThemeToken.WINDOW_FILL) >>> 24);
        if (hover == 0 || hover == 1) {
            cached(g,x,y,w,h,radius,neutral,selected ? ThemeManager.color(ThemeToken.ACCENT_MARKER) : 0,(selected ? 2 : 1)+(hover==1 ? 100 : 0),false);
            return;
        }
        RenderUtil.drawRoundedRectAA(g,x,y,w,h,radius,neutral);
        if (selected) {
            RenderUtil.drawRoundedRectAA(g,x,y,w,h,radius,selectedFill());
            RenderUtil.drawRoundedOutlineAA(g,x,y,w,h,radius,selectedEdge(),ThemeManager.color(ThemeToken.ACCENT_MARKER));
        }
    }

    /**
     * Stroke of the selected peer's accent edge, in GUI px: about half the
     * 1 GUI px border weight, never under one screen pixel (owner ruling
     * 2026-11-12: selected outlines read thinner). 2 screen px at GUI
     * scale 3 and 4, 1 at scale 2.
     */
    static float selectedEdge() {
        float scale = com.aurora.client.ui.util.MenuScaleContext.activeScale();
        return Math.max(1, Math.round(scale * .5f)) / scale;
    }

    /**
     * The one face for trailing field controls in setting rows — dropdown, keybind and row
     * action button share it so a settings column never mixes three treatments. Opaque
     * raised tone (legible at any window opacity), no outline; hover lifts the tone.
     */
    public static void field(GuiGraphicsExtractor g, float x, float y, float w, float h,
                             float radius, float hover, boolean disabled) {
        if (inspector()) {
            inspectorField(g, x, y, w, h, !disabled && hover > 0);
            return;
        }
        control(g,x,y,w,h,radius,false,disabled,false,hover,0);
    }

    private static final MaterialTemplates TEMPLATES = new MaterialTemplates();
    private static final int IDLE_RETIRE_FRAMES = 3600;
    private static final long IDLE_RETIRE_MIN_NS = 120_000_000_000L; // at least 2 minutes of continuous gameplay
    private static int idleGameplayFrames;
    private static long idleGameplayStartNs;
    private static int templateRadius;
    private static long templateGeneration=Long.MIN_VALUE;

    /** Pre-bakes the split menu's 3-slice window bevel template during idle warmup so Frame 2 never stalls. */
    public static void warmSplitWindow() {
        var space = com.aurora.client.ui.util.MenuScaleContext.splitMenuSpace();
        if (space == null || space.menuScale() <= 0f) return;
        var split = com.aurora.client.ui.util.SplitLayout.resolve(space.auroraWidth(), space.auroraHeight());
        var frame = split.frame();
        float w = frame.width(), h = frame.height();
        if (w <= 0 || h <= 0) return;
        var theme = ThemeManager.current();
        int windowFill = theme.color(ThemeToken.WINDOW_FILL);
        int outline = theme.color(ThemeToken.MATERIAL_BORDER_STRONG);
        float guiScale = space.menuScale();
        int scaleKey = space.scaleKey();
        int radius = WINDOW_RADIUS;
        float contentInset = frameInset(radius);
        int pad = WindowBevel.SHADOW_PAD;
        int logicalW = Math.round(w) + 2 * pad, logicalH = Math.round(h) + 2 * pad;
        double scale = Math.min(guiScale, Math.sqrt((double) WINDOW_PIXEL_BUDGET / ((double) logicalW * logicalH)));
        int fullDevW = Math.max(1, (int) Math.round(logicalW * scale));
        int fullDevH = Math.max(1, (int) Math.round(logicalH * scale));
        double pixelSize = Math.max((double) logicalW / fullDevW, (double) logicalH / fullDevH);
        float band = (float) WindowBevel.rasterBandWidth(Math.min(w, h), radius, contentInset, pixelSize);
        long gen = ThemeManager.generation();
        if (templateRadius != AuroraTheme.RADIUS || templateGeneration != gen) {
            disposeTemplates();
            templateRadius = AuroraTheme.RADIUS; templateGeneration = gen;
        }
        idleGameplayFrames = 0;
        idleGameplayStartNs = 0L;
        int capPx = WindowBevel.sliceCapPixels(w, h, radius, band, pixelSize, pad, logicalW, fullDevW);
        if (capPx > 0) {
            ensureWindowThreeSlice(w, h, radius, band, pixelSize, windowFill, windowFill, outline,
                    theme.blurRadius(), pad, logicalW, logicalH, fullDevW, fullDevH, capPx, scaleKey);
            return;
        }
        long version = gen * 65537L + scaleKey;
        int recipe = Float.floatToIntBits(band) | Integer.MIN_VALUE;
        var cache = TEMPLATES.get(version, fullDevW, fullDevH, w, h, radius, recipe, true, windowFill, outline);
        if (!cache.isCurrent(version)) {
            cache.ensureSize(fullDevW, fullDevH);
            var finish = WindowBevel.finish(windowFill, outline, theme.blurRadius());
            var raster = new WindowBevel.Raster(w, h, radius, band, pixelSize, finish);
            cache.windowFace(raster, windowFill, pad, logicalW, logicalH);
            cache.commit(version);
        }
    }

    /** Pre-bakes the shared horizontal 3-slice inset well template used by all SegmentedControls. */
    public static void warmInset() {
        var space = com.aurora.client.ui.util.MenuScaleContext.splitMenuSpace();
        if (space == null || space.menuScale() <= 0f) return;
        float scale = space.menuScale();
        int scaleKey = space.scaleKey();
        long gen = ThemeManager.generation();
        if (templateRadius != AuroraTheme.RADIUS || templateGeneration != gen) {
            disposeTemplates();
            templateRadius = AuroraTheme.RADIUS; templateGeneration = gen;
        }
        idleGameplayFrames = 0;
        float h = 20f, radius = 10f;
        int fill = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.MATERIAL_SUNKEN), 255);
        int faceH = Math.max(1, Math.round(h * scale));
        float rPx = Math.min(radius * scale, faceH * 0.5f);
        int scaleInt = Math.max(1, Math.round(scale));
        float band = (float) com.aurora.client.theme.MaterialLighting.bevelWidth(rPx, scaleInt, Light.INSET.profile, faceH);
        int cap = (int) Math.ceil(Math.max(rPx, band)) + 1;
        int sliceFaceW = Math.max(2 * cap + 4, faceH);
        bakeThreeSlice(scale, scaleKey, faceH, sliceFaceW, radius, fill, 240, Light.INSET);
    }

    private static UiLayerCache bakeThreeSlice(float scale, int scaleKey, int faceH, int sliceFaceW, float radius,
                                               int fill, int baseKind, Light light) {
        int padding = Math.round(2 * scale);
        int sliceDevW = sliceFaceW + 2 * padding;
        int devH = faceH + 2 * padding;
        int sliceKind = baseKind + light.ordinal() * 1024 + 0x10000;
        long version = ((ThemeManager.generation() * 65537L + scaleKey) * 31 + fill) * 31;
        float sliceW = sliceFaceW / scale;
        float faceHLogical = faceH / scale;
        var cache = TEMPLATES.get(version, sliceDevW, devH, sliceW, faceHLogical, radius, sliceKind, false, fill, 0);
        if (!cache.isCurrent(version)) {
            float pad = padding / scale;
            cache.ensureSize(sliceDevW, devH);
            cache.clear();
            com.aurora.client.ui.util.ShapeRasterizer.drawRoundedRectAA(cache.sink(), scale, pad, pad, sliceW, faceHLogical, radius, fill);
            cache.lightFace(padding, padding, sliceFaceW, faceH, radius * scale, scale,
                    light.top, light.bottom, light.profile, light.glaze());
            cache.commit(version);
        }
        return cache;
    }

    /** Keep geometry across screens/resizes; the LRU bounds it and each entry keys its own scale.
     * Theme and radius changes invalidate every template at an extraction boundary, and returning
     * to gameplay releases them after a grace period so extended gameplay holds no menu textures. */
    public static void beginFrame() {
        Minecraft mc=Minecraft.getInstance();
        if(mc==null) return;
        var screen = com.aurora.client.adapter.NativeUi.screen(mc);
        com.aurora.client.screen.BrowserTheme.beginFrame(screen);
        if(screen==null) {
            lastUnifiedScreen = null;
            lastUnifiedGen = Long.MIN_VALUE;
            lastUnifiedValue = false;
            if (TEMPLATES.size() > 0 && idleGameplayStartNs == 0L) {
                idleGameplayStartNs = System.nanoTime();
            }
            if(TEMPLATES.size()>0 && ++idleGameplayFrames>=IDLE_RETIRE_FRAMES) {
                if (System.nanoTime() - idleGameplayStartNs >= IDLE_RETIRE_MIN_NS) {
                    disposeTemplates();
                    idleGameplayFrames=0;
                    idleGameplayStartNs=0L;
                    com.aurora.client.ui.util.UiWarmup.onTemplatesRetired();
                } else {
                    idleGameplayFrames = IDLE_RETIRE_FRAMES;
                }
            }
            return;
        }
        idleGameplayFrames=0;
        idleGameplayStartNs=0L;
        int radius=AuroraTheme.RADIUS;
        long generation=ThemeManager.generation();
        if(templateRadius!=radius || templateGeneration!=generation) {
            disposeTemplates();
            templateRadius=radius;templateGeneration=generation;
        }
    }

    /** Explicit invalidation only. Screen removal retains reusable templates.
     * Disposal is queued, including if invalidation is requested during extraction. */
    public static void disposeTemplates() {
        TEMPLATES.clear();
    }

    /** Rasterize elevation/fill/edge once per size and role, then one blit.
     * Changed identities get new rasters; no texture is mutated/destroyed mid-frame. */
    public static void cached(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,
                              int fill,int border,int kind,boolean shadow) {
        cached(g,x,y,w,h,radius,fill,border,kind,shadow,1);
    }

    public static void cached(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,
                              int fill,int border,int kind,boolean shadow,float opacity) {
        cached(g,x,y,w,h,radius,fill,border,kind,shadow,opacity,Light.FLAT);
    }

    private static void cached(GuiGraphicsExtractor g,float x,float y,float w,float h,float radius,
                               int fill,int border,int kind,boolean shadow,float opacity,Light light) {
        float scale = com.aurora.client.ui.util.MenuScaleContext.activeScale();
        if (light == Light.FLAT && !shadow && kind != 2 && kind != 102 && !RenderUtil.isCapturing()
                && (opacity >= 1f || fill == 0 || border == 0)) {
            int effFill = opacity < 1f && fill != 0 ? AuroraAnim.scaleAlpha(fill, opacity) : fill;
            int effBorder = opacity < 1f && border != 0 ? AuroraAnim.scaleAlpha(border, opacity) : border;
            if (radius <= 0f) {
                int x0 = Math.round(x * scale), y0 = Math.round(y * scale);
                int x1 = x0 + Math.max(1, Math.round(w * scale)), y1 = y0 + Math.max(1, Math.round(h * scale));
                int t = Math.max(1, Math.round(scale));
                g.pose().pushMatrix();
                try {
                    g.pose().scale(1f / scale, 1f / scale);
                    if (effFill != 0) g.fill(x0, y0, x1, y1, effFill);
                    if (effBorder != 0) {
                        g.fill(x0, y0, x1, y0 + t, effBorder);
                        g.fill(x0, y1 - t, x1, y1, effBorder);
                        g.fill(x0, y0 + t, x0 + t, y1 - t, effBorder);
                        g.fill(x1 - t, y0 + t, x1, y1 - t, effBorder);
                    }
                } finally {
                    g.pose().popMatrix();
                }
                return;
            }
            boolean drawnFill = effFill == 0 || NativeShapeRenderer.draw(g, scale, x, y, w, h, radius, 0f, effFill, false);
            if (drawnFill) {
                if (effBorder == 0 || NativeShapeRenderer.draw(g, scale, x, y, w, h, radius, 1f, effBorder, false)) {
                    return;
                }
            }
        }
        int scaleKey = com.aurora.client.ui.util.MenuScaleContext.activeScaleKey();
        // Horizontal 3-slice fast path for width-invariant non-glazed depth wells (Light.INSET / TRACK / PRESSED):
        // bit-for-bit identical across all widths while sharing one compact template across screens.
        // Require sliceFaceW = max(2*cap+4, faceH) < faceW so Math.min(sliceFaceW, faceH) == faceH == Math.min(faceW, faceH),
        // keeping MaterialLighting's 12% shorter-side bevel cap exact for both pill and non-pill faces.
        if (light != Light.FLAT && light.glaze().none() && !shadow && light.elevation == 0
                && border == 0 && fill != 0 && kind != 2 && kind != 102 && !RenderUtil.isCapturing()) {
            int padding = Math.round(2 * scale);
            int faceW = Math.max(1, Math.round(w * scale)), faceH = Math.max(1, Math.round(h * scale));
            float rPx = Math.min(radius * scale, Math.min(faceW, faceH) * 0.5f);
            float band = (float) com.aurora.client.theme.MaterialLighting.bevelWidth(
                    rPx, Math.max(1, Math.round(scale)), light.profile, Math.min(faceW, faceH));
            int cap = (int) Math.ceil(Math.max(rPx, band)) + 1;
            int sliceFaceW = Math.max(2 * cap + 4, faceH);
            if (faceW > sliceFaceW) {
                var slice = bakeThreeSlice(scale, scaleKey, faceH, sliceFaceW, radius, fill, kind, light);
                slice.blitThreeSlicePixels(g, Math.round(x * scale) - padding, Math.round(y * scale) - padding,
                        faceW + 2 * padding, padding + cap, padding + cap,
                        (Math.round(opacity * 255) << 24) | 0xffffff);
                return;
            }
        }
        // No accent halos (Spxctra simplification, 2026-10-30): selection is the wash and
        // one accent edge; a primary action is its strong fill. Glow added no information.
        // Padding has its own rounding. It must never steal a texel from one edge of the face.
        int margin = shadow ? 10 : light == Light.LIFT ? 14 : light.elevation > 0 ? (light == Light.MODULE_SHADOW ? 5 : 3) : 2;
        int padding = Math.round(margin * scale);
        int faceW = Math.max(1, Math.round(w * scale)), faceH = Math.max(1, Math.round(h * scale));
        int devW = faceW + 2 * padding, devH = faceH + 2 * padding;
        kind += light.ordinal()*1024;
        long version=((ThemeManager.generation()*65537L+scaleKey)*31+fill)*31+border;
        var cache=TEMPLATES.get(version,devW,devH,w,h,radius,kind,shadow,fill,border);
        if(!cache.isCurrent(version)) {
            float pad = padding / scale;
            w = faceW / scale;
            h = faceH / scale;
            cache.ensureSize(devW,devH); cache.clear();
            var previous=RenderUtil.beginCapture(cache.sink());
            try {
                if(shadow) cache.softShadow(pad*scale,pad*scale,w*scale,h*scale,radius*scale,
                        3f*scale,6f*scale,.25f);
                if(fill!=0) {
                    RenderUtil.drawRoundedRectAA(g,pad,pad,w,h,radius,fill);
                    // Preserve pre-pass owner-themed cards and tooltips; window bodies stay flat.
                    if(shadow && kind!=120 && light==Light.FLAT)
                        cache.shadeVertical(padding,padding,faceW,faceH,3);
                    if (light != Light.FLAT)
                        cache.lightFace(padding,padding,faceW,faceH,radius*scale,scale,
                                light.top,light.bottom,light.profile,light.glaze());
                }

                if(kind==2 || kind==102 || border!=0 && light!=Light.FLAT) {
                    RenderUtil.drawRoundedRectAA(g,pad,pad,w,h,radius,selectedFill());
                }
                // Selected peers (kind 2) take the thinner selection edge; other borders stay 1 GUI px.
                if(border!=0) RenderUtil.drawRoundedOutlineAA(g,pad,pad,w,h,radius,
                        kind==2 || kind==102 || light!=Light.FLAT ? selectedEdge() : 1,border);
                if(light.elevation>0)
                    cache.softShadow(pad*scale,pad*scale,w*scale,h*scale,radius*scale,
                            light.elevation*scale,2*light.elevation*scale,light.shadowAlpha);
            } finally { RenderUtil.endCapture(previous); }
            cache.commit(version);
        }
        cache.blitPixels(g, Math.round(x * scale) - padding, Math.round(y * scale) - padding,
                (Math.round(opacity*255)<<24)|0xffffff);
    }

    /**
     * The soft shadow under a lifted (dragged) card at {@code strength} 0..1: one cached raster
     * per card size, blitted with that alpha, so a drag costs one blit a frame, not live fills.
     */
    public static void liftShadow(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius, float strength) {
        if (strength <= 0.01f) return;
        cached(g, x, y, w, h, radius, 0, 0, 83, false, Math.min(1f, strength), Light.LIFT);
    }

    public static void embeddedControl(GuiGraphicsExtractor g, float x, float y, float w, float h,
                                       float radius, boolean stained) {
        int fill = stained
                ? ThemeManager.stainedTint()
                : ThemeManager.withAlpha(ThemeManager.color(ThemeToken.SURFACE_VARIANT), EMBEDDED_ALPHA);
        RenderUtil.drawRoundedRectAA(g, x, y, w, h, radius, fill);
    }

    /**
     * Opaque panel that HOSTS controls (map toolbar/status bar, the waypoint editor dialog):
     * the window's panel tone, so raised controls sit one step above it exactly as they do
     * on every translucent window. {@link #floating} stays the raised tone for tooltips and
     * popups, which host no controls of their own.
     */
    public static void floatingPanel(GuiGraphicsExtractor g, int x, int y, int w, int h, int radius) {
        if (!unified()) { floating(g, x, y, w, h, radius, 1); return; }
        cached(g,x,y,w,h,radius,ThemeManager.color(ThemeToken.MATERIAL_PANEL),
                color(ThemeToken.BORDER_HOVER),5,true,1);
    }

    public static void overlayFace(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius,
                                   float contentInset, float visibility) {
        parent(g, x, y, w, h, radius, contentInset, visibility);
    }

    /** Rounded floating surface with a single inset hairline and a soft shadow. */
    public static void tooltipFace(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius,
                                   float contentInset, float visibility) {
        cached(g, x, y, w, h, Math.min(Math.min(w, h) * .5f, Math.max(5, radius)),
                color(ThemeToken.MATERIAL_PANEL) | 0xff000000, color(ThemeToken.MATERIAL_BORDER),
                120, true, visibility);
    }

    public static void floatingTooltip(GuiGraphicsExtractor g, int x, int y, int w, int h, int legacyRadius,
                                       float textInsetX, float textInsetY) {
        float radius = Math.min(AuroraTheme.RADIUS_SMALL, Math.min(w, h) * .5f);
        tooltipFace(g, x, y, w, h, radius, windowCornerClearance(radius, textInsetX, textInsetY), 1);
    }

    public static void floating(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                int radius, float fade) {
        float t = Math.max(0f, Math.min(1f, fade));
        if (unified()) {
            // Uniform texture-alpha fade; the opaque face/soft shadow are
            // rasterized once, including throughout the transition.
            cached(g,x,y,w,h,radius,color(ThemeToken.SURFACE_VARIANT),
                    color(ThemeToken.BORDER_HOVER),4,true,t);
            return;
        }
        AuroraShapes.dropShadow(g, x, y, w, h, radius, t);
        AuroraShapes.panel(g, x, y, w, h,
                AuroraAnim.scaleAlpha(ThemeManager.color(ThemeToken.SURFACE), t), radius);
        AuroraShapes.outline(g, x, y, w, h,
                AuroraAnim.scaleAlpha(ThemeManager.color(ThemeToken.BORDER), 0.55f * t), radius);
    }
}
