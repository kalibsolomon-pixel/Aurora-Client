package com.aurora.client.hud;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/**
 * Every HUD module's text goes through here (2026-11-12), so the Text
 * section's HUD text shadow applies to all of it: Off draws as before, Normal
 * is Minecraft's drop shadow, Full is a one-pixel outline drawn as eight
 * offset copies in black (at the text colour's alpha) under the text.
 * Aurora's menus never shadow text; this is for the in-world HUD only.
 */
public final class HudTextPainter {
    private HudTextPainter() {}

    private static final int[] OUTLINE_DX = {-1, 0, 1, -1, 1, -1, 0, 1};
    private static final int[] OUTLINE_DY = {-1, -1, -1, 0, 0, 1, 1, 1};

    private static AuroraConfig.TextShadow shadow() {
        AuroraConfig.TextShadow s = AuroraConfig.get().textHudShadow;
        return s == null ? AuroraConfig.TextShadow.OFF : s;
    }

    /** Black at the text colour's alpha — the outline's ink. */
    private static int outlineColor(int color) {
        return color & 0xFF000000;
    }

    public static void draw(GuiGraphicsExtractor g, Font font, String text, int x, int y, int color) {
        switch (shadow()) {
            case OFF -> g.text(font, text, x, y, color, false);
            case NORMAL -> g.text(font, text, x, y, color, true);
            case FULL -> {
                int ink = outlineColor(color);
                for (int i = 0; i < OUTLINE_DX.length; i++) g.text(font, text, x + OUTLINE_DX[i], y + OUTLINE_DY[i], ink, false);
                g.text(font, text, x, y, color, false);
            }
        }
    }

    public static void draw(GuiGraphicsExtractor g, Font font, Component text, int x, int y, int color) {
        draw(g, font, text.getVisualOrderText(), x, y, color);
    }

    public static void draw(GuiGraphicsExtractor g, Font font, FormattedCharSequence text, int x, int y, int color) {
        switch (shadow()) {
            case OFF -> g.text(font, text, x, y, color, false);
            case NORMAL -> g.text(font, text, x, y, color, true);
            case FULL -> {
                int ink = outlineColor(color);
                // Coloured segments would keep their own colour; the outline
                // copies share one immutable wrapper (safe for deferred GuiRenderState)
                // while accept() reuses a ThreadLocal sink (0 allocs across all 8 passes).
                FormattedCharSequence outline = new RecoloringSequence(text, ink & 0xFFFFFF);
                for (int i = 0; i < OUTLINE_DX.length; i++) g.text(font, outline, x + OUTLINE_DX[i], y + OUTLINE_DY[i], ink, false);
                g.text(font, text, x, y, color, false);
            }
        }
    }

    /**
     * Reusable per-label prepared-text cache for steady-state HUD modules.
     *
     * <p>Minecraft's {@code GuiRenderState.addText} eagerly runs {@code Font.prepareText}
     * via {@code GuiTextRenderState.bounds()}, and {@code GuiRenderer} reads the resulting
     * immutable {@code PreparedText} without mutating it. Caching the prepared state per
     * HUD slot eliminates repeated glyph shaping, {@code Matrix3x2f} copies, and pose
     * push/pop overhead when a label's text, style, pose, scissor, color, shadow mode,
     * language, and font-manager generation are unchanged. Intended only for non-obfuscated
     * HUD labels; never caches while SDF glyphs are still warming up or if
     * {@code SdfFontManagerMixin} is unhealthy.
     */
    public static final class Slot {
        private long layoutGen = Long.MIN_VALUE;
        private Font font;
        private int styleKey;
        private boolean hudScope;
        private net.minecraft.locale.Language language;
        private AuroraConfig.TextShadow shadow;
        private FormattedCharSequence seq;
        private int color;
        private float tx, ty, scale;
        private float m00, m01, m10, m11, m20, m21;
        private net.minecraft.client.gui.navigation.ScreenRectangle scissor;
        private net.minecraft.client.renderer.state.gui.GuiTextRenderState primary;
        private net.minecraft.client.renderer.state.gui.GuiTextRenderState[] fullStates;

        public void invalidate() {
            primary = null;
            fullStates = null;
            seq = null;
        }
    }

