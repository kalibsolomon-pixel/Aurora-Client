package com.aurora.client.screen;

import com.aurora.client.SourceTree;
import com.aurora.client.ui.util.MenuScale;
import com.aurora.client.ui.util.SplitLayout;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression boundaries for the only feature and settings host. */
class SplitMenuTest {
    @Test void compactWindowsKeepBothPanesAndRoundTripPointerCoordinates() {
        for (int w : new int[]{320, 499, 500, 640, 749, 850, 1070, 1920}) {
            for (int h : new int[]{240, 315, 400, 520, 760, 1080}) {
                for (boolean bitmap : new boolean[]{false, true}) {
                    for (float requested : new float[]{MenuScale.AUTO, 1.5f, MenuScale.MAX}) {
                        var original = MenuScale.resolve(w, h, 3, requested, bitmap);
                        var space = SplitLayout.fit(original, w, h, bitmap);
                        assertTrue(SplitLayout.fits(space.auroraWidth(), space.auroraHeight()));
                        if (SplitLayout.fits(original.auroraWidth(), original.auroraHeight())) assertSame(original, space);
                        assertTrue(space.menuScale() <= original.menuScale());
                        var layout = SplitLayout.resolve(space.auroraWidth(), space.auroraHeight());
                        assertTrue(layout.sidebar() >= 146);
                        assertTrue(layout.detail().width() >= 330);
                        assertTrue(space.toDevice(layout.detail().x() + layout.detail().width()) <= w);
                        assertTrue(space.toDevice(layout.frame().y() + layout.frame().height()) <= h);
                        assertEquals(layout.detail().x(), space.toAurora(space.toGui(layout.detail().x())), 0.0001);
                    }
                }
            }
        }
    }

    @Test void thereIsNoAlternateGridOrStandaloneFeatureRoute() {
        String factory = SourceTree.read("screen/AuroraScreen.java");
        String sidebar = SourceTree.read("screen/SplitMenu.java");
        String detail = SourceTree.read("screen/FeatureDetailScreen.java");
        assertFalse(factory.contains("extends Screen"));
        assertTrue(factory.contains("new SplitMenu(null).detail()"));
        assertTrue(detail.contains("new SplitMenu(parent).forFeature(meta)"));
        assertTrue(detail.contains("sidebar.init(this, split, font, this::addWidget)"));
        assertFalse(sidebar.contains("SplitLayout.fits("));
        assertFalse(sidebar.contains("new AuroraScreen("));
        assertTrue(sidebar.contains("new ProfileManagerScreen(host, profileSidebar())"));
        assertTrue(SourceTree.read("screen/ProfileManagerScreen.java").contains("sidebar.initProfiles("));
    }

    @Test void onlyTheFirstPaneAnimatesTheSharedWindow() {
        String menu = SourceTree.read("screen/SplitMenu.java");
        String detail = SourceTree.read("screen/FeatureDetailScreen.java");
        String profiles = SourceTree.read("screen/ProfileManagerScreen.java");
        String manager = SourceTree.read("screen/ManagerListScreen.java");
        assertTrue(menu.contains("opensWindow = !opened;\n            opened = true;"));
        assertTrue(detail.contains("reducedMotion || !sidebar.opensWindow"));
        assertTrue(profiles.contains("animateWindow() { return sidebar.opensWindow; }"));
        assertTrue(manager.contains("animateWindow() ? windowMotion.progress(now, reduced) : 1f"));
        assertTrue(manager.contains("reducedMotion || !animateWindow()"));
    }

    @Test void openingAMenuDoesNotRebuildFeatureSearch() {
        String menu = SourceTree.read("screen/SplitMenu.java");
        String constructor = menu.substring(menu.indexOf("SplitMenu(Screen parent)"), menu.indexOf("private SearchIndex<Module> searchIndex()"));
        assertFalse(constructor.contains("searchIndex()"));
        assertFalse(constructor.contains("builder()"));
        assertTrue(menu.contains("int tolerance = SearchMatcher.configuredTolerance()"));
        assertTrue(menu.contains("searchIndex().search(query, tolerance)"));
        assertTrue(menu.contains("places.search(query, tolerance)"));
        assertTrue(menu.contains("placesRevision != feature.revision() || !scope.equals(placesScope)"));
        assertTrue(menu.contains("List.copyOf(FeatureRegistry.settingsPages())"));
        assertTrue(menu.contains("cachedSearch.modules == modules && cachedSearch.pages.equals(pages)"));
    }

    @Test void globalSearchRoutesControlsPagesAndProfilesBeforeFeatureToggles() {
        String menu = SourceTree.read("screen/SplitMenu.java");
        assertTrue(menu.contains("indexedProfiles.equals(profiles)"));
        assertTrue(menu.contains("screen.revealMatch(via.get(id)"));
        assertTrue(menu.contains("new ProfileOptionsScreen("));
        String add = menu.substring(menu.indexOf("private void add(Module"), menu.indexOf("m::toggle"));
        for (String prefix : java.util.List.of("profile/", "page/", "control/", "waypoint/", "manager/"))
            assertTrue(add.contains(prefix), prefix);
    }

    @Test void sidebarReusesControlsAndSeparatesNavigationFromToggling() {
        String menu = SourceTree.read("screen/SplitMenu.java");
        assertTrue(menu.contains("byId.computeIfAbsent(m.id"));
        assertTrue(menu.contains("if (!arranging) inspect(m)"));
        assertTrue(menu.contains("m::toggle"));
        assertTrue(menu.contains("row.available(slot >= 0 && i < end)"));
        assertTrue(menu.contains("for (Row row : rows) row.available(false)"));
        assertFalse(menu.substring(menu.indexOf("void paint(")).contains("new SemanticActionControl"));
    }

    @Test void paintingPointerAndKeyboardUseTheSameVisibleRows() {
        String host = SourceTree.read("screen/FeatureDetailScreen.java");
        assertTrue(host.contains("FeatureSetting.setHostBand(rowsLayout.viewport())"));
        assertTrue(host.contains("rowsLayout.visible(box, layoutScroll())"));
        assertTrue(host.contains("rowsLayout.hitTest(mouseX, mouseY, layoutScroll())"));
        assertTrue(host.contains("bodyBand.intersects(control.getX()"));
        assertTrue(host.contains("FeatureSetting.clearHostBand()"));
        assertTrue(host.indexOf("sidebar.navigate(this, _kev)") < host.indexOf("super.keyPressed(_kev)"));
        assertTrue(host.contains("FocusReveal.afterNavigation("));
    }
}
