package com.aurora.client.ui.util;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

public class AuroraFontRenderer {

    private record MetricKey(Font font, net.minecraft.network.chat.Style style) {}
    private static final java.util.Map<MetricKey, TextAlignment.Ink> INK = new java.util.HashMap<>();
    private static net.minecraft.locale.Language metricLanguage;
    private static Font lastMetricFont;
    private static net.minecraft.network.chat.Style lastMetricStyle;
    private static TextAlignment.Ink lastInk;

    /**
     * Measure H/x from the active baked glyphs once per style/resource generation. This uses
     * the actual provider's bearings and raster bounds, so 8px body, 9px regular/heading,
     * 11px title, vanilla fallback and resource-pack fonts all use their own metrics.
     * Effects (underline/shadow) and descenders deliberately do not move the optical axis.
     */
    public static TextAlignment.Ink ink(Font font, net.minecraft.network.chat.Style style) {
        var language = net.minecraft.locale.Language.getInstance();
        if (metricLanguage != language) { INK.clear(); metricLanguage = language; lastInk = null; }
        if (lastInk != null && lastMetricFont == font && lastMetricStyle == style) return lastInk;
        var key = new MetricKey(font, style);
        var measured = INK.get(key);
        if (measured == null) {
            float[] bounds = {Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
            var sample = Component.literal("Hx").withStyle(style == null
                    ? net.minecraft.network.chat.Style.EMPTY : style.withUnderlined(false));
            font.prepareText(sample.getVisualOrderText(), 0, 0, 0xffffffff, false, false, 0)
                    .visit(new Font.GlyphVisitor() {
                        @Override public void acceptGlyph(net.minecraft.client.gui.font.TextRenderable.Styled glyph) {
                            bounds[0] = Math.min(bounds[0], glyph.top());
                            bounds[1] = Math.max(bounds[1], glyph.bottom());
                        }
                    });
            // Missing/empty providers use vanilla's measured seven-pixel cap box.
            measured = bounds[1] > bounds[0] ? new TextAlignment.Ink(bounds[0], bounds[1]) : new TextAlignment.Ink(0, 7);
            INK.put(key, measured);
        }
        lastMetricFont = font; lastMetricStyle = style; lastInk = measured;
        return measured;
    }

    /** Ink midpoints per active style, keyed by String (equals) or a cached sequence (identity). */
    private static final java.util.Map<net.minecraft.network.chat.Style, java.util.HashMap<Object, Float>> INK_MID = new java.util.HashMap<>();
    private static final java.util.HashMap<Object, Float> INK_MID_VANILLA = new java.util.HashMap<>();
    private static Font inkMidFont;
    private static net.minecraft.locale.Language inkMidLanguage;
    private static net.minecraft.network.chat.Style lastInkMidStyle;
    private static java.util.HashMap<Object, Float> lastInkMidMap;

    /**
     * Horizontal midpoint of the visible ink of {@code text} (a String, Component or FormattedCharSequence)
     * relative to its draw origin, under the active style: the actual glyph quads' left/right
     * bounds, so side bearings (a leading "I", a trailing "c") no longer shift centred labels
     * the way advance-width centring did. Cached per style and resource generation; the cached
     * path allocates nothing.
     */
    public static float inkMid(Font font, Object text) {
        var language = net.minecraft.locale.Language.getInstance();
        if (inkMidFont != font || inkMidLanguage != language) {
            INK_MID.clear(); INK_MID_VANILLA.clear(); inkMidFont = font; inkMidLanguage = language;
            lastInkMidStyle = null; lastInkMidMap = null;
        }
        var style = getActiveStyle();
        java.util.HashMap<Object, Float> cache;
        if (style == null) {
            cache = INK_MID_VANILLA;
        } else if (style == lastInkMidStyle && lastInkMidMap != null) {
            cache = lastInkMidMap;
        } else {
            cache = INK_MID.computeIfAbsent(style, k -> new java.util.HashMap<>());
            lastInkMidStyle = style;
            lastInkMidMap = cache;
        }
        Float cached = cache.get(text);
        if (cached != null) return cached;
        if (cache.size() > 1024) cache.clear();
        // Components measure their (cached) visual-order text: String.valueOf(component) is a
        // debug dump, which centred keystroke legends far off the key (2026-11-17).
        FormattedCharSequence sequence = text instanceof FormattedCharSequence seq ? seq
                : text instanceof Component component ? component.getVisualOrderText()
                : FormattedCharSequence.forward(String.valueOf(text), net.minecraft.network.chat.Style.EMPTY);
        if (style != null) sequence = withCustomFont(sequence, style.withUnderlined(false));
        float[] span = {Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        font.prepareText(sequence, 0, 0, 0xffffffff, false, false, 0).visit(new Font.GlyphVisitor() {
            @Override public void acceptGlyph(net.minecraft.client.gui.font.TextRenderable.Styled glyph) {
                span[0] = Math.min(span[0], glyph.left());
                span[1] = Math.max(span[1], glyph.right());
            }
        });
        float mid = span[1] > span[0] ? (span[0] + span[1]) / 2 : font.width(sequence) / 2f;
        cache.put(text, mid);
        return mid;
    }

    /**
     * Draws {@code text} (String or FormattedCharSequence) with its visible ink centred on
     * {@code centerX}. Text origins are whole GUI pixels; the remaining fraction is applied
     * through the pose, snapped to the device-pixel grid, so glyphs stay on whole device pixels
     * (crisp) while centring error drops from half a GUI pixel to half a device pixel.
     */
    private static void drawInkCentered(GuiGraphicsExtractor graphics, Font font, Object text,
                                        float centerX, int y, int color) {
        float x = centerX - inkMid(font, text);
        int ix = (int) Math.floor(x);
        float scale = MenuScaleContext.activeScale();
        float fraction = Math.round((x - ix) * scale) / scale;
        if (fraction >= 1f) { ix++; fraction = 0; }
        if (fraction != 0) { graphics.pose().pushMatrix(); graphics.pose().translate(fraction, 0); }
        if (text instanceof FormattedCharSequence sequence) graphics.text(font, sequence, ix, y, color, false);
        else if (text instanceof Component component) graphics.text(font, component, ix, y, color, false);
        else graphics.text(font, String.valueOf(text), ix, y, color, false);
        if (fraction != 0) graphics.pose().popMatrix();
    }

    /** Draw x that centres {@code text}'s visible ink on {@code centerX}. */
    public static int inkCenteredX(Font font, Object text, float centerX) {
        return Math.round(centerX - inkMid(font, text));
    }

    /** Minecraft draw origin which centres the active font's visible cap/x-height ink. */
    public static int textY(Font font, float y, float height) {
        return TextAlignment.textY(y, height, ink(font, getActiveStyle()));
    }

    public static int roleTextY(Font font, float y, float height, Role role) {
        return TextAlignment.textY(y, height, ink(font, roleStyle(role)));
    }

    /**
     * Effective line height for body text in the active space. Vanilla {@code font.lineHeight}
     * is fixed at 9, whereas bundled Text size options (ADR 0011) use 8/9/10-unit body rasters.
     */
    public static int bodyLineHeight(Font font) {
        if (!compactUi() || getActiveStyle() == null) return font.lineHeight;
        AuroraConfig.TextSize size = AuroraConfig.get().textSize;
        int bodyPx = (size == null ? AuroraConfig.TextSize.DEFAULT : size).bodyPx();
        return Math.max(font.lineHeight, bodyPx + 1);
    }

    public static int linePitch(Font font) { return bodyLineHeight(font) + TextAlignment.DESCRIPTOR_GAP; }
    public static int blockY(Font font, float y, float height, int lines) {
        return TextAlignment.blockY(y, height, lines, ink(font, getActiveStyle()), linePitch(font));
    }

    private static AuroraFontRenderer instance = new AuroraFontRenderer();

    public static AuroraFontRenderer getInstance() {
        return instance;
    }

    private static net.minecraft.network.chat.Style cachedStyle = null;
    /** Everything the cached style depends on, packed (see {@link #styleKey}); -1 = nothing cached. */
    private static int cachedKey = -1;

    /**
     * Aurora's windowed screens (main, feature detail, managers, editors, pickers) draw text
     * with the compact {@code <font>_ui} variant — the same face rasterized at 8 instead of
     * 9 px, so it stays crisp (no pose scaling). The title screen, HUD editor, in-world HUD
     * and vanilla screens keep the regular size. Width measurement goes through the same
     * style, so layout and paint always agree.
     */
    public static boolean compactUi() {
        if (drawingHud) return false;
        if (warmupCompactDepth > 0) return true;
        Minecraft mc = Minecraft.getInstance();
        return mc != null && com.aurora.client.adapter.NativeUi.screen(mc) instanceof com.aurora.client.ui.component.ThemedScreen themed
                && themed.compactText();
    }

    // ============================================================
    //  Text scope (owner ruling 2026-11-17)
    //
    //  AURORA_ONLY styles only text drawn by an Aurora window's own
    //  render. Two signals decide it (truth table in core TextScope):
    //  the window scope ScreenTextScopeMixin opens around an Aurora
    //  window's screen extraction, and the HUD flag every HUD pass
    //  raises — which excludes text even inside a window scope, so
    //  the HUD editor's module previews look the way they will in
    //  game. ALL_TEXT and OFF never read either signal.
    // ============================================================

    /** MixinHealth name of the mixin that opens the window scope. */
    static final String SCREEN_SCOPE_MIXIN = "ScreenTextScopeMixin";

    /** True while an Aurora HUD pass is drawing (HUD modules and their editor previews, alerts, waypoint labels, tab ping). */
    private static volatile boolean drawingHud = false;

    /** Marks a pass that draws the in-world HUD. Window text is never drawn under this flag. */
    public static void setDrawingHud(boolean drawing) {
        drawingHud = drawing;
    }

    public static boolean isDrawingHud() {
        return drawingHud;
    }

    /**
     * Depth of Aurora-window renders on the render thread: {@code > 0} while
     * {@code ScreenTextScopeMixin} is inside an Aurora window's
     * {@code extractRenderStateWithTooltipAndSubtitles}. Render thread only;
     * reset at the frame boundary.
     */
    private static int windowScopeDepth;
    private static int warmupCompactDepth;

    /** Temporarily enables compact Aurora window text scope during idle title-screen layout warmup. */
    public static void enterWarmupCompactScope() { warmupCompactDepth++; }
    public static void exitWarmupCompactScope() { if (warmupCompactDepth > 0) warmupCompactDepth--; }

    /**
     * Whether {@code screen} is an Aurora window: a screen Aurora implements,
     * or any {@code ThemedScreen} — which includes Pulsar's dashboard
     * ({@code PhenomenaScreen}). Vanilla screens that carry Aurora accents
     * (search bars, the server-list latency label) are deliberately not
     * windows: their text stays vanilla in AURORA_ONLY.
     */
    private static Class<?> lastScreenClass;
    private static boolean lastScreenIsAurora;

    static boolean isAuroraWindow(net.minecraft.client.gui.screens.Screen screen) {
        if (screen instanceof com.aurora.client.ui.component.ThemedScreen themed) return themed.unifiedTheme();
        Class<?> cls = screen.getClass();
        if (cls == lastScreenClass) return lastScreenIsAurora;
        boolean aurora = cls.getName().startsWith("com.aurora.client.");
        lastScreenClass = cls;
        lastScreenIsAurora = aurora;
        return aurora;
    }

    /**
     * Opens the window scope when {@code screen} is an Aurora window. Called
     * by {@code ScreenTextScopeMixin}; returns whether the scope opened, so
     * the caller only exits what it entered.
     */
    public static boolean enterWindowScope(net.minecraft.client.gui.screens.Screen screen) {
        if (!isAuroraWindow(screen)) return false;
        windowScopeDepth++;
        return true;
    }

    /** Closes one window scope level. Guarded: an unbalanced exit cannot go negative. */
    public static void exitWindowScope() {
        if (windowScopeDepth > 0) windowScopeDepth--;
    }

    /**
     * Frame boundary, from {@code GlassSurface.beginFrame()}. An exception
     * thrown inside a window render skips the RETURN that would close the
     * scope; resetting here bounds that leak to frames that actually render
     * a window (the HUD flag already protects HUD text in the meantime).
     */
    public static void beginTextFrame() {
        windowScopeDepth = 0;
        warmupCompactDepth = 0;
        FontHook.claimRenderThread();
    }

    /**
     * Resolve the active font {@link net.minecraft.network.chat.Style} for
     * the text being drawn right now, or {@code null} when no custom font
     * should apply.
     *
     * <p>Gated by {@link AuroraConfig.TextRendererMode}:
     * <ul>
     *   <li>{@code OFF} — never apply a custom font (vanilla rendering everywhere).</li>
     *   <li>{@code AURORA_ONLY} — apply the custom font only to text drawn
     *       by an Aurora window's own render (module window, feature detail
     *       screens, color pickers, waypoint manager, dropdown overlays and
     *       tooltips, plus Pulsar's dashboard). Not the vanilla hotbar,
     *       chat or scoreboard behind an open window, not vanilla screens
     *       that carry Aurora accents, and not the in-world HUD — including
     *       the HUD editor's previews (owner ruling 2026-11-17). See
     *       {@link TextScope} and {@link #isAuroraSurface()}.</li>
     *   <li>{@code ALL_TEXT} — apply the custom font to <b>every</b> piece
     *       of text rendered in the game, vanilla or Aurora, HUD included,
     *       because {@code MixinFont} intercepts all {@code Font.drawInBatch}
     *       overloads globally.</li>
     * </ul>
     *
     * <p>The answer can change several times within one frame (HUD, then a
     * window, then HUD previews inside the editor); measurement follows it
     * because {@code MixinFont} re-routes {@code width} through this same
     * method, and {@link #styleKey()} folds the applicability into every
     * memo key.
     */
    public static net.minecraft.network.chat.Style getActiveStyle() {
        if (com.aurora.client.health.MixinHealth.failed("MixinFont")) return null;
        AuroraConfig cfg = AuroraConfig.get();
        AuroraConfig.TextRendererMode mode = cfg.textRendererMode;
        if (mode == null) return null;
        switch (mode) {
            case OFF -> {
                // Disabled — vanilla rendering everywhere.
                return null;
            }
            case AURORA_ONLY -> {
                // Only text drawn by an Aurora window's own render.
                if (!isAuroraSurface()) {
                    return null;
                }
            }
            case ALL_TEXT -> {
                // Apply everywhere — no surface gate. MixinFont intercepts
                // every Font.drawInBatch overload globally, so this covers
                // all vanilla AND Aurora text.
            }
        }
        AuroraConfig.FontType active = cfg.activeFont;
        if (active == null || active == AuroraConfig.FontType.SANSSERIF) {
            return null;
        }
        boolean compact = compactUi();
        boolean sdf = useSdf(cfg);
        int key = styleKey(cfg, compact, sdf);
        if (key == cachedKey && cachedStyle != null) {
            return cachedStyle;
        }
        var style = familyStyle(cfg, active, compact, sdf);
        cachedStyle = style;
        cachedKey = key;
        return style;
    }

    public static Component familySample(String label, AuroraConfig.FontType family) {
        var cfg = AuroraConfig.get();
        return Component.literal(applyCase(label)).withStyle(familyStyle(cfg, family, compactUi(), useSdf(cfg)));
    }

    /**
     * Returns the active compact menu font styles in {@code [body, title, heading, caption]} order
     * for idle pre-warming, regardless of whether an Aurora window is currently open.
     * Index 0 and 1 hold the two distinct TTF weights ({@code body/caption} and {@code title/heading}).
     */
    public static java.util.List<net.minecraft.network.chat.Style> menuStylesForWarmup() {
        if (com.aurora.client.health.MixinHealth.failed("MixinFont")) return java.util.List.of();
        AuroraConfig cfg = AuroraConfig.get();
        if (cfg.textRendererMode == null || cfg.textRendererMode == AuroraConfig.TextRendererMode.OFF) {
            return java.util.List.of();
        }
        AuroraConfig.FontType active = cfg.activeFont;
        if (active == null || active == AuroraConfig.FontType.SANSSERIF) return java.util.List.of();
        String family = familyPath(active);
        if (family == null) return java.util.List.of();
        boolean sdf = useSdf(cfg);
        Style body = familyStyle(cfg, active, true, sdf);
        if (body == null) return java.util.List.of();
        AuroraConfig.TextWeight weight = cfg.textWeight == null ? AuroraConfig.TextWeight.MEDIUM : cfg.textWeight;
        AuroraConfig.TextWeight heavy = switch (weight) {
            case REGULAR, MEDIUM -> AuroraConfig.TextWeight.SEMIBOLD;
            case SEMIBOLD, BOLD -> AuroraConfig.TextWeight.BOLD;
        };
        boolean italic = (cfg.textItalic || active == AuroraConfig.FontType.INTER_ITALIC) && hasItalicFile(active);
        AuroraConfig.TextSize textSize = cfg.textSize != null ? cfg.textSize : AuroraConfig.TextSize.DEFAULT;
        String it = italic ? "_italic" : "";
        String sdfSuffix = sdf ? "_sdf" : "";
        Style title = body.withFont(new net.minecraft.network.chat.FontDescription.Resource(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora",
                        family + "_" + heavy.suffix() + it + textSize.titleSuffix() + sdfSuffix)));
        Style heading = body.withFont(new net.minecraft.network.chat.FontDescription.Resource(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora",
                        family + "_" + heavy.suffix() + it + textSize.headingSuffix() + sdfSuffix)));
        Style caption = body.withFont(new net.minecraft.network.chat.FontDescription.Resource(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora",
                        family + "_" + weight.suffix() + it + textSize.captionSuffix() + sdfSuffix)));
        Style bodyNormal = familyStyle(cfg, active, false, sdf);
        return bodyNormal != null
                ? java.util.List.of(body, title, heading, caption, bodyNormal)
                : java.util.List.of(body, title, heading, caption);
    }

    /**
     * Returns {@link #menuStylesForWarmup()} deduplicated by resolved {@code FontDescription},
     * preserving order so both compact weights, title/heading/caption, and the non-compact
     * HUD/editor face are warmed without repeating identical font ids.
     */
    public static java.util.List<net.minecraft.network.chat.Style> distinctSdfWarmupStyles() {
        var all = menuStylesForWarmup();
        if (all.size() <= 1) return all;
        var seen = new java.util.LinkedHashMap<net.minecraft.network.chat.FontDescription, net.minecraft.network.chat.Style>(all.size() * 2);
        for (Style style : all) {
            if (style != null) seen.putIfAbsent(style.getFont(), style);
        }
        return java.util.List.copyOf(seen.values());
    }

    /** Pre-measures vertical ink bounds and centered ink midpoints for common menu chrome labels. */
    public static void warmTextMetrics(Font font, java.util.List<Style> styles) {
        if (font == null || styles == null || styles.isEmpty()) return;
        for (Style style : styles) {
            ink(font, style);
        }
        Style body = styles.getFirst();
        var language = net.minecraft.locale.Language.getInstance();
        if (inkMidFont != font || inkMidLanguage != language) {
            INK_MID.clear(); INK_MID_VANILLA.clear(); inkMidFont = font; inkMidLanguage = language;
            lastInkMidStyle = null; lastInkMidMap = null;
        }
        var cache = INK_MID.computeIfAbsent(body, k -> new java.util.HashMap<>());
        Style noUnderline = body.withUnderlined(false);
        for (String label : new String[]{"Features", "Settings", "Profiles", "Done", "Reset", "Normal", "Zoom"}) {
            if (cache.containsKey(label)) continue;
            FormattedCharSequence seq = withCustomFont(
                    FormattedCharSequence.forward(label, net.minecraft.network.chat.Style.EMPTY), noUnderline);
            float[] span = {Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
            font.prepareText(seq, 0, 0, 0xffffffff, false, false, 0).visit(new Font.GlyphVisitor() {
                @Override public void acceptGlyph(net.minecraft.client.gui.font.TextRenderable.Styled glyph) {
                    span[0] = Math.min(span[0], glyph.left());
                    span[1] = Math.max(span[1], glyph.right());
                }
            });
            float mid = span[1] > span[0] ? (span[0] + span[1]) / 2f : font.width(seq) / 2f;
            cache.put(label, mid);
        }
    }

    private static net.minecraft.network.chat.Style familyStyle(AuroraConfig cfg, AuroraConfig.FontType active,
                                                                boolean compact, boolean sdf) {
        String family = familyPath(active);
        if (family == null) return null;
        AuroraConfig.TextWeight weight = cfg.textWeight == null ? AuroraConfig.TextWeight.MEDIUM : cfg.textWeight;
        boolean italic = cfg.textItalic || active == AuroraConfig.FontType.INTER_ITALIC;
        boolean realItalic = italic && hasItalicFile(active);
        AuroraConfig.TextSize textSize = cfg.textSize == null ? AuroraConfig.TextSize.DEFAULT : cfg.textSize;
        String sizeSuffix = compact ? textSize.bodySuffix() : "";
        // Provider ids follow tools/build_fonts.py: <family>_<weight>[_italic][sizeSuffix].
        String path = family + "_" + weight.suffix() + (realItalic ? "_italic" : "") + sizeSuffix;
        if (sdf) path += "_sdf";
        net.minecraft.network.chat.Style style = net.minecraft.network.chat.Style.EMPTY.withFont(
                new net.minecraft.network.chat.FontDescription.Resource(
                        net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora", path)));
        // Families without an italic file slant through Minecraft's own italic.
        if (italic && !realItalic) style = style.withItalic(true);
        if (cfg.textUnderline) style = style.withUnderlined(true);
        return style;
    }

    /**
     * Everything the resolved text style depends on, packed into one int:
     * font, weight, italic, underline, case, renderer mode, the compact
     * variant and — since the scope can change within a frame (HUD and a
     * window share it) — whether a custom font applies to the text being
     * measured at all. Label caches fold it into their version keys so a
     * change to any text option re-measures them, and so a styled window
     * measurement is never served to an unstyled HUD draw or vice versa.
     */
    public static int styleKey() {
        return styleKey(AuroraConfig.get(), compactUi()) * 2 + (getActiveStyle() != null ? 1 : 0);
    }

    /**
     * Combined font-metrics invalidation key: folds {@link #styleKey()} together with
     * {@link FontHook#layoutGeneration()} so cached text widths and layouts re-measure
     * after resource-pack/font reloads as well as text-option changes.
     */
    public static long metricsKey() {
        return ((long) styleKey() << 32) | (FontHook.layoutGeneration() & 0xFFFFFFFFL);
    }

    private static int styleKey(AuroraConfig cfg, boolean compact) {
        return styleKey(cfg, compact, useSdf(cfg));
    }

    private static boolean useSdf(AuroraConfig cfg) {
        return com.aurora.client.ui.text.SdfTextSupport.resolveSdfStyle();
    }

    private static int styleKey(AuroraConfig cfg, boolean compact, boolean sdf) {
        int key = cfg.activeFont == null ? 0 : cfg.activeFont.ordinal() + 1;
        key = (key << 3) | (cfg.textWeight == null ? 1 : cfg.textWeight.ordinal());
        key = (key << 2) | (cfg.textCase == null ? 0 : cfg.textCase.ordinal());
        key = (key << 2) | (cfg.textRendererMode == null ? 0 : cfg.textRendererMode.ordinal());
        key = (key << 1) | (cfg.textItalic ? 1 : 0);
        key = (key << 1) | (cfg.textUnderline ? 1 : 0);
        key = (key << 4) | (AuroraFontQuality.rasterScale() & 15); // a re-raster changes advances
        key = (key << 2) | (cfg.textSize == null ? 0 : cfg.textSize.ordinal());
        key = (key << 1) | (compact ? 1 : 0);
        return (key << 1) | (sdf ? 1 : 0);
    }

    /** The provider-id stem of a bundled family, or null for the vanilla font. */
    public static String familyPath(AuroraConfig.FontType font) {
        if (font == null) return null;
        return switch (font) {
            case INTER, INTER_ITALIC -> "inter";
            case JETBRAINS_MONO -> "jetbrains_mono";
            case ROBOTO -> "roboto";
            case POPPINS -> "poppins";
            case DM_SANS -> "dm_sans";
            case PUBLIC_SANS -> "public_sans";
            case NUNITO -> "nunito";
            case FIGTREE -> "figtree";
            case FIRA_SANS -> "fira_sans";
            case SANSSERIF -> null;
        };
    }

    /** Whether a family ships real italic files (the others slant through Minecraft's italic). */
    public static boolean hasItalicFile(AuroraConfig.FontType font) {
        return font != null && font.fileStem() != null;
    }

    /** The configured letter case applied to one codepoint. */
    private static int mapCase(int codePoint, AuroraConfig.TextCase textCase) {
        return switch (textCase) {
            case UPPER -> Character.toUpperCase(codePoint);
            case LOWER -> Character.toLowerCase(codePoint);
            default -> codePoint;
        };
    }

    static AuroraConfig.TextCase activeCase() {
        AuroraConfig.TextCase c = AuroraConfig.get().textCase;
        return c == null ? AuroraConfig.TextCase.NORMAL : c;
    }

    /**
     * {@code text} in the configured letter case, codepoint by codepoint —
     * the same mapping {@link #withCustomFont} applies to sequences, so a
     * string measured here and the sequence drawn from it agree.
     */
    public static String applyCase(String text) {
        AuroraConfig.TextCase textCase = activeCase();
        if (textCase == AuroraConfig.TextCase.NORMAL || text == null || text.isEmpty()) return text;
        boolean upper = textCase == AuroraConfig.TextCase.UPPER;
        int len = text.length();
        StringBuilder sb = null;
        for (int i = 0; i < len; ) {
            int cp = text.codePointAt(i);
            int mapped = upper ? Character.toUpperCase(cp) : Character.toLowerCase(cp);
            if (sb == null) {
                if (mapped != cp) {
                    sb = new StringBuilder(len);
                    sb.append(text, 0, i);
                    sb.appendCodePoint(mapped);
                }
            } else {
                sb.appendCodePoint(mapped);
            }
            i += Character.charCount(cp);
        }
        return sb == null ? text : sb.toString();
    }

    /**
     * {@code text} in the active font and modifiers but never re-cased: the
     * font is already set, so the font mixin leaves it alone. For labels whose
     * letter case is their meaning (the Case row's Aa / AA / aa).
     */
    public static FormattedCharSequence verbatim(String text) {
        net.minecraft.network.chat.Style style = getActiveStyle();
        return style == null ? Component.literal(text).getVisualOrderText()
                : Component.literal(text).withStyle(style).getVisualOrderText();
    }

    /** A plain string as a component in the active style and case — the one form drawing and measuring share. */
    public static net.minecraft.network.chat.MutableComponent styledLiteral(String text, net.minecraft.network.chat.Style style) {
        return Component.literal(applyCase(text)).withStyle(style);
    }

    /** A component restyled with the active style and case (its own styling kept where the case allows). */
    public static net.minecraft.network.chat.MutableComponent styledCopy(Component component, net.minecraft.network.chat.Style style) {
        if (activeCase() == AuroraConfig.TextCase.NORMAL) return component.copy().withStyle(style);
        return Component.literal(applyCase(component.getString())).withStyle(component.getStyle()).withStyle(style);
    }

    /**
     * Whether AURORA_ONLY styles the text being drawn right now. Pure
     * decision in {@link TextScope}; this wires the game's two signals to
     * it: the HUD flag and the window scope, with the open-screen check as
     * the fail-soft fallback when {@code ScreenTextScopeMixin} is not
     * working (ADR 0004) — coarser, but the setting still does something
     * and FeatureHealth reports the degradation on Text &amp; Fonts.
     */
    private static boolean isAuroraSurface() {
        if (drawingHud) return false;
        if (warmupCompactDepth > 0) return true;
        boolean hookFailed = com.aurora.client.health.MixinHealth.failed(SCREEN_SCOPE_MIXIN);
        boolean auroraScreen = false;
        if (hookFailed) {
            Minecraft mc = Minecraft.getInstance();
            net.minecraft.client.gui.screens.Screen open = mc == null ? null
                    : com.aurora.client.adapter.NativeUi.screen(mc);
            auroraScreen = open != null && isAuroraWindow(open);
        }
        return TextScope.auroraOnly(drawingHud, windowScopeDepth > 0,
                hookFailed, auroraScreen);
    }

    /**
     * Static wrapper to draw strings. Automatically applies our dynamically configured native custom fonts.
     */
    public static float drawString(GuiGraphicsExtractor graphics, Font font, String text, float x, float y, int color, boolean dropShadow) {
        net.minecraft.network.chat.Style style = getActiveStyle();
        
        if (style != null) {
            Component comp = styledLiteral(text, style);
            graphics.text(font, comp.getVisualOrderText(), Math.round(x), Math.round(y), color, dropShadow);
            return x + font.width(comp);
        } else {
            graphics.text(font, text, Math.round(x), Math.round(y), color, dropShadow);
            return x + font.width(text);
        }
    }

    /**
     * Static wrapper to draw FormattedCharSequence. Automatically applies our dynamically configured native custom fonts.
     */
    public static float drawString(GuiGraphicsExtractor graphics, Font font, FormattedCharSequence text, float x, float y, int color, boolean dropShadow) {
        net.minecraft.network.chat.Style style = getActiveStyle();

        if (style != null) {
            FormattedCharSequence styled = withCustomFont(text, style);
            graphics.text(font, styled, Math.round(x), Math.round(y), color, dropShadow);
            return x + font.width(styled);
        } else {
            graphics.text(font, text, Math.round(x), Math.round(y), color, dropShadow);
            return x + font.width(text);
        }
    }

    /**
     * Helper to extract plain string text from FormattedCharSequence with zero allocation overhead.
     */
    public static String getSequenceString(FormattedCharSequence sequence) {
        StringBuilder sb = new StringBuilder();
        sequence.accept((index, style, codePoint) -> {
            sb.appendCodePoint(codePoint);
            return true;
        });
        return sb.toString();
    }

    /**
     * The font of the empty style — what "this character never specified a
     * font" looks like. Shared by the font-swap logic here and in
     * {@code MixinFont}.
     */
    public static final net.minecraft.network.chat.FontDescription DEFAULT_FONT =
            net.minecraft.network.chat.Style.EMPTY.getFont();

    // A HUD label and value often alternate colors. Keep both immutable merges
    // for the current font on this thread, without retaining text or visitors.
    private static final ThreadLocal<StyleMerge> LAST_MERGE = ThreadLocal.withInitial(StyleMerge::new);

    private static final class StyleMerge {
        Style font, source, merged, previousSource, previousMerged;
    }

    static Style mergeFontStyle(Style font, Style source) {
        if (source == Style.EMPTY || font == Style.EMPTY) return font.applyTo(source);
        StyleMerge last = LAST_MERGE.get();
        if (last.font == font) {
            if (last.source == source) return last.merged;
            if (last.previousSource == source) return last.previousMerged;
            last.previousSource = last.source;
            last.previousMerged = last.merged;
        } else {
            last.previousSource = last.previousMerged = null;
        }
        last.merged = font.applyTo(source);
        last.source = source;
        last.font = font;
        return last.merged;
    }

    /**
     * Returns a view of {@code sequence} whose characters carry the custom
     * font from {@code style}, preserving every other style attribute
     * (color, bold, italic, obfuscated, …) exactly as the source text
     * defined it.
     *
     * <p>This is the style-preserving alternative to flattening the sequence
     * through {@link #getSequenceString} and re-wrapping it in a
     * font-only component — that flattening destroyed all per-character
     * styling, which is how command syntax highlighting (vanilla
     * {@code CommandSuggestions} colors the chat input via per-segment
     * {@code Style}s), colored chat messages and any other styled text lost
     * their colors under the custom font.
     *
     * <p>Characters that already specify their own font (e.g. Material
     * Symbols icon glyphs) keep it — overriding those would render the icon
     * codepoints as broken glyphs. Callers that have already skipped
     * sequences carrying any custom font ({@code MixinFont}'s icon guard)
     * never hit that branch; it is defense-in-depth for direct callers.
     */
    private static final class CustomFontSequence implements FormattedCharSequence {
        private final FormattedCharSequence delegate;
        private final net.minecraft.network.chat.Style style;
        private final AuroraConfig.TextCase textCase;

        CustomFontSequence(FormattedCharSequence delegate, net.minecraft.network.chat.Style style, AuroraConfig.TextCase textCase) {
            this.delegate = delegate;
            this.style = style;
            this.textCase = textCase;
        }

        @Override
        public boolean accept(net.minecraft.util.FormattedCharSink visitor) {
            if (textCase == AuroraConfig.TextCase.NORMAL) {
                return delegate.accept(new net.minecraft.util.FormattedCharSink() {
                    private net.minecraft.network.chat.Style lastSource = null;
                    private net.minecraft.network.chat.Style lastSwapped = null;

                    @Override
                    public boolean accept(int index, net.minecraft.network.chat.Style charStyle, int codePoint) {
                        if (charStyle != lastSource) {
                            lastSource = charStyle;
                            lastSwapped = charStyle.getFont() == DEFAULT_FONT ? mergeFontStyle(style, charStyle) : charStyle;
                        }
                        return visitor.accept(index, lastSwapped, codePoint);
                    }
                });
            }
            return delegate.accept(new net.minecraft.util.FormattedCharSink() {
                private net.minecraft.network.chat.Style lastSource = null;
                private net.minecraft.network.chat.Style lastSwapped = null;

                @Override
                public boolean accept(int index, net.minecraft.network.chat.Style charStyle, int codePoint) {
                    if (charStyle != lastSource) {
                        lastSource = charStyle;
                        lastSwapped = charStyle.getFont() == DEFAULT_FONT ? mergeFontStyle(style, charStyle) : charStyle;
                    }
                    return visitor.accept(index, lastSwapped,
                            lastSwapped == charStyle ? codePoint : mapCase(codePoint, textCase));
                }
            });
        }
    }

    private static final class CustomFontText implements NativeGui.Text {
        private final net.minecraft.network.chat.FormattedText delegate;
        private final net.minecraft.network.chat.Style style;
        private final AuroraConfig.TextCase textCase;

        CustomFontText(net.minecraft.network.chat.FormattedText delegate, net.minecraft.network.chat.Style style, AuroraConfig.TextCase textCase) {
            this.delegate = delegate;
            this.style = style;
            this.textCase = textCase;
        }

        @Override
        public <T> java.util.Optional<T> visit(ContentConsumer<T> acceptor) {
            if (textCase == AuroraConfig.TextCase.NORMAL) return NativeGui.visit(delegate, acceptor);
            return NativeGui.visit(delegate, str -> acceptor.accept(applyCase(str)));
        }

        @Override
        public <T> java.util.Optional<T> visit(StyledContentConsumer<T> acceptor, net.minecraft.network.chat.Style baseStyle) {
            return NativeGui.visit(delegate, (charStyle, str) -> {
                if (charStyle.getFont() != DEFAULT_FONT) {
                    return acceptor.accept(charStyle, str);
                }
                return acceptor.accept(mergeFontStyle(style, charStyle),
                        textCase == AuroraConfig.TextCase.NORMAL ? str : applyCase(str));
            }, baseStyle);
        }
    }

    public static boolean isCustomFontSequence(FormattedCharSequence sequence) {
        return sequence instanceof CustomFontSequence;
    }

    public static boolean isCustomFontText(net.minecraft.network.chat.FormattedText text) {
        return text instanceof CustomFontText;
    }

    public static FormattedCharSequence withCustomFont(FormattedCharSequence sequence, net.minecraft.network.chat.Style style) {
        if (sequence instanceof CustomFontSequence) return sequence;
        return new CustomFontSequence(sequence, style, activeCase());
    }

    /** Zero-copy Styled FormattedText view applying {@code style} and active case to DEFAULT_FONT runs. */
    public static net.minecraft.network.chat.FormattedText withCustomFont(net.minecraft.network.chat.FormattedText text,
                                                                          net.minecraft.network.chat.Style style) {
        if (text instanceof CustomFontText) return text;
        return new CustomFontText(text, style, activeCase());
    }

    // ============================================================
    //  Centered text — always non-shadowed
    //
    //  Aurora's custom UI never draws text shadows (mod-wide style rule).
    //  GuiGraphicsExtractor.drawCenteredString has no non-shadow overload (it always
    //  routes through the dropShadow=true path), so centered text goes
    //  through these helpers, which center manually and pass false.
    // ============================================================

    /** Centered, non-shadowed string. {@code cx} is the center x. */
    public static void drawCentered(GuiGraphicsExtractor graphics, Font font, String text, int cx, int y, int color) {
        drawInkCentered(graphics, font, text, cx, y, color);
    }

    /** Centered string on a fractional centre: rounds once, after ink centring. */
    public static void drawCentered(GuiGraphicsExtractor graphics, Font font, String text, float cx, int y, int color) {
        drawInkCentered(graphics, font, text, cx, y, color);
    }

    /** Centered component on a fractional centre (cached in INK_MID by Component equality). */
    public static void drawCentered(GuiGraphicsExtractor graphics, Font font, Component text, float cx, int y, int color) {
        drawInkCentered(graphics, font, text, cx, y, color);
    }

    /** Centered sequence on a fractional centre: rounds once, after ink centring. */
    public static void drawCentered(GuiGraphicsExtractor graphics, Font font, FormattedCharSequence text, float cx, int y, int color) {
        drawInkCentered(graphics, font, text, cx, y, color);
    }

    /** Centered, non-shadowed styled sequence. {@code cx} is the center x. */
    public static void drawCentered(GuiGraphicsExtractor graphics, Font font, FormattedCharSequence text, int cx, int y, int color) {
        drawInkCentered(graphics, font, text, cx, y, color);
    }

    /** Centered, non-shadowed component. {@code cx} is the center x. */
    public static void drawCentered(GuiGraphicsExtractor graphics, Font font, Component text, int cx, int y, int color) {
        drawInkCentered(graphics, font, text, cx, y, color);
    }

    /**
     * The shared ellipsis-fit memo: (text, maxW, minLen, {@link #styleKey()})
     * -> fitted, access-order, capped at 1024 entries. Render-thread only,
     * like every fitted-text cache. Sized above one busy frame's distinct
     * labels (buttons, grid summaries, map markers share it): an LRU smaller
     * than the working set misses on every lookup. {@link com.aurora.client.ui.util.TextFit}
     * owns the fitting itself.
     */
    private static final com.aurora.client.ui.util.TextFit.Memo ELLIPSIS_FIT =
            new com.aurora.client.ui.util.TextFit.Memo(1024);
    private static Font cachedEllipsizeFont;
    private static java.util.function.ToIntFunction<String> cachedEllipsizeMeasure;

    /**
     * Ellipsis-truncates {@code s} to {@code maxW} pixels: drops trailing
     * text (never below {@code minLen} chars) until {@code s + "…"} fits,
     * then appends the ellipsis. Truncation lands only on extended grapheme
     * cluster boundaries — combining marks, ZWJ emoji sequences, flag pairs
     * and variation selectors are never split — found by binary search over
     * the boundaries (core {@link com.aurora.client.ui.util.TextFit}). The
     * shared memo above makes repeated per-frame calls with the same text,
     * width and text style free; callers no longer need their own cache.
     * The canonical form of the trim loop the manager screens, the pack
     * browser and the keybind pill previously each carried.
     * Not to be confused with the {@code plainSubstrByWidth + "..."}
     * three-dot idiom some rows use — that spelling stays theirs.
     */
    public static String ellipsize(Font font, String s, int maxW, int minLen) {
        java.util.function.ToIntFunction<String> measure = cachedEllipsizeMeasure;
        if (font != cachedEllipsizeFont || measure == null) {
            cachedEllipsizeFont = font;
            measure = cachedEllipsizeMeasure = font::width;
        }
        return ELLIPSIS_FIT.fit(s, maxW, minLen, styleKey() * 31 + (int) FontHook.layoutGeneration(), measure);
    }

    /**
     * Text roles beside body text (design language §4.1). Hierarchy is carried by the cut of the
     * active family, never by pose scaling: {@code TITLE} takes a heavier cut at its own 11 px
     * raster, {@code HEADING} the heavier cut at the regular 9 px one, a step above the compact
     * 8 px body, and {@code CAPTION} the body weight one step below it (7 px) for supporting
     * text. A sequence that names its own font is left alone by {@code MixinFont}, so the role
     * survives the global font swap.
     */
    public enum Role { TITLE, HEADING, CAPTION }

    private static final net.minecraft.network.chat.Style[] roleStyles = new net.minecraft.network.chat.Style[Role.values().length];
    private static final int[] roleKeys = {-1, -1, -1};

    /**
     * The style of {@code role} for the current frame. With no custom font, titles and headings
     * fall back to vanilla bold and captions to plain body text: Minecraft's font has one size.
     */
    public static net.minecraft.network.chat.Style roleStyle(Role role) {
        net.minecraft.network.chat.Style base = getActiveStyle();
        if (base == null) return role == Role.CAPTION ? net.minecraft.network.chat.Style.EMPTY
                : net.minecraft.network.chat.Style.EMPTY.withBold(true);
        AuroraConfig cfg = AuroraConfig.get();
        int key = styleKey(cfg, compactUi());
        if (roleKeys[role.ordinal()] == key) return roleStyles[role.ordinal()];
        AuroraConfig.TextWeight weight = cfg.textWeight == null ? AuroraConfig.TextWeight.MEDIUM : cfg.textWeight;
        AuroraConfig.TextWeight cut = role == Role.CAPTION ? weight : switch (weight) {
            case REGULAR, MEDIUM -> AuroraConfig.TextWeight.SEMIBOLD;
            case SEMIBOLD, BOLD -> AuroraConfig.TextWeight.BOLD;
        };
        String family = familyPath(cfg.activeFont);
        boolean italic = (cfg.textItalic || cfg.activeFont == AuroraConfig.FontType.INTER_ITALIC)
                && hasItalicFile(cfg.activeFont);
        // Role raster sizes follow tools/build_fonts.py PROVIDER_SIZES and ADR 0011 TextSize:
        // caption/body/heading/title Default 7/8/9/11, Large 8/9/10/12, Largest 9/10/11/13.
        // Outside a compact Aurora surface body text is the regular 9 px, so captions take 8.
        AuroraConfig.TextSize textSize = compactUi() && cfg.textSize != null
                ? cfg.textSize : AuroraConfig.TextSize.DEFAULT;
        String size = switch (role) {
            case TITLE -> textSize.titleSuffix();
            case HEADING -> textSize.headingSuffix();
            case CAPTION -> compactUi() ? textSize.captionSuffix() : AuroraConfig.TextSize.DEFAULT.bodySuffix();
        };
        String path = family + "_" + cut.suffix() + (italic ? "_italic" : "") + size
                + (useSdf(cfg) ? "_sdf" : "");
        net.minecraft.network.chat.Style style = base.withFont(new net.minecraft.network.chat.FontDescription.Resource(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora", path)));
        roleStyles[role.ordinal()] = style;
        roleKeys[role.ordinal()] = key;
        return style;
    }

    /** {@code text} in the configured case and the style of {@code role}: draw and measure this one value. */
    public static Component role(String text, Role role) {
        return styledLiteral(text, roleStyle(role));
    }

    private static final TextFit.Memo ROLE_FIT = new TextFit.Memo(1024);

    private static final int ROLE_COUNT = Role.values().length;
    private static Font cachedRoleFont;
    @SuppressWarnings("unchecked")
    private static final java.util.function.ToIntFunction<String>[] cachedRoleMeasures =
            new java.util.function.ToIntFunction[ROLE_COUNT];

    /** Fit role text using the same font, weight and case which will actually be drawn. */
    public static String ellipsizeRole(Font font, String text, int width, Role role) {
        if (font != cachedRoleFont) {
            cachedRoleFont = font;
            java.util.Arrays.fill(cachedRoleMeasures, null);
        }
        int ord = role.ordinal();
        java.util.function.ToIntFunction<String> measure = cachedRoleMeasures[ord];
        if (measure == null) {
            measure = cachedRoleMeasures[ord] = value -> font.width(role(value, role));
        }
        return ROLE_FIT.fit(text, width, 0, (styleKey() * 31 + (int) FontHook.layoutGeneration()) * ROLE_COUNT + ord, measure);
    }

    /** {@code text} as a caption: supporting text one size step below body (§4.1). */
    public static Component caption(String text) {
        return role(text, Role.CAPTION);
    }

    public static int captionWidth(Font font, String text) {
        return font.width(caption(text));
    }

    public static String ellipsizeCaption(Font font, String text, int width) {
        return ellipsizeRole(font, text, width, Role.CAPTION);
    }

    /** Line height of caption text: its raster plus one, like {@link #bodyLineHeight}; vanilla's 9 without a custom font. */
    public static int captionLineHeight(Font font) {
        if (getActiveStyle() == null) return font.lineHeight;
        AuroraConfig.TextSize size = AuroraConfig.get().textSize;
        int px = compactUi() ? (size == null ? AuroraConfig.TextSize.DEFAULT : size).captionPx()
                : AuroraConfig.TextSize.DEFAULT.bodyPx();
        return px + 1;
    }

    public static int captionPitch(Font font) { return captionLineHeight(font) + TextAlignment.DESCRIPTOR_GAP; }

    public static int captionTextY(Font font, float y, float height) {
        return roleTextY(font, y, height, Role.CAPTION);
    }

    /**
     * Where a caption goes in place of body text drawn at {@code bodyY}: {@code edge} -1 keeps the
     * ink's top (a line under another), 0 its centre (axis labels), 1 its baseline (beside body
     * text). Without a custom font the caption is body text, so {@code bodyY} comes back.
     */
    public static int captionY(Font font, int bodyY, int edge) {
        TextAlignment.Ink body = ink(font, getActiveStyle()), caption = ink(font, roleStyle(Role.CAPTION));
        float shift = edge < 0 ? body.top() - caption.top()
                : edge == 0 ? body.center() - caption.center() : body.bottom() - caption.bottom();
        return Math.round(bodyY + shift);
    }

    /** Caption origin for the line under body text drawn at {@code labelY}, one line pitch down. */
    public static int captionUnder(Font font, int labelY) {
        return captionY(font, labelY + linePitch(font), -1);
    }

    /** Origin of a body label whose caption follows at {@link #captionUnder}, the pair optically centred in {@code height}. */
    public static int labelOverCaptionY(Font font, float y, float height) {
        TextAlignment.Ink body = ink(font, getActiveStyle()), caption = ink(font, roleStyle(Role.CAPTION));
        return Math.round(y + height / 2 - (2 * body.top() + linePitch(font) + caption.height()) / 2);
    }

    /** Caption origin on the baseline of {@code role} text drawn at {@code roleY}. */
    public static int captionBaseline(Font font, int roleY, Role role) {
        return Math.round(roleY + ink(font, roleStyle(role)).bottom() - ink(font, roleStyle(Role.CAPTION)).bottom());
    }

    // Keep compatibility wrappers
    public float draw(GuiGraphicsExtractor graphics, String text, float x, float y, int color, boolean dropShadow) {
        return drawString(graphics, Minecraft.getInstance().font, text, x, y, color, dropShadow);
    }

    public void close() {
        // No-op for compatibility
    }
}
