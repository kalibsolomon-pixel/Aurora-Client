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
import java.util.regex.Pattern;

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
    private static String lastRaw;
    private static int lastTolerance = -1;
    private static String lastQuery;
    private static SearchIndex<Icon> index;
    private static List<Icon> lastResult = List.of();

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
        List<Icon> list = new ArrayList<>();
        Map<String, Icon> map = new HashMap<>();
        try (InputStream in = IconCatalog.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                var pair = Pattern.compile("(\\S+)\\s+(\\S+)").matcher("");
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (!pair.reset(line).matches()) continue;
                    int codepoint;
                    try {
                        codepoint = Integer.parseInt(line, pair.start(2), pair.end(2), 16);
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    Icon icon = new Icon(pair.group(1), Character.toString(codepoint));
                    list.add(icon);
                    map.put(icon.name(), icon);
                }
            }
        } catch (IOException ignored) {
            // A missing or unreadable list leaves the catalogue empty; callers fall back.
        }
        icons = Collections.unmodifiableList(list);
        byName = map;
    }
}
