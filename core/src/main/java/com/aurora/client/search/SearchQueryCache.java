package com.aurora.client.search;

/**
 * One search field's prepared query. Layout, input and drawing can all
 * check it without splitting the same text or building a key each time.
 * Owned by the field on the client thread.
 */
public final class SearchQueryCache {
    private String lastInput;
    private SearchMatcher.Query query;

    /** True on first use and when the normalized text or effective tolerance changes. */
    public boolean update(String input, int tolerance) {
        if (input == null) input = "";
        if (query != null && input.equals(lastInput) && query.tolerance() == tolerance) return false;
        SearchMatcher.Query next = SearchMatcher.query(input, tolerance);
        lastInput = input;
        if (query != null && query.tolerance() == next.tolerance() && query.text().equals(next.text())) return false;
        query = next;
        return true;
    }

    /** The current prepared query after {@link #update}. */
    public SearchMatcher.Query query() {
        return query;
    }

    public void clear() {
        lastInput = null;
        query = null;
    }
}
