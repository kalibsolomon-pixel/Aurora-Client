package com.aurora.client.pulsar;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClipOffersTest {
    private final List<String> released = new ArrayList<>();
    private final ClipOffers<String> offers = new ClipOffers<>(released::add);

    @Test void chatAndDashboardReserveOneWriteAndOnlyCommitOnSuccess() {
        offers.add("a", "footage", "practice", 100);
        var held = offers.begin("a");
        assertNotNull(held);
        assertNull(offers.begin("a"));
        assertEquals(ClipOffers.State.SAVING, offers.state("a"));
        offers.finish("a", false);
        assertEquals(ClipOffers.State.AVAILABLE, offers.state("a"));
        assertSame(held, offers.begin("a"));
        offers.finish("a", true);
        assertEquals(ClipOffers.State.SAVED, offers.state("a"));
        assertNull(offers.begin("a"));
        assertTrue(offers.isEmpty());
        assertTrue(released.isEmpty(), "the writer owns the committed thumbnail");
    }

    @Test void evictionCannotReleaseAnActiveWriteOrReviveAnExpiredOffer() {
        offers.add("a", "first", "", 0);
        offers.begin("a");
        offers.add("b", "second", "", 1);
        offers.add("c", "third", "", 2);
        assertTrue(released.isEmpty());
        offers.finish("a", false);
        assertEquals(List.of("first"), released);
        assertNull(offers.begin("a"));
        offers.begin("b");
        offers.expire(3, true);
        assertEquals(List.of("first", "third"), released);
        offers.finish("b", true);
        assertEquals(ClipOffers.State.SAVED, offers.state("b"));
        assertEquals(List.of("first", "third"), released);
    }

    @Test void failureDoesNotRestartTheExpiryClock() {
        offers.add("a", "original", "", 100);
        offers.begin("a");
        offers.finish("a", false);
        offers.expire(100 + ClipOffers.LIFETIME_MS - 1, false);
        assertNotNull(offers.available("a"));
        offers.expire(100 + ClipOffers.LIFETIME_MS, false);
        assertEquals(List.of("original"), released);
        assertNull(offers.begin("a"));
    }
}
