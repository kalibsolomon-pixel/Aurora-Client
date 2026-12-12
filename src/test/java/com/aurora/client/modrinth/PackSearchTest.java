package com.aurora.client.modrinth;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class PackSearchTest {
    private final List<CompletableFuture<List<ModrinthProject>>> requests = new ArrayList<>();
    private final PackSearch search = new PackSearch((query, category) -> {
        var request = new CompletableFuture<List<ModrinthProject>>();
        requests.add(request);
        return request;
    });
    private final ModrinthProject featured = new ModrinthProject("id", "slug", "Featured",
            "Author", "Description", null, 10, 5);

    @Test void cachedFeedSupersedesBothLateAndAlreadyFinishedSearches() {
        search.submit("", null);
        assertNull(search.poll());
        requests.getFirst().complete(List.of(featured));
        var feed = search.poll();
        assertEquals(List.of(featured), feed.projects());
        search.submit("ocean", null);
        search.submit("", null);
        assertEquals(feed, search.poll());
        requests.getLast().complete(List.of());
        assertNull(search.poll());
        search.submit("sky", null);
        requests.getLast().completeExceptionally(new IOException("offline"));
        search.submit("", null);
        assertEquals(feed, search.poll());
        assertNull(search.poll());
        assertEquals(3, requests.size());
    }

    @Test void failuresAllowRetriesAndEmptyResultsAreCachedPerCategory() {
        search.submit("ice", "realistic");
        requests.getLast().completeExceptionally(new IOException("offline"));
        assertTrue(search.poll().failed());
        search.submit("ice", "realistic");
        requests.getLast().complete(List.of());
        assertEquals(new PackSearch.Result(List.of(), false), search.poll());
        search.submit("ice", "themed");
        assertNull(search.poll());
        requests.getLast().complete(List.of(featured));
        assertEquals(List.of(featured), search.poll().projects());
        search.submit(" ice ", "realistic");
        assertTrue(search.poll().projects().isEmpty());
        assertEquals(3, requests.size());
    }

    @Test void slowRequestCannotWinAndRecentlyUsedEntriesSurviveEviction() {
        search.submit("slow", null);
        for (int i = 0; i < 32; i++) {
            search.submit("pack" + i, null);
            requests.getLast().complete(List.of(featured));
            assertFalse(search.poll().failed());
        }
        requests.getFirst().completeExceptionally(new IOException("late"));
        assertNull(search.poll());
        search.submit("pack0", null);
        assertNotNull(search.poll());
        search.submit("extra", null);
        requests.getLast().complete(List.of());
        assertNotNull(search.poll());
        search.submit("pack0", null);
        assertNotNull(search.poll());
        search.submit("pack1", null);
        assertNull(search.poll());
    }
}
