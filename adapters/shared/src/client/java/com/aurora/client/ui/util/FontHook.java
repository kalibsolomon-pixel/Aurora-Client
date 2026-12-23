package com.aurora.client.ui.util;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import net.minecraft.client.gui.Font;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.Mth;

import java.util.List;

/**
 * Shared, low-allocation font interception hooks behind {@code MixinFont} across
 * all Minecraft adapter lines. Avoids {@link Component} and {@link StringBuilder}
 * allocations on plain-string measurement/rendering and uses {@code StringSplitter}'s
 * single-pass O(N) truncation instead of binary-searching substrings.
 */
public final class FontHook {
    private FontHook() {}

    private static final class CustomFontCheck implements FormattedCharSink {
        boolean found;
        @Override public boolean accept(int index, Style style, int codePoint) {
            if (style.getFont() != AuroraFontRenderer.DEFAULT_FONT) {
                found = true;
                return false;
            }
            return true;
        }
    }

    private static final class State {
        final Thread owner = Thread.currentThread();
        int measuring;
        final Layout[] labels = new Layout[512];
        boolean skipNextSequenceSwap;
        final CustomFontCheck customFontCheck = new CustomFontCheck();
    }

    private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);
    private static volatile State fastState;

    private static State state() {
        State st = fastState;
        if (st != null && st.owner == Thread.currentThread()) return st;
        st = STATE.get();
        if (fastState == null) fastState = st;
        return st;
    }

    /** Pins the single-read fast path to the render thread at frame start. */
    static void claimRenderThread() {
        State st = fastState;
        if (st == null || st.owner != Thread.currentThread()) {
            fastState = STATE.get();
        }
    }

    // Cache only source layout, never positioned vertices, texture handles or mutable caller components.
    // Each thread has a fixed number of slots. Changing case, raster scale or font replaces the style.
    private static volatile long generation;
    public static void invalidateLayouts() { generation++; }
    public static long layoutGeneration() { return generation; }
    public static boolean canCachePreparedText() { return layoutHookHealthy(); }

    /** Generation-cached health of SdfFontManagerMixin (one volatile word, matching SdfTextSupport). */
    private static volatile long layoutHookHealth = -1;

    private static boolean layoutHookHealthy() {
        long gen = MixinHealth.generation(), cached = layoutHookHealth;
        if (cached >= 0 && cached >>> 1 == gen) return (cached & 1) != 0;
        boolean ok = !MixinHealth.stoodDown("SdfFontManagerMixin") && !MixinHealth.failed("SdfFontManagerMixin");
        layoutHookHealth = (gen << 1) | (ok ? 1 : 0);
        return ok;
    }

    private static final class Layout {
        final Font font;
        final Style style;
        final String source;
        final Language language = Language.getInstance();
        final long version = generation;
        final Component component;
        final FormattedCharSequence sequence;
        int width = -1;

        Layout(Font font, Style style, String source) {
            this.font = font;
            this.style = style;
            this.source = source;
            String cased = AuroraFontRenderer.applyCase(source);
            component = isFastLtrPlain(cased) ? null : Component.literal(cased).withStyle(style);
            sequence = component == null ? FormattedCharSequence.forward(cased, style) : component.getVisualOrderText();
        }
    }

    private static Layout lookup(State state, Font font, Style style, String text) {
        // Without the font manager lifecycle hook we cannot guarantee invalidation on reload.
        if (text.length() > 192 || !AuroraConfig.get().perfTextLayoutCache || !layoutHookHealthy()) return null;
        int hash = text.hashCode();
        int slot = (hash ^ (hash >>> 16)) & (state.labels.length - 1);
        Layout hit = state.labels[slot];
        if (hit != null && hit.font == font && hit.style == style && hit.version == generation
                && hit.language == Language.getInstance() && hit.source.equals(text)) return hit;
        return state.labels[slot] = new Layout(font, style, text);
    }

    public static boolean sequenceHasCustomFont(FormattedCharSequence sequence) {
        CustomFontCheck check = state().customFontCheck;
        check.found = false;
        sequence.accept(check);
        return check.found;
    }

    /**
     * True if {@code s} contains no legacy {@code §} codes, no RTL/BiDi characters, and no
     * UTF-16 surrogates — allowing direct forward iteration without {@link Component} wrapping
     * or BiDi reordering. Accepts ASCII, Latin Extended ({@code < 0x0590}), and common LTR
     * UI punctuation/symbols ({@code 0x2000..0x2BFF}, e.g. {@code —}, {@code …}, {@code ×},
     * {@code •}, {@code →}, {@code ∞}) while rejecting BiDi controls ({@code 0x200E..0x200F},
     * {@code 0x202A..0x202E}, {@code 0x2066..0x2069}).
     */
    static boolean isFastLtrPlain(String s) {
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (c == '\u00A7') return false;
            if (c < 0x0590) continue;
            if (c >= 0x2000 && c <= 0x2BFF) {
                if ((c >= 0x200E && c <= 0x200F)
                        || (c >= 0x202A && c <= 0x202E)
                        || (c >= 0x2066 && c <= 0x2069)) {
                    return false;
                }
                continue;
            }
            return false;
        }
        return true;
    }

    public static Font.PreparedText prepareTextString(Font self, String text, float x, float y,
                                                      int color, boolean dropShadow, int light) {
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null || text == null) return null;
        State st = state();
        Layout layout = lookup(st, self, style, text);
        FormattedCharSequence seq;
        if (layout != null) seq = layout.sequence;
        else {
            String cased = AuroraFontRenderer.applyCase(text);
            seq = isFastLtrPlain(cased) ? FormattedCharSequence.forward(cased, style)
                    : Component.literal(cased).withStyle(style).getVisualOrderText();
        }
        boolean prev = st.skipNextSequenceSwap;
        st.skipNextSequenceSwap = true;
        try {
            return self.prepareText(seq, x, y, color, dropShadow, false, light);
        } finally {
            st.skipNextSequenceSwap = prev;
        }
    }

    public static FormattedCharSequence modifySequence(FormattedCharSequence sequence) {
        if (sequence == null) return null;
        State st = state();
        if (st.skipNextSequenceSwap) return sequence;
        if (AuroraFontRenderer.isCustomFontSequence(sequence)) return sequence;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return sequence;
        // Single-pass wrap: CustomFontSequence leaves any char whose style already names a custom font untouched.
        return AuroraFontRenderer.withCustomFont(sequence, style);
    }

    public static int widthString(Font self, String text) {
        if (text == null || text.isEmpty()) return -1;
        State st = state();
        if (st.measuring > 0) return -1;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return -1;
        Layout layout = lookup(st, self, style, text);
        if (layout != null) {
            if (layout.width >= 0) return layout.width;
            st.measuring++;
            try {
                layout.width = layout.component == null ? Mth.ceil(self.getSplitter().stringWidth(layout.sequence))
                        : self.width(layout.component);
                return layout.width;
            } finally {
                st.measuring--;
            }
        }
        String cased = AuroraFontRenderer.applyCase(text);
        if (isFastLtrPlain(cased)) {
            return Mth.ceil(self.getSplitter().stringWidth(FormattedCharSequence.forward(cased, style)));
        }
        st.measuring++;
        try {
            return self.width(Component.literal(cased).withStyle(style));
        } finally {
            st.measuring--;
        }
    }

    public static int widthCharSequence(Font self, FormattedCharSequence text) {
        if (text == null) return -1;
        State st = state();
        if (st.measuring > 0) return -1;
        if (AuroraFontRenderer.isCustomFontSequence(text)) return -1;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return -1;
        // Single-pass measurement without pre-scanning the sequence.
        return Mth.ceil(self.getSplitter().stringWidth(AuroraFontRenderer.withCustomFont(text, style)));
    }

    public static int widthFormatted(Font self, FormattedText text) {
        if (text == null || text == FormattedText.EMPTY) return -1;
        State st = state();
        if (st.measuring > 0) return -1;
        if (AuroraFontRenderer.isCustomFontText(text)) return -1;
        if (text instanceof Component c && c.getStyle().getFont() != AuroraFontRenderer.DEFAULT_FONT) return -1;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return -1;
        return Mth.ceil(self.getSplitter().stringWidth(AuroraFontRenderer.withCustomFont(text, style)));
    }

    public static List<FormattedCharSequence> split(Font self, FormattedText text, int maxWidth) {
        if (text == null) return null;
        State st = state();
        if (st.measuring > 0) return null;
        if (AuroraFontRenderer.isCustomFontText(text)) return null;
        if (text instanceof Component c && c.getStyle().getFont() != AuroraFontRenderer.DEFAULT_FONT) return null;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return null;
        return Language.getInstance().getVisualOrder(
                self.getSplitter().splitLines(AuroraFontRenderer.withCustomFont(text, style), maxWidth, Style.EMPTY));
    }

    public static int wordWrapHeight(Font self, FormattedText text, int maxWidth) {
        if (text == null) return -1;
        State st = state();
        if (st.measuring > 0) return -1;
        if (AuroraFontRenderer.isCustomFontText(text)) return -1;
        if (text instanceof Component c && c.getStyle().getFont() != AuroraFontRenderer.DEFAULT_FONT) return -1;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return -1;
        return self.lineHeight * self.getSplitter()
                .splitLines(AuroraFontRenderer.withCustomFont(text, style), maxWidth, Style.EMPTY).size();
    }

    public static String plainSubstrByWidth(Font self, String text, int maxWidth, boolean tail) {
        if (text == null || text.isEmpty() || maxWidth <= 0) return null;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return null;
        String cased = AuroraFontRenderer.applyCase(text);
        if (cased.length() == text.length()) {
            String cut = tail
                    ? self.getSplitter().plainTailByWidth(cased, maxWidth, style)
                    : self.getSplitter().plainHeadByWidth(cased, maxWidth, style);
            if (cased == text) return cut;
            int n = cut.length();
            return tail ? text.substring(text.length() - n) : text.substring(0, n);
        }
        // Fallback for rare Unicode case-mapping length changes.
        State st = state();
        st.measuring++;
        try {
            if (self.width(AuroraFontRenderer.styledLiteral(text, style)) <= maxWidth) return text;
            int len = text.length(), lo = 0, hi = len;
            while (lo < hi) {
                int mid = (lo + hi + 1) >>> 1;
                if (!tail) {
                    int split = mid;
                    if (split > 0 && split < len && Character.isLowSurrogate(text.charAt(split))) split--;
                    if (split <= lo) split = mid + 1;
                    if (self.width(AuroraFontRenderer.styledLiteral(text.substring(0, split), style)) <= maxWidth) lo = split;
                    else hi = mid - 1;
                } else {
                    int start = len - mid;
                    if (start > 0 && start < len && Character.isLowSurrogate(text.charAt(start))) start++;
                    int actualLen = len - start;
                    if (actualLen <= lo) {
                        start = len - (mid + 1);
                        if (start < 0) { hi = mid - 1; continue; }
                        actualLen = len - start;
                    }
                    if (self.width(AuroraFontRenderer.styledLiteral(text.substring(start), style)) <= maxWidth) lo = actualLen;
                    else hi = mid - 1;
                }
            }
            return tail ? text.substring(len - lo) : text.substring(0, lo);
        } finally {
            st.measuring--;
        }
    }
}