    public static void draw(Slot slot, GuiGraphicsExtractor g, Font font, Component text, int x, int y, int color) {
        draw(slot, g, font, text.getVisualOrderText(), x, y, 1f, color);
    }

    public static void draw(Slot slot, GuiGraphicsExtractor g, Font font, Component text,
                            float tx, float ty, float scale, int color) {
        draw(slot, g, font, text.getVisualOrderText(), tx, ty, scale, color);
    }

    public static void draw(Slot slot, GuiGraphicsExtractor g, Font font, FormattedCharSequence text,
                            float tx, float ty, float scale, int color) {
        if ((color >>> 24) == 0) return;
        AuroraConfig.TextShadow shadowMode = shadow();
        if (slot == null || !com.aurora.client.ui.util.FontHook.canCachePreparedText()) {
            drawDirect(g, font, text, tx, ty, scale, color, shadowMode);
            return;
        }
        long gen = com.aurora.client.ui.util.FontHook.layoutGeneration();
        int styleKey = com.aurora.client.ui.util.AuroraFontRenderer.styleKey();
        boolean hudScope = com.aurora.client.ui.util.AuroraFontRenderer.isDrawingHud();
        net.minecraft.locale.Language lang = net.minecraft.locale.Language.getInstance();
        var pose = g.pose();
        float m00 = pose.m00(), m01 = pose.m01(), m10 = pose.m10(), m11 = pose.m11(), m20 = pose.m20(), m21 = pose.m21();
        var scissor = g.scissorStack.peek();

        if (slot.seq == text && slot.layoutGen == gen && slot.font == font
                && slot.styleKey == styleKey && slot.hudScope == hudScope
                && slot.language == lang && slot.shadow == shadowMode
                && slot.color == color && slot.tx == tx && slot.ty == ty && slot.scale == scale
                && slot.m00 == m00 && slot.m01 == m01 && slot.m10 == m10 && slot.m11 == m11
                && slot.m20 == m20 && slot.m21 == m21
                && java.util.Objects.equals(slot.scissor, scissor)) {
            if (shadowMode == AuroraConfig.TextShadow.FULL) {
                var states = slot.fullStates;
                if (states != null) {
                    for (int i = 0; i < states.length; i++) {
                        com.aurora.client.adapter.NativeGui.addText(g, states[i]);
                    }
                    return;
                }
            } else if (slot.primary != null) {
                com.aurora.client.adapter.NativeGui.addText(g, slot.primary);
                return;
            }
        }

        int itx = (int) tx, ity = (int) ty;
        boolean plainPos = scale == 1f && tx == itx && ty == ity;
        org.joml.Matrix3x2f matrix = new org.joml.Matrix3x2f(m00, m01, m10, m11, m20, m21);
        int drawX, drawY;
        if (plainPos) {
            drawX = itx;
            drawY = ity;
        } else {
            matrix.translate(tx, ty);
            if (scale != 1f) matrix.scale(scale, scale);
            drawX = 0;
            drawY = 0;
        }

        boolean cacheEligible = !com.aurora.client.ui.text.SdfTextSupport.enabled()
                || com.aurora.client.ui.util.ShaderLoad.settled();
        if (shadowMode == AuroraConfig.TextShadow.FULL) {
            int ink = outlineColor(color);
            FormattedCharSequence outline = new RecoloringSequence(text, ink & 0xFFFFFF);
            var states = new net.minecraft.client.renderer.state.gui.GuiTextRenderState[OUTLINE_DX.length + 1];
            for (int i = 0; i < OUTLINE_DX.length; i++) {
                var st = new net.minecraft.client.renderer.state.gui.GuiTextRenderState(
                        font, outline, matrix, drawX + OUTLINE_DX[i], drawY + OUTLINE_DY[i], ink, 0, false, false, scissor);
                com.aurora.client.adapter.NativeGui.addText(g, st);
                states[i] = st;
            }
            var main = new net.minecraft.client.renderer.state.gui.GuiTextRenderState(
                    font, text, matrix, drawX, drawY, color, 0, false, false, scissor);
            com.aurora.client.adapter.NativeGui.addText(g, main);
            states[OUTLINE_DX.length] = main;
            if (cacheEligible && !com.aurora.client.ui.text.SdfTextSupport.deferredTextCache()) {
                storeSlot(slot, gen, font, styleKey, hudScope, lang, shadowMode, text, color, tx, ty, scale,
                        m00, m01, m10, m11, m20, m21, scissor, null, states);
            } else {
                slot.invalidate();
            }
            return;
        }

        boolean dropShadow = shadowMode == AuroraConfig.TextShadow.NORMAL;
        var state = new net.minecraft.client.renderer.state.gui.GuiTextRenderState(
                font, text, matrix, drawX, drawY, color, 0, dropShadow, false, scissor);
        com.aurora.client.adapter.NativeGui.addText(g, state);
        if (cacheEligible && !com.aurora.client.ui.text.SdfTextSupport.deferredTextCache()) {
            storeSlot(slot, gen, font, styleKey, hudScope, lang, shadowMode, text, color, tx, ty, scale,
                    m00, m01, m10, m11, m20, m21, scissor, state, null);
        } else {
            slot.invalidate();
        }
    }

