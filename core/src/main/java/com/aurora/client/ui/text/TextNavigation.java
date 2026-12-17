package com.aurora.client.ui.text;

import java.text.BreakIterator;
import java.util.Locale;

/** Single-line editing in UTF-16 offsets. Break iterators live only for the input operation. */
public final class TextNavigation {
    private TextNavigation() {}

    public record Range(int start, int end) {}

    private static BreakIterator characters(String text) {
        BreakIterator it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(text);
        return it;
    }

    private static BreakIterator words(String text) {
        BreakIterator it = BreakIterator.getWordInstance(Locale.ROOT);
        it.setText(text);
        return it;
    }

    /** Preserve exact boundaries, including both ends. A click inside a cluster lands after it. */
    public static int snap(String text, int index) {
        if (index <= 0) return 0;
        if (index >= text.length()) return text.length();
        BreakIterator it = characters(text);
        return it.isBoundary(index) ? index : it.following(index);
    }

    public static int move(String text, int index, int amount) {
        index = Math.clamp(index, 0, text.length());
        if (amount == 0) return index;
        BreakIterator it = characters(text);
        if (amount > 0) {
            int next = it.following(index);
            while (--amount > 0 && next != BreakIterator.DONE) next = it.next();
            return next == BreakIterator.DONE ? text.length() : next;
        }
        int previous = it.preceding(index);
        while (++amount < 0 && previous != BreakIterator.DONE) previous = it.previous();
        return previous == BreakIterator.DONE ? 0 : previous;
    }

    /** Like vanilla, a forward jump includes trailing spaces and a backward jump skips them first. */
    public static int word(String text, int index, int amount) {
        index = Math.clamp(index, 0, text.length());
        BreakIterator words = words(text);
        BreakIterator chars = characters(text);
        while (amount > 0 && index < text.length()) {
            index = boundary(words, chars, index, true);
            while (index < text.length() && space(text, index)) index = chars.following(index);
            amount--;
        }
        while (amount < 0 && index > 0) {
            int previous = chars.preceding(index);
            while (previous != BreakIterator.DONE && space(text, previous)) {
                index = previous;
                previous = chars.preceding(index);
            }
            if (index > 0) index = boundary(words, chars, index, false);
            amount++;
        }
        return index;
    }

    private static boolean space(String text, int index) {
        int cp = text.codePointAt(index);
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
    }

    /** Double-click selects just the segment under the pointer, even at its first character. */
    public static Range selection(String text, int index) {
        if (text.isEmpty()) return new Range(0, 0);
        index = Math.clamp(index, 0, text.length());
        BreakIterator words = words(text);
        BreakIterator chars = characters(text);
        int end = index == text.length() ? index : boundary(words, chars, index, true);
        return new Range(boundary(words, chars, end, false), end);
    }

    // Word iterators can report breaks inside a flag or a joined emoji.
    private static int boundary(BreakIterator words, BreakIterator chars, int index, boolean forward) {
        int next = forward ? words.following(index) : words.preceding(index);
        while (!chars.isBoundary(next)) next = forward ? words.next() : words.previous();
        return next;
    }
}
