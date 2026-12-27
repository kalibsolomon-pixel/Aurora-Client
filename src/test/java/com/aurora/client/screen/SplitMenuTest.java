package com.aurora.client.screen;

import com.aurora.client.SourceTree;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.diagnostics.HardwareMonitor;
import com.aurora.client.feature.FeatureCatalog;
import com.aurora.client.module.Module;
import com.aurora.client.screen.setting.BooleanSetting;
import com.aurora.client.screen.setting.PairSetting;
import com.aurora.client.screen.setting.SectionHeaderSetting;
import com.aurora.client.screen.setting.SliderSetting;
import com.aurora.client.search.SearchIndex;
import java.util.List;
import com.aurora.client.ui.util.MenuScale;
import com.aurora.client.ui.util.SplitLayout;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression boundaries for the only feature and settings host. */
class SplitMenuTest {
    @Test void retiredNamesAndSharedControlsFindTheirNewDestinations() {
        var builder = SearchIndex.<Module>builder();
        for (String id : List.of("overlays", "animations", "cps", "keystrokes", "visual_effects", "info_module")) {
            SplitMenu.addSearchEntry(builder, new Module(id, id, ""), null, null);
        }
        var index = builder.build();
        assertEquals("overlays", index.search("No Fog", 0).getFirst().value().id);
        for (String term : List.of("Skybox", "Aurora Sky", "Northern Lights", "Aurora Borealis")) {
            assertEquals("overlays", index.search(term, 0).getFirst().value().id);
        }
        assertEquals("animations", index.search("Hurt Cam", 0).getFirst().value().id);
        assertEquals("info_module", index.search("F3", 0).getFirst().value().id);
        assertTrue(index.search("CPS", 0).stream().anyMatch(hit -> hit.value().id.equals("keystrokes")));
        assertTrue(index.search("CPS", 0).stream().anyMatch(hit -> hit.value().id.equals("cps")));
    }

    @Test void trialSummaryRefreshesOnTheNextReadAfterAChange() {
        var revision = new java.util.concurrent.atomic.AtomicLong();
        var value = new java.util.concurrent.atomic.AtomicReference<>("Apply");
        var row = StatusRow.summary("Next step", value::get, revision::get);
        assertEquals("Apply", row.currentDescription());
        value.set("Retest");
        revision.incrementAndGet();
        assertEquals("Retest", row.currentDescription());
        value.set("Measure again");
        revision.incrementAndGet();
        assertEquals("Measure again", row.currentDescription());
    }

    @Test void changingTheFpsGoalInvalidatesSummariesOnce(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        // HardwareMonitor reads the directory when it loads, and this may be the first test to load it.
        try { ConfigDirectory.get(); } catch (IllegalStateException unset) { ConfigDirectory.set(dir); }
        var cfg = AuroraConfig.get();
        var preset = cfg.perfTarget;
        int custom = cfg.perfCustomFps;
        try {
            cfg.perfTarget = AuroraConfig.PerformanceTarget.CUSTOM;
            cfg.perfCustomFps = 132;
            HardwareMonitor.targetResult();
            long prior = HardwareMonitor.summaryRevision();
            cfg.perfCustomFps = 144;
            HardwareMonitor.targetResult();
            assertEquals(prior + 1, HardwareMonitor.summaryRevision());
            HardwareMonitor.advice();
            assertEquals(prior + 1, HardwareMonitor.summaryRevision());
        } finally {
            cfg.perfTarget = preset;
            cfg.perfCustomFps = custom;
            HardwareMonitor.targetResult();
        }
    }

