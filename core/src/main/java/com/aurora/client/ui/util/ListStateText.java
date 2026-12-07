package com.aurora.client.ui.util;

/**
 * Shared wording rules for empty, no-results, loading and error list states
 * (2026-12-06, Q11):
 * <ul>
 *   <li>No-results titles follow {@code No <things> match “<query>”} with curly
 *       quotes and present tense, paired with a short hint.</li>
 *   <li>Loading titles use the single Unicode ellipsis {@code …}.</li>
 *   <li>Titles carry no trailing period.</li>
 * </ul>
 *
 * <p>Lives in {@code core} (ADR 0003) so wording contracts are unit-tested
 * without Minecraft UI classes.
 */
public final class ListStateText {
    public static final String OPEN_QUOTE = "“";
    public static final String CLOSE_QUOTE = "”";
    public static final String ELLIPSIS = "…";
    public static final String DEFAULT_NO_RESULTS_HINT = "Try a shorter or different search";

    private ListStateText() {}

    /**
     * Builds the canonical no-results headline:
     * {@code "No packs match “foo”"} when {@code query} is non-blank, or
     * {@code "No packs match"} when filtering without a text query.
     */
    public static String noResultsTitle(String pluralThings, String query) {
        String things = (pluralThings == null || pluralThings.isBlank()) ? "items" : pluralThings.trim();
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) return "No " + things + " match";
        return "No " + things + " match " + OPEN_QUOTE + trimmed + CLOSE_QUOTE;
    }

    /** Short hint shown beneath a no-results headline. */
    public static String noResultsHint() {
        return DEFAULT_NO_RESULTS_HINT;
    }

    /** Builds a loading headline with {@code …}: {@code "Loading…"} or {@code "Loading packs…"}. */
    public static String loadingTitle(String what) {
        if (what == null || what.isBlank()) return "Loading" + ELLIPSIS;
        return "Loading " + what.trim() + ELLIPSIS;
    }

    /**
     * Normalizes a list-state headline so it never ends with a trailing period
     * while preserving a trailing Unicode ellipsis ({@code …}).
     */
    public static String cleanTitle(String title) {
        if (title == null) return "";
        String t = title.trim();
        if (t.endsWith("...")) {
            t = t.substring(0, t.length() - 3) + ELLIPSIS;
        }
        while (t.endsWith(".") && !t.endsWith(ELLIPSIS)) {
            t = t.substring(0, t.length() - 1).trim();
        }
        return t;
    }
}
