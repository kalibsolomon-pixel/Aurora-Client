package com.aurora.client.memory;

import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.gui.Font;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Fitting Memory's dot-separated detail lines without cutting a word (the overflow rule). */
final class MemoryText {
    static final String SEPARATOR = " · ";
    private static final Pattern SPLIT = Pattern.compile(Pattern.quote(SEPARATOR));
    private static final int CACHE_SIZE = 256;
    private static final int MIN_ELLIPSIS_ROOM = 36;
    private static final Map<String, String> FITTED = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > CACHE_SIZE; }
    };

    private MemoryText() {}

    /** Keep the exact paused frame in view, dropping the total first on narrow strips. */
    static String playbackTime(Font font, long position, long duration, boolean precise, int width) {
        String current = precise ? MemoryTimelineView.formatPrecise(position) : MemoryNotices.duration(position);
        String total = precise ? MemoryTimelineView.formatPrecise(duration) : MemoryNotices.duration(duration);
        String pair = current + " / " + total;
        return font.width(pair) <= width ? pair : current;
    }

    /** Whole parts from the left while they fit; a bounded ellipsis only when the first part alone does not. */
    static String fitParts(Font font, String text, int width) {
        return fit(font, text, width, false, false);
    }

    /** Same as {@link #fitParts}, measured in the caption role (§4.1). */
    static String fitCaptionParts(Font font, String text, int width) {
        return fit(font, text, width, false, true);
    }

    /**
     * Whole parts from the left while they fit; if a single-word final part
     * (such as a long server address) overflows with enough room left, applies
     * a bounded ellipsis to that word instead of dropping it entirely.
     */
    static String fitPartsEllipsizeLastWord(Font font, String text, int width) {
        return fit(font, text, width, true, false);
    }

    /** Same as {@link #fitPartsEllipsizeLastWord}, measured in the caption role (§4.1). */
    static String fitCaptionPartsEllipsizeLastWord(Font font, String text, int width) {
        return fit(font, text, width, true, true);
    }

    private static String fit(Font font, String text, int width, boolean ellipsizeLastWord, boolean caption) {
        String key = (caption ? "c" : "b") + (ellipsizeLastWord ? "1:" : "0:") + AuroraFontRenderer.styleKey()
                + ":" + width + "\u0000" + text;
        String fitted = FITTED.get(key);
        if (fitted != null) return fitted;
        String[] parts = SPLIT.split(text);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            String next = b.isEmpty() ? part : b + SEPARATOR + part;
            int nextW = caption ? AuroraFontRenderer.captionWidth(font, next) : font.width(next);
            if (nextW > width) {
                if (ellipsizeLastWord && !b.isEmpty() && i == parts.length - 1 && part.indexOf(' ') < 0) {
                    int prefixW = caption ? AuroraFontRenderer.captionWidth(font, b + SEPARATOR) : font.width(b + SEPARATOR);
                    int remaining = width - prefixW;
                    if (remaining >= MIN_ELLIPSIS_ROOM) {
                        String shortPart = caption
                                ? AuroraFontRenderer.ellipsizeCaption(font, part, remaining)
                                : AuroraFontRenderer.ellipsize(font, part, remaining, 1);
                        if (!shortPart.isEmpty()) b.append(SEPARATOR).append(shortPart);
                    }
                }
                break;
            }
            b.setLength(0);
            b.append(next);
        }
        fitted = b.isEmpty()
                ? (caption ? AuroraFontRenderer.ellipsizeCaption(font, parts[0], width)
                        : AuroraFontRenderer.ellipsize(font, parts[0], width, 1))
                : b.toString();
        FITTED.put(key, fitted);
        return fitted;
    }
}
