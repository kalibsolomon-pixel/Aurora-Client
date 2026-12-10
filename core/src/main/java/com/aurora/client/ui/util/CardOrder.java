package com.aurora.client.ui.util;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The user's own order for the Features tab's cards (owner, 2026-12-10). Pure core: the saved
 * order is a list of feature ids; ids no longer in the catalog are dropped, and features the
 * saved order does not name (added since it was saved) follow in catalog order.
 */
public final class CardOrder {
    private CardOrder() {}

    /** {@code catalog} in the saved order; an empty or null {@code saved} keeps the catalog order. */
    public static <T> List<T> apply(List<T> catalog, List<String> saved, Function<T, String> id) {
        if (saved == null || saved.isEmpty()) return new ArrayList<>(catalog);
        Map<String, T> byId = new HashMap<>();
        for (T item : catalog) byId.put(id.apply(item), item);
        List<T> ordered = new ArrayList<>(catalog.size());
        for (String key : saved) {
            T item = byId.remove(key);
            if (item != null) ordered.add(item);
        }
        for (T item : catalog) if (byId.containsKey(id.apply(item))) ordered.add(item);
        return ordered;
    }

    /** {@code ids} with the entry at {@code from} moved to {@code to} (both clamped to the list). */
    public static List<String> moved(List<String> ids, int from, int to) {
        List<String> out = new ArrayList<>(ids);
        if (out.isEmpty() || from < 0 || from >= out.size()) return out;
        to = Math.max(0, Math.min(out.size() - 1, to));
        if (from != to) out.add(to, out.remove(from));
        return out;
    }
}
