package com.aurora.client.ui.util;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** The Features tab's user card order (owner, 2026-12-10). */
class CardOrderTest {
    private static final List<String> CATALOG = List.of("a", "b", "c", "d");
    private static final Function<String, String> ID = s -> s;

    @Test
    void noSavedOrderKeepsTheCatalogOrder() {
        assertEquals(CATALOG, CardOrder.apply(CATALOG, List.of(), ID));
        assertEquals(CATALOG, CardOrder.apply(CATALOG, null, ID));
    }

    @Test
    void savedOrderLeadsAndNewFeaturesFollowInCatalogOrder() {
        // "x" was removed from the catalog; "b" and "d" were added after the order was saved.
        assertEquals(List.of("c", "a", "b", "d"), CardOrder.apply(CATALOG, List.of("c", "x", "a"), ID));
    }

    @Test
    void duplicateIdsInASavedOrderAppearOnce() {
        assertEquals(List.of("b", "a", "c", "d"), CardOrder.apply(CATALOG, List.of("b", "b", "a"), ID));
    }

    @Test
    void movedCarriesOneEntryAndClampsTheTarget() {
        assertEquals(List.of("b", "c", "a", "d"), CardOrder.moved(CATALOG, 0, 2));
        assertEquals(List.of("d", "a", "b", "c"), CardOrder.moved(CATALOG, 3, 0));
        assertEquals(List.of("b", "c", "d", "a"), CardOrder.moved(CATALOG, 0, 99));
        assertEquals(CATALOG, CardOrder.moved(CATALOG, 7, 0));
        assertEquals(CATALOG, CardOrder.moved(CATALOG, 1, 1));
    }

    @Test
    void movedNeverChangesItsInput() {
        List<String> ids = new ArrayList<>(CATALOG);
        CardOrder.moved(ids, 0, 3);
        assertEquals(CATALOG, ids);
    }

    @Test
    void cardOrderIsAGlobalPreferenceOutsideProfiles() {
        assertTrue(com.aurora.client.config.profile.ProfileFieldSet.EXCLUDED.contains("moduleCardOrder"));
        assertTrue(new com.aurora.client.config.AuroraConfig().moduleCardOrder.isEmpty());
    }

    @Test
    void arrangeModeIsReachedFromSettingsAndNeverTogglesACard() {
        String pages = SourceTree.read("screen/SettingsPages.java");
        assertTrue(pages.contains("inspector.arrangeFeatures()"));
        String screen = SourceTree.read("screen/SplitMenu.java");
        int guard = screen.indexOf("if (arranging || destinations.containsKey(id))");
        assertTrue(guard >= 0 && guard < screen.indexOf("m::toggle"));
        assertTrue(screen.contains("ModuleManager.getInstance().move(from, to, true)"));
    }
}