    @Test void eachCategoryCanBeReachedFromTheShortestSidebar() {
        var layout = SplitLayout.resolve(500, 316);
        var groups = java.util.EnumSet.noneOf(FeatureGroup.class);
        for (var feature : FeatureCatalog.featuresOn(FeatureCatalog.Tab.MODULES))
            groups.add(FeatureGroup.of(feature.id()));
        assertEquals(java.util.EnumSet.allOf(FeatureGroup.class), groups);
        assertEquals(FeatureGroup.VIEW, FeatureGroup.of("toggle_sprint_sneak"));
        assertEquals(FeatureGroup.WORLD, FeatureGroup.of("full_bright"));
        assertEquals(FeatureGroup.TRACKERS, FeatureGroup.of("cps"));
        assertEquals(FeatureGroup.WORLD, FeatureGroup.of("nametags"));
        assertEquals(FeatureGroup.MEDIA, FeatureGroup.of("streamer_mode"));
        assertEquals(FeatureGroup.MEDIA, FeatureGroup.of("memory"));
        assertEquals(FeatureGroup.HUD, FeatureGroup.of("inventory_hud"));
        int height = layout.sidebarHeight(layout.frame().y() + 96);
        assertEquals(groups.size(), SplitLayout.sidebarRows(height, groups.size()));
        assertEquals(6, SplitLayout.sidebarRows(height, 0));
        for (String map : List.of("waypoints", "minimap", "world_map"))
            assertEquals(FeatureGroup.MAPS, FeatureGroup.of(map));
    }

    @Test void exactDestinationBeatsSimilarlyNamedControlWithoutChangingCachedResults() {
        var section = new SplitMenu.ControlResult("info_module", 0, 0, "Performance", "Info HUD");
        var page = new Module("page/Performance", "Performance", "Settings");
        var cached = List.of(new SearchIndex.Hit<Module>(section, 300, "Performance"),
                new SearchIndex.Hit<>(page, 300, null));
        assertSame(page, SplitMenu.prioritizeDestination(cached, "performance").getFirst().value());
        assertSame(section, cached.getFirst().value());
        assertSame(cached, SplitMenu.prioritizeDestination(cached, "perf"));
    }