    private static void storeSlot(Slot slot, long gen, Font font, int styleKey, boolean hudScope,
                                  net.minecraft.locale.Language lang, AuroraConfig.TextShadow shadowMode,
                                  FormattedCharSequence seq, int color, float tx, float ty, float scale,
                                  float m00, float m01, float m10, float m11, float m20, float m21,
                                  net.minecraft.client.gui.navigation.ScreenRectangle scissor,
                                  net.minecraft.client.renderer.state.gui.GuiTextRenderState primary,
                                  net.minecraft.client.renderer.state.gui.GuiTextRenderState[] fullStates) {
        slot.layoutGen = gen;
        slot.font = font;
        slot.styleKey = styleKey;
        slot.hudScope = hudScope;
        slot.language = lang;
        slot.shadow = shadowMode;
        slot.seq = seq;
        slot.color = color;
        slot.tx = tx;
        slot.ty = ty;
        slot.scale = scale;
        slot.m00 = m00; slot.m01 = m01; slot.m10 = m10; slot.m11 = m11; slot.m20 = m20; slot.m21 = m21;
        slot.scissor = scissor;
        slot.primary = primary;
        slot.fullStates = fullStates;
    }

    private static void drawDirect(GuiGraphicsExtractor g, Font font, FormattedCharSequence text,
                                   float tx, float ty, float scale, int color, AuroraConfig.TextShadow shadowMode) {
        int itx = (int) tx, ity = (int) ty;
        if (scale == 1f && tx == itx && ty == ity) {
            draw(g, font, text, itx, ity, color);
            return;
        }
        g.pose().pushMatrix();
        try {
            g.pose().translate(tx, ty);
            if (scale != 1f) g.pose().scale(scale, scale);
            draw(g, font, text, 0, 0, color);
        } finally {
            g.pose().popMatrix();
        }
    }

    private static final ThreadLocal<RecoloringSink> RECOLOR_SINK = ThreadLocal.withInitial(RecoloringSink::new);

    private static final class RecoloringSink implements net.minecraft.util.FormattedCharSink {
        private net.minecraft.util.FormattedCharSink visitor;
        private int rgb;
        private Style lastSource;
        private Style lastColored;
        private boolean inUse;

        @Override
        public boolean accept(int index, Style style, int codePoint) {
            if (style != lastSource) {
                lastSource = style;
                lastColored = style.withColor(rgb);
            }
            return visitor.accept(index, lastColored, codePoint);
        }
    }

    private static final class RecoloringSequence implements FormattedCharSequence {
        private final FormattedCharSequence delegate;
        private final int rgb;

        RecoloringSequence(FormattedCharSequence delegate, int rgb) {
            this.delegate = delegate;
            this.rgb = rgb;
        }

        @Override
        public boolean accept(net.minecraft.util.FormattedCharSink visitor) {
            RecoloringSink sink = RECOLOR_SINK.get();
            if (sink.inUse) sink = new RecoloringSink();
            sink.inUse = true;
            sink.visitor = visitor;
            sink.rgb = rgb;
            sink.lastSource = null;
            sink.lastColored = null;
            try {
                return delegate.accept(sink);
            } finally {
                sink.visitor = null;
                sink.lastSource = null;
                sink.lastColored = null;
                sink.inUse = false;
            }
        }
    }
}
