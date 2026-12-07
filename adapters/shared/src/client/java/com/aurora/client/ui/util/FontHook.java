package com.aurora.client.ui.util;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.Mth;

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
        int measuring;
        boolean skipNextSequenceSwap;
        final CustomFontCheck customFontCheck = new CustomFontCheck();
    }

    private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);

    public static boolean sequenceHasCustomFont(FormattedCharSequence sequence) {
        CustomFontCheck check = STATE.get().customFontCheck;
        check.found = false;
        sequence.accept(check);
        return check.found;
    }

    /** True if {@code s} contains no legacy {@code §} codes and no RTL/surrogate chars needing BiDi reorder. */
    private static boolean isFastLtrPlain(String s) {
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (c == '\u00A7' || c >= 0x0590) return false;
        }
        return true;
    }

    public static Font.PreparedText prepareTextString(Font self, String text, float x, float y,
                                                      int color, boolean dropShadow, int light) {
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null || text == null) return null;
        String cased = AuroraFontRenderer.applyCase(text);
        FormattedCharSequence seq = isFastLtrPlain(cased)
                ? FormattedCharSequence.forward(cased, style)
                : Component.literal(cased).withStyle(style).getVisualOrderText();
        State st = STATE.get();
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
        State st = STATE.get();
        if (st.skipNextSequenceSwap) return sequence;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return sequence;
        if (sequenceHasCustomFont(sequence)) return sequence;
        return AuroraFontRenderer.withCustomFont(sequence, style);
    }

    public static int widthString(Font self, String text) {
        if (text == null || text.isEmpty()) return -1;
        State st = STATE.get();
        if (st.measuring > 0) return -1;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return -1;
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
        State st = STATE.get();
        if (st.measuring > 0) return -1;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return -1;
        if (sequenceHasCustomFont(text)) return -1;
        return Mth.ceil(self.getSplitter().stringWidth(AuroraFontRenderer.withCustomFont(text, style)));
    }

    public static int widthFormatted(Font self, FormattedText text) {
        if (!(text instanceof Component c)) return -1;
        State st = STATE.get();
        if (st.measuring > 0) return -1;
        Style style = AuroraFontRenderer.getActiveStyle();
        if (style == null) return -1;
        if (c.getStyle().getFont() != AuroraFontRenderer.DEFAULT_FONT) return -1;
        if (c.getString().isEmpty()) return -1;
        st.measuring++;
        try {
            return self.width(AuroraFontRenderer.styledCopy(c, style));
        } finally {
            st.measuring--;
        }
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
        State st = STATE.get();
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
