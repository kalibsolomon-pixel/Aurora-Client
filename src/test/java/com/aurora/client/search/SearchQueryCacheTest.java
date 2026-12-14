package com.aurora.client.search;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SearchQueryCacheTest {
    @Test void reusesPreparedWordsAcrossFramesAndEquivalentSpellings() {
        var cache = new SearchQueryCache();
        assertTrue(cache.update("Dripping water", 2));
        var query = cache.query();
        assertFalse(cache.update(new String("Dripping water"), 2));
        assertFalse(cache.update(" dripping_water  ", 2));
        assertSame(query, cache.query());
        assertFalse(cache.update(" dripping_water  ", 2));
        assertTrue(cache.update(" dripping_water  ", 0));
        assertEquals(0, cache.query().tolerance());
        assertTrue(cache.update("flame", 0));
        assertArrayEquals(new String[]{"flame"}, cache.query().words());
        assertTrue(cache.update("flame", 3));
        assertFalse(cache.update("flame", 4));
    }

    @Test void clearingForcesANewListOnReopen() {
        var cache = new SearchQueryCache();
        assertTrue(cache.update(null, -1));
        assertTrue(cache.query().isEmpty());
        assertFalse(cache.update("", 0));
        cache.clear();
        assertTrue(cache.update("", 0));
        assertTrue(cache.query().isEmpty());
    }
}
