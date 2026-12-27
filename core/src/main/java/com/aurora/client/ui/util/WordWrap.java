package com.aurora.client.ui.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import com.aurora.client.port.TextMetrics;

/** Measured wrapping at whitespace only. A word is never divided between lines. */
public final class WordWrap {
    private static final Pattern WHITESPACE = Pattern.compile("(?U)\\s+");

    private WordWrap() {}

    /** True when {@code s} has no leading/trailing whitespace, no control/non-ASCII spaces, and no double spaces. */
    static boolean isNormalizedSingleSpaced(String s) {
        int len = s.length();
        if (len == 0) return false;
        boolean prevSpace = true; // rejects leading space too
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c == ' ') {
                if (prevSpace) return false;
                prevSpace = true;
            } else if (c < 0x20 || (c > 0x7E && (Character.isWhitespace(c) || Character.isSpaceChar(c)))) {
                return false;
            } else {
                prevSpace = false;
            }
        }
        return !prevSpace; // rejects trailing space
    }

    /** Normalized whitespace-collapsed string, avoiding regex compilation on normal UI labels. */
    static String normalizeSpaces(String text) {
        if (isNormalizedSingleSpaced(text)) return text;
        String stripped = text.strip();
        if (stripped.isEmpty()) return "";
        return String.join(" ", WHITESPACE.split(stripped));
    }

    public static List<String> lines(String text, int maxWidth, int maxLines, TextMetrics measure) {
        if (text == null || text.isBlank() || maxWidth <= 0 || maxLines <= 0) return List.of();
        if (isNormalizedSingleSpaced(text) && measure.width(text) <= maxWidth) {
            return List.of(text);
        }
        String[] words = WHITESPACE.split(text.strip());
        List<String> result = new ArrayList<>(maxLines);
        String line = "";
        for (int i = 0; i < words.length; i++) {
            String candidate = line.isEmpty() ? words[i] : line + " " + words[i];
            if (!line.isEmpty() && measure.width(candidate) > maxWidth) {
                result.add(line);
                line = "";
                if (result.size() == maxLines) {
                    result.set(maxLines - 1, indicateMore(result.get(maxLines - 1), maxWidth, measure));
                    return List.copyOf(result);
                }
                candidate = words[i];
            }
            // An oversized word remains on one line; ellipsis provides a bounded fallback.
            line = fit(candidate, maxWidth, measure);
        }
        if (!line.isEmpty()) result.add(line);
        return List.copyOf(result);
    }

    /** Reserve the last line's ellipsis without cutting a word that fit before it was added. */
    private static String indicateMore(String line, int maxWidth, TextMetrics measure) {
        if (line.endsWith("…")) return line;
        if (measure.width(line + " …") <= maxWidth) return line + " …";
        if (measure.width(line + "…") <= maxWidth) return line + "…";
        int end = TextFit.ellipsizedEnd(line, maxWidth, 0, measure::width);
        int space = line.lastIndexOf(' ', end);
        return space > 0 ? line.substring(0, space) + "…" : fit(line + "…", maxWidth, measure);
    }

    private static String fit(String text, int maxWidth, TextMetrics measure) {
        if (measure.width(text) <= maxWidth) return text;
        if (measure.width("…") > maxWidth) return "";
        // Cluster-boundary truncation (TextFit); trailing whitespace between
        // the cut and the ellipsis still folds away.
        int end = TextFit.ellipsizedEnd(text, maxWidth, 0, measure::width);
        return text.substring(0, end).stripTrailing() + "…";
    }
}