    @Test void sectionAndPageSearchDistinguishRepeatedLabelsAndBothHalvesOfPairs() {
        var pair = new PairSetting(new BooleanSetting("Outline", () -> true, v -> {}).resetDefault(() -> false),
                SliderSetting.ofInt("Thickness", () -> 2, v -> {}, 1, 5).resetDefault(() -> 1));
        var feature = new FeatureMetadata("example", "Style", "", () -> true, v -> {}, List.of(
                new SectionHeaderSetting("Target"), pair, new SectionHeaderSetting("Others"),
                new BooleanSetting("Outline", () -> false, v -> {}))).pageSummary("Highlight nearby players.");
        var page = new SettingsPages.Page("World", List.of(feature));
        var builder = SearchIndex.<Module>builder();
        SplitMenu.addSearchEntry(builder, new Module(feature.id, feature.displayName, ""), feature, page);
        var index = builder.build();
        for (String query : List.of("target outline", "thickness world")) {
            var found = assertInstanceOf(SplitMenu.ControlResult.class, index.search(query, 0).getFirst().value());
            assertEquals(1, found.row);
            assertEquals("example", found.ownerId);
            assertEquals("World / Style / Target", found.description);
        }
        assertEquals(2, index.search("outline", 0).size());
        assertEquals(3, ((SplitMenu.ControlResult) index.search("others outline", 0).getFirst().value()).row);
        assertEquals("example", index.search("nearby", 0).getFirst().value().id);
    }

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
        String route = menu.substring(menu.indexOf("private void inspect(Module module,"),
                menu.indexOf("private int start()"));
        assertTrue(route.contains("screen.revealMatch(match,"));
        assertTrue(route.contains("new ProfileOptionsScreen("));
        assertTrue(route.contains("if (module instanceof ControlResult hit) screen.reveal("));
        assertTrue(route.contains("new SplitMenu(origin)"));
        for (String prefix : List.of("profile/", "page/", "waypoint/", "manager/"))
            assertTrue(route.contains(prefix), prefix);
        assertFalse(route.contains(".toggle()"));
        assertFalse(route.contains(".setEnabled("));
        assertTrue(menu.contains("suggestions.restore(returnIndex, returnOffset)"));
        assertTrue(menu.contains("suggestions.show(search, layout, font, choices)"));
        assertFalse(menu.contains("@favorites"));
    }

    @Test void sidebarReusesControlsAndSeparatesNavigationFromToggling() {
        String menu = SourceTree.read("screen/SplitMenu.java");
        assertTrue(menu.contains("byId.computeIfAbsent(m.id"));
        assertTrue(menu.contains("if (!arranging) inspect(m)"));
        assertTrue(menu.contains("m::toggle"));
        assertTrue(menu.contains("if (i < begin || i >= end) rows.get(i).available(false)"));
        assertTrue(menu.contains("Math.min(top + viewportHeight, rowTop(i + 1)) - ry"));
        assertTrue(menu.contains("for (Row row : rows) row.available(false)"));
        assertFalse(menu.substring(menu.indexOf("void paint(")).contains("new SemanticActionControl"));
    }

    @Test void everyScrolledPixelBelongsToExactlyOnePaintedSidebarRow() {
        for (int height = 180; height <= 320; height++) {
            int slots = SplitLayout.sidebarRows(height, 0);
            var list = new SplitLayout.Sidebar(53, slots, height);
            assertEquals(list.edge(53) - height, list.maxScroll());
            for (int pixel = 0; pixel < list.edge(53); pixel++) {
                int row = list.rowAt(pixel);
                assertTrue(list.edge(row) <= pixel && pixel < list.edge(row + 1));
                assertEquals(row + slots, list.rowAt(pixel + height));
            }
        }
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

    @Test void instantSearchTakesTypingOnFeaturesButNotOnSettingsOrItemScale() {
        var zoom = new InspectorPage(new FeatureMetadata("zoom", "Zoom", "", () -> true, value -> {}, List.of()));
        var itemScale = new InspectorPage(new FeatureMetadata("item_scale", "Item Scale", "", () -> true, value -> {}, List.of()));
        var settings = new InspectorPage(new SettingsPages.Page("General", List.of()));
        assertTrue(SplitMenu.instantSearch(zoom, "", true));
        assertFalse(SplitMenu.instantSearch(zoom, "", false));
        assertFalse(SplitMenu.instantSearch(itemScale, "", true), "typing here adds an item");
        assertTrue(SplitMenu.instantSearch(itemScale, "ite", true), "a search in progress keeps the keyboard");
        assertFalse(SplitMenu.instantSearch(settings, "", true));
    }

    @Test void switchingFeaturesInPlaceKeepsInstantSearchFocused() {
        String menu = SourceTree.read("screen/SplitMenu.java");
        String navigate = menu.substring(menu.indexOf("FeatureDetailScreen navigateInPlaceOrDetail()"));
        navigate = navigate.substring(0, navigate.indexOf("return detail()"));
        assertTrue(navigate.indexOf("hostScreen.navigatedInPlace()") > navigate.indexOf("hostScreen.switchPage(next)"));

        // Vanilla focuses the clicked row once its action returns, so the click has to hand focus back afterwards.
        String host = SourceTree.read("screen/FeatureDetailScreen.java");
        String click = host.substring(host.indexOf("public boolean mouseClicked("));
        int dispatched = click.indexOf("if (super.mouseClicked(_ev, _doubleClicked)) {");
        assertTrue(dispatched >= 0);
        int refocused = click.indexOf("if (navigatedInPlace) sidebar.focusInstantSearch(this)");
        assertTrue(refocused > dispatched && refocused < click.indexOf("return true;", dispatched));
    }

    @Test void resizePreservesStateWhileReturnReinitializesDestination() {
        String host = SourceTree.read("screen/FeatureDetailScreen.java");
        int start = host.indexOf("protected void repositionElements()");
        assertTrue(start >= 0);
        String body = host.substring(start, host.indexOf("\n    }", start));
        int flagRead = body.indexOf("boolean returning = transientStateClosed;");
        int earlyResize = body.indexOf("if (!returning) {");
        int superResize = body.indexOf("super.repositionElements();", earlyResize);
        assertTrue(flagRead >= 0 && earlyResize > flagRead && superResize > earlyResize,
                "live resize must return early before running return-reopen hooks");
        assertTrue(body.contains("!sidebar.isArranging()"));
        int pageChangedBlock = body.indexOf("if (pageChanged) {");
        assertTrue(pageChangedBlock > 0);
        assertTrue(body.indexOf("recordEdits();", pageChangedBlock) > pageChangedBlock);
        assertTrue(body.indexOf("this.fittedTitleRoom = -1;", pageChangedBlock) > pageChangedBlock);
        assertTrue(body.contains("refreshEditBaseline(pageChanged);"));
    }

    @Test void arrangementAndTabSwitchesKeepCleanSidebarStateAndTabOrder() {
        String menu = SourceTree.read("screen/SplitMenu.java");
        assertTrue(menu.contains("boolean wasArranging = arranging;"));
        assertTrue(menu.contains("keptDetail = wasArranging ? null : host;"));
        assertTrue(menu.contains("if (search != null) search.setValue(\"\");"));

        String detail = SourceTree.read("screen/FeatureDetailScreen.java");
        assertTrue(detail.contains("int base = 3000 + settingIndices.getOrDefault(setting, 999) * 4096;"));
        assertTrue(detail.contains("if (controls.isEmpty()) registeredSettingControls.remove(setting);"));
        assertTrue(detail.contains("for (var entry : registeredSettingControls.entrySet())"));
        assertTrue(detail.contains("control.setScrollFocusTarget(false);"));

        String page = SourceTree.read("screen/InspectorPage.java");
        assertTrue(page.contains("row instanceof com.aurora.client.screen.setting.ParticleConfigSetting"));

        String setting = SourceTree.read("screen/setting/FeatureSetting.java");
        assertTrue(setting.contains("SettingRowLayout.inspectorTrackWidth(innerWidth, trackW)"),
                "inspector slider track must size against innerWidth so wide single-column rows never squash labels");

        String hudEditor = SourceTree.read("screen/HudEditorScreen.java");
        assertTrue(hudEditor.contains("setTabOrderGroup(1000 +"));
    }

    @Test void resourcePackManagerReconcilesProvisionalSnapshotsAndVanillaMovementPredicates() {
        String packs = SourceTree.read("screen/ResourcePackManagerScreen.java");
        assertTrue(packs.contains("new DiskSnapshot(packDir, nested, scan, false)"),
                "startup seed must remain provisional until reconciled against live repository");
        assertTrue(packs.contains("prev.authoritative()"));
        int rescan = packs.indexOf("private void rescanDiskAndModel(boolean reloadRepo)");
        assertTrue(rescan >= 0);
        String rescanBody = packs.substring(rescan, packs.indexOf("\n    }", rescan));
        assertTrue(rescanBody.indexOf("PackFolderTree.scanDisk(packDir, nested)") < rescanBody.indexOf("model.findNewPacks()"),
                "disk scan must precede repository reload so mid-reload drops cannot be missed");
        assertTrue(packs.contains("private PackCompatibility compatibilityOf(PackSelectionModel.Entry entry)"));
        assertTrue(packs.contains("boolean canUp = i > 0 && !fixedFlags[i - 1];"));
        assertTrue(packs.contains("boolean canDown = i + 1 < selCount && !fixedFlags[i + 1];"));
        assertFalse(packs.contains("!selfFixed"));
        assertTrue(packs.contains("upBtn.setTabOrderGroup(rowTabBase);"));
    }
}
