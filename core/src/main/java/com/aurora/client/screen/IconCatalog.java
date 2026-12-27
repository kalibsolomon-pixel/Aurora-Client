package com.aurora.client.screen;

import com.aurora.client.search.SearchIndex;
import com.aurora.client.search.SearchMatcher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Every Material Symbols Rounded icon Aurora bundles, by name — the
 * catalogue behind the icon browser (profile icons, 2026-11-12). Backed by
 * Google's {@code .codepoints} list shipped beside the font
 * ({@code assets/aurora/icons/material_symbols.codepoints}, one
 * {@code name hex} pair per line). Loaded lazily on first use; searches are
 * memoized per query, so a browser re-asking every frame costs nothing.
 *
 * <p>No Minecraft imports (ADR 0003): the resource is read from the
 * classpath.
 */
public final class IconCatalog {
    private IconCatalog() {}

    private static final String RESOURCE = "/assets/aurora/icons/material_symbols.codepoints";

    /** One icon: its Material name (e.g. {@code sports_esports}) and the glyph string to draw. */
    public record Icon(String name, String glyph) {
        /** The name as words, for display ({@code sports_esports} → {@code sports esports}). */
        public String label() { return name.replace('_', ' '); }
    }

    private static volatile List<Icon> icons;
    private static volatile Map<String, Icon> byName;
    private static final AtomicBoolean PRELOAD_STARTED = new AtomicBoolean();
    private static String lastRaw;
    private static int lastTolerance = -1;
    private static String lastQuery;
    private static SearchIndex<Icon> index;
    private static List<Icon> lastResult = List.of();

    /** Starts loading the bundled codepoint table on a background thread so opening a menu pays 0 ms. */
    public static void preloadAsync() {
        if (byName != null || !PRELOAD_STARTED.compareAndSet(false, true)) return;
        Thread.ofVirtual().name("Aurora-IconCatalog").start(IconCatalog::ensureLoaded);
    }

    /** Every icon, in the list's (alphabetical) order. Empty if the list is missing. */
    public static List<Icon> all() {
        List<Icon> list = icons;
        if (list == null) {
            ensureLoaded();
            list = icons;
        }
        return list;
    }

    /** The glyph for {@code name}, or {@code ""} when the name is unknown or blank. */
    public static String glyph(String name) {
        if (name == null || name.isEmpty()) return "";
        Map<String, Icon> map = byName;
        if (map == null) {
            ensureLoaded();
            map = byName;
        }
        Icon icon = map.get(name);
        return icon == null ? "" : icon.glyph();
    }

    private static synchronized void ensureLoaded() {
        if (byName == null) load();
    }

    /**
     * Icons matching {@code query} through the shared
     * {@link com.aurora.client.search.SearchMatcher} (every word must match,
     * within the configured typo tolerance; underscores read as spaces),
     * best match first. A blank query returns every icon in list order. The
     * last query's result is reused.
     */
    public static synchronized List<Icon> search(String query) {
        return search(query, SearchMatcher.configuredTolerance());
    }

    /** {@link #search(String)} with an explicit typo tolerance. */
    public static synchronized List<Icon> search(String query, int tolerance) {
        if (query == null) query = "";
        if (query.equals(lastRaw) && tolerance == lastTolerance) return lastResult;
        var q = SearchMatcher.query(query, tolerance);
        if (!q.text().equals(lastQuery) || q.tolerance() != lastTolerance) {
            lastResult = q.isEmpty() ? all() : index().search(query, tolerance).stream()
                    .map(SearchIndex.Hit::value).toList();
            lastQuery = q.text();
            lastTolerance = q.tolerance();
        }
        lastRaw = query;
        return lastResult;
    }

    private static SearchIndex<Icon> index() {
        if (index == null) {
            List<SearchIndex.Entry<Icon>> entries = new ArrayList<>(all().size());
            for (Icon icon : all()) {
                var field = new SearchIndex.Field(SearchMatcher.target(icon.name()), 1, null);
                entries.add(new SearchIndex.Entry<>(icon, List.of(field)));
            }
            index = new SearchIndex<>(entries);
        }
        return index;
    }

    private static void load() {
        List<Icon> list = new ArrayList<>(4600);
        Map<String, Icon> map = new HashMap<>(8192);
        try (InputStream in = IconCatalog.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 32768);
                String line;
                while ((line = reader.readLine()) != null) {
                    int len = line.length();
                    int s0 = 0;
                    while (s0 < len && line.charAt(s0) <= ' ') s0++;
                    if (s0 >= len) continue;
                    int e0 = s0;
                    while (e0 < len && line.charAt(e0) > ' ') e0++;
                    int s1 = e0;
                    while (s1 < len && line.charAt(s1) <= ' ') s1++;
                    if (s1 >= len) continue;
                    int e1 = s1;
                    while (e1 < len && line.charAt(e1) > ' ') e1++;
                    int tail = e1;
                    while (tail < len && line.charAt(tail) <= ' ') tail++;
                    if (tail < len) continue;
                    int codepoint;
                    try {
                        codepoint = Integer.parseInt(line, s1, e1, 16);
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    String name = line.substring(s0, e0);
                    Icon icon = new Icon(name, Character.toString(codepoint));
                    list.add(icon);
                    map.put(name, icon);
                }
            }
        } catch (IOException ignored) {
            // A missing or unreadable list leaves the catalogue empty; callers fall back.
        }
        icons = Collections.unmodifiableList(list);
        byName = map;
    }
}
