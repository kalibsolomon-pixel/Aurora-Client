package com.aurora.client.screen;

import com.aurora.client.screen.setting.BooleanSetting;
import com.aurora.client.screen.setting.SectionHeaderSetting;
import com.aurora.client.screen.setting.SliderSetting;
import com.aurora.client.ui.layout.ScreenLayout;
import com.aurora.client.ui.util.SettingRowLayout;
import com.aurora.client.ui.util.SplitLayout;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class InspectorPageTest {
    @Test void pairedSectionsClearTheTallerColumnAndStackOnCompactScreens() {
        var entries = new java.util.ArrayList<FeatureMetadata>();
        for (int i = 0; i < 5; i++) {
            var row = new BooleanSetting("Show " + i, () -> true, value -> {});
            entries.add(new FeatureMetadata("id" + i, "Section " + i, "", () -> true, v -> {}, List.of(row))
                    .pageGroup(true));
        }
        var page = new InspectorPage(new SettingsPages.Page("Keybinds", entries));
        var rows = page.meta.settings;
        SectionHeaderSetting.bind(rows, page.meta.id);
        page.expandColumns();
        for (int width : new int[]{480, 296, 480}) {
            page.resize(width, 100);
            var layout = new ScreenLayout();
            layout.begin(null);
            page.begin(0, 10);
            for (int i = 0; i < rows.size(); i++)
                page.place(layout, rows.get(i), "row" + i, 0, width, i == 1 ? 75 : 24, 4);
            var left = layout.bounds(rows.get(0));
            var right = layout.bounds(rows.get(2));
            if (width > 400) {
                assertEquals(left.top(), right.top());
                assertTrue(right.x() >= left.x() + left.width() + 10);
            } else assertTrue(right.top() > layout.bounds(rows.get(1)).top() + 75);
            assertTrue(layout.bounds(rows.get(4)).top() >= layout.bounds(rows.get(1)).top() + 75 + 10);
            assertTrue(layout.bounds(rows.get(8)).top() >= layout.bounds(rows.get(7)).top() + 24 + 10);
            assertEquals(width - 16, layout.bounds(rows.get(8)).width());
        }
    }

    @Test void adjacentUngroupedRowsUseTheNormalControlGap() {
        var one = new BooleanSetting("One", () -> false, value -> {});
        var two = new BooleanSetting("Two", () -> false, value -> {});
        var page = new InspectorPage(new FeatureMetadata("simple", "Simple", "",
                () -> true, value -> {}, List.of(one, two)));
        var layout = new ScreenLayout();
        layout.begin(null);
        page.begin(0, 10);
        page.place(layout, one, "one", 0, 330, 24, 4);
        page.place(layout, two, "two", 0, 330, 24, 4);
        assertEquals(28, layout.bounds(two).top() - layout.bounds(one).top());
    }

    @Test void pinnedListBodyClearsThePrecedingStandaloneCard() {
        var defaults = SliderSetting.ofInt("Default Scale", () -> 1, value -> {}, 1, 5);
        var list = new BooleanSetting("Results", () -> false, value -> {}) {
            @Override public int fixedHeaderHeight() { return 32; }
        };
        var page = new InspectorPage(new FeatureMetadata("item_scale", "Item Scale", "",
                () -> true, value -> {}, List.of(defaults, list)));
        for (int gap : new int[]{6, 10}) {
            var layout = new ScreenLayout();
            layout.begin(null);
            page.begin(0, gap);
            page.place(layout, defaults, "scale", 0, 330, 24, 4);
            page.place(layout, list, "items", 0, 330, 42, 4);
            var first = layout.bounds(defaults);
            assertEquals(gap, layout.bounds(list).top() - (first.top() + first.height() + 5));
        }
    }

    @Test void frameLeavesRoomForNavigationAndKeepsTheDetailInsideTheWindow() {
        assertFalse(SplitLayout.fits(499, 900));
        assertFalse(SplitLayout.fits(1500, 315));
        for (int width : new int[]{500, 617, 720, 1920}) {
            for (int height : new int[]{316, 431, 1080}) {
                assertTrue(SplitLayout.fits(width, height));
                var menu = SplitLayout.resolve(width, height);
                var frame = menu.frame();
                assertTrue(frame.x() >= 12 && frame.y() >= 12);
                assertEquals(width / 2, frame.x() + frame.width() / 2);
                assertEquals(height / 2, frame.y() + frame.height() / 2);
                assertEquals(frame.x() + menu.sidebar(), menu.detail().x());
                assertEquals(frame.width(), menu.sidebar() + menu.detail().width());
                assertTrue(menu.detail().width() >= 330);
                assertTrue(menu.previewHeight() >= 62);
                assertTrue(menu.previewHeight() <= frame.height() / 3);
            }
        }
    }

    @Test void widerNavigationPreservesTheTwoColumnBreakpoint() {
        assertEquals(146, SplitLayout.resolve(500, 316).sidebar());
        assertEquals(212, SplitLayout.resolve(960, 540).sidebar());
        for (int width = 500; width <= 720; width++) {
            var layout = SplitLayout.resolve(width, 456);
            int content = layout.detail().width() - 12 - 14;
            assertEquals(width >= 656, SplitLayout.columnWidth(content) - 16 >= 200);
        }
    }

    @Test void sidebarFitsWholeRowsDownToTheSameInsetAsTheDetailPane() {
        for (int height = 316; height <= 456; height++) {
            var layout = SplitLayout.resolve(566, height);
            int top = layout.frame().y() + 96;
            int span = layout.sidebarHeight(top);
            int count = SplitLayout.sidebarRows(span, 0);
            if (height == 456) assertEquals(11, count);
            // An expanded heading can move to the next page with its first child.
            for (int slots : new int[]{count, count - 1}) {
                int edge = 0;
                for (int i = 1; i <= slots; i++) {
                    int next = SplitLayout.rowEdge(i, slots, span);
                    assertTrue(next - edge >= 26 && next - edge <= (slots == count ? 31 : 37));
                    edge = next;
                }
                assertEquals(layout.frame().y() + layout.frame().height() - SplitLayout.FOOTER, top + edge);
            }
        }
    }

    @Test void pagingUsesOnlyTheGutterAndEachPanesOwnCenter() {
        var layout = SplitLayout.resolve(566, 346);
        int left = layout.frame().x() + layout.sidebar() / 2;
        int right = layout.detail().x() + layout.detail().width() / 2;
        int bottom = layout.frame().y() + layout.frame().height() - SplitLayout.FOOTER;
        for (int center : new int[]{left, right}) {
            assertTrue(SplitMenu.overPageArrow(center, bottom, center, bottom + 5));
            assertFalse(SplitMenu.overPageArrow(center, bottom, center, bottom - 1));
            assertFalse(SplitMenu.overPageArrow(center, bottom, center, bottom + SplitLayout.FOOTER));
            assertFalse(SplitMenu.overPageArrow(center, bottom, center + 17, bottom + 5));
        }
        assertFalse(SplitMenu.overPageArrow(right, bottom, left, bottom + 5));
    }

    @Test void readoutAndTrackKeepTheirOwnHitRegionsAtBothColumnWidths() {
        for (int width : new int[]{205, 236, 320, 460}) {
            var row = SettingRowLayout.measure(SettingRowLayout.Kind.SLIDER, "Background Opacity",
                    width, 11, s -> s.length() * 6);
            var result = row.trailingSliderValue();
            assertEquals(row.label(), result.label());
            assertEquals(row.control().width(), result.control().width());
            assertTrue(result.control().x() > result.label().x() + result.label().width());
            assertTrue(result.control().x() + result.control().width() + SettingRowLayout.KNOB_RESERVE < result.value().x());
            assertEquals(width - 8, result.value().x() + result.value().width());
        }
    }

    @Test void colorAndHexHaveOneHitTargetWithoutTakingLabelSpace() {
        for (int width : new int[]{200, 238, 320, 460}) {
            var original = SettingRowLayout.measure(SettingRowLayout.Kind.COLOR, "Background Color",
                    width, 11, label -> label.length() * 6);
            var field = original.colorField();
            assertEquals(original.label(), field.label());
            assertEquals(width - 8, field.control().x() + field.control().width());
            assertTrue(field.control().x() >= field.label().x() + field.label().width());
            assertTrue(field.controlHit().contains(field.control().x() + 3, field.height() / 2));
            assertTrue(field.controlHit().contains(width - 16, field.height() / 2));
            assertFalse(field.controlHit().contains(width - 7, field.height() / 2));
        }
    }

    @Test void pairedSliderKeepsTheResetArrowOnTheLabelLine() {
        for (int width : new int[]{200, 205, 220, 238}) {
            int track = SettingRowLayout.inspectorTrackWidth(width, SettingRowLayout.TRACK_W);
            var row = SettingRowLayout.measure(SettingRowLayout.Kind.SLIDER, "Thickness", width, 11,
                    text -> text.length() * 6, track).trailingSliderValue()
                    .withResetRoom("Thickness", 11, text -> text.length() * 6);
            assertEquals(List.of("Thickness"), row.lines());
            assertTrue(row.control().width() >= 36);
        }
    }

    @Test void peerControlsShareARowCenterAndWideSlidersLeaveSpaceForCaptions() {
        for (int width : new int[]{200, 238, 302, 482}) {
            for (var kind : List.of(SettingRowLayout.Kind.COLOR, SettingRowLayout.Kind.BOOLEAN,
                    SettingRowLayout.Kind.SLIDER)) {
                var row = SettingRowLayout.measure(kind, "Color", width, 10, text -> text.length() * 6,
                        SettingRowLayout.inspectorTrackWidth(width, SettingRowLayout.TRACK_W), 24);
                assertEquals(24, row.height());
                assertEquals(12, row.control().y() + row.control().height() / 2);
            }
            int track = SettingRowLayout.inspectorTrackWidth(width, 260);
            if (width == 482) assertEquals(260, track);
            var slider = SettingRowLayout.measure(SettingRowLayout.Kind.SLIDER, "Smoothness", width, 10,
                    text -> text.length() * 5, track, 36).trailingSliderValue();
            assertEquals(36, slider.value().height());
            assertEquals(18, slider.control().y() + slider.control().height() / 2);
            assertTrue(slider.label().width() >= 76);
        }
    }

    @Test void shapeLabelsSharePaddingAndTheLastChoiceUsesTheWholeTrack() {
        int[] labels = {0, 31, 50, 83, 121, 164};
        for (int width = 172; width <= 480; width++) {
            int[] edges = labels.clone();
            int spare = SplitLayout.shapeEdges(edges, width, 2);
            assertEquals(width, edges[5]);
            for (int i = 1; i < edges.length; i++) {
                int segment = edges[i] - edges[i - 1] - (i == 5 ? 0 : 2);
                int padding = segment - (labels[i] - labels[i - 1]);
                assertTrue(padding == spare || padding == spare + 1);
            }
        }
        int[] narrow = labels.clone();
        assertEquals(0, SplitLayout.shapeEdges(narrow, 150, 2));
        assertArrayEquals(new int[]{0, 30, 60, 90, 120, 150}, narrow);
    }

    @Test void conditionalEditorHeaderStaysReachableWhenFoldedAndHidesWithTheEditor() {
        var enabled = new java.util.concurrent.atomic.AtomicBoolean(true);
        var editor = new BooleanSetting("Custom Canvas", () -> false, ignored -> {}).visibleWhen(enabled::get);
        var title = new SectionHeaderSetting(editor);
        SectionHeaderSetting.bind(List.of(new SectionHeaderSetting("A"), new SectionHeaderSetting("B"),
                title, editor), "inspector-editor-test");
        assertTrue(title.isVisible());
        assertFalse(editor.isVisible());
        enabled.set(false);
        assertFalse(title.isVisible());
        title.expandByDefault();
        assertFalse(editor.isVisible());
        enabled.set(true);
        assertTrue(title.isVisible() && editor.isVisible());
    }

    @Test void centeredSightClearsTheSceneSwitcherAtEveryHeight() {
        for (int h = 62; h <= 136; h++) {
            int height = InspectorPreview.sightHeight(h);
            assertTrue(height >= 92);
            int radius = (InspectorPreview.sightExtent(height) + 1) / 2;
            assertTrue(height / 2 + radius <= height - 27 - 8);
        }
    }

    @Test void normalZoomFrameStaysClearOfTheControlsAcrossZoomLevels() {
        var preview = new InspectorPreview(InspectorPreview.Mode.ZOOM);
        for (int h = 62; h <= 136; h++) {
            preview.resize(h);
            int height = preview.height();
            assertTrue(height >= Math.max(110, h) && height <= 156);
            for (double zoom = 1.5; zoom <= 25; zoom += .5) {
                int field = (int) Math.round(height / zoom);
                int top = InspectorPreview.zoomTop(height, field);
                assertTrue(top >= 4);
                assertTrue(top + field <= height - 32);
                assertEquals(Math.min((height - field) / 2, height - 32 - field), top);
            }
        }
    }

    @Test void zoomKeepsItsOriginalSlidersTogetherAndStacksInstructionsWhenNarrow() {
        var level = SliderSetting.of("Zoom Level", () -> 4, value -> {}, 1.5, 25, .5);
        var smoothness = SliderSetting.of("Smoothness", () -> .2, value -> {}, 0, 2, .1);
        var page = new InspectorPage(new FeatureMetadata("zoom", "Zoom", "",
                () -> true, value -> {}, List.of(level, smoothness)));
        SectionHeaderSetting.bind(page.meta.settings, "inspector-zoom-test");
        page.expandColumns();
        var guide = page.meta.settings.getLast();
        assertSame(level.section(), smoothness.section());
        assertNotSame(level.section(), guide.section());
        assertTrue(level.isVisible() && guide.isVisible());
        page.resize(476, 136);
        assertFalse(page.fullWidthSliders());
        assertEquals(SplitLayout.columnWidth(476), page.width(level, 476));
        assertEquals(page.width(level, 476), page.width(guide, 476));
        page.resize(330, 92);
        assertTrue(page.fullWidthSliders());
        assertEquals(330, page.width(level, 330));
        assertEquals(330, page.width(guide, 330));
    }

    @Test void previewsHaveStableKeyboardChoices() {
        for (var mode : InspectorPreview.Mode.values()) {
            var preview = new InspectorPreview(mode);
            var choices = preview.interactionControls();
            assertEquals(mode == InspectorPreview.Mode.ZOOM ? 2 : 3, choices.size());
            assertSame(choices, preview.interactionControls());
        }
    }

    @Test void crosshairPageEditsOneCrosshairAtATimeAndSearchOpensTheRightOne() {
        var normalStyle = new BooleanSetting("Style", () -> false, value -> {});
        var normalSize = SliderSetting.ofInt("Size", () -> 2, value -> {}, 1, 20);
        var toggle = new BooleanSetting("Reach Indicator", () -> true, value -> {});
        var reachSize = SliderSetting.ofInt("Size", () -> 2, value -> {}, 1, 20);
        var gapVisible = new java.util.concurrent.atomic.AtomicBoolean(true);
        var reachPair = new com.aurora.client.screen.setting.PairSetting(
                SliderSetting.ofInt("Thickness", () -> 1, value -> {}, 1, 6).visibleWhen(gapVisible::get),
                SliderSetting.ofInt("Gap", () -> 1, value -> {}, 0, 6).visibleWhen(gapVisible::get));
        var blend = new BooleanSetting("Vanilla Blending", () -> false, value -> {});
        var feature = new FeatureMetadata("crosshair", "Crosshair", "", () -> true, value -> {}, List.of(
                new SectionHeaderSetting("Normal crosshair"), normalStyle, normalSize,
                new SectionHeaderSetting("Reach Indicator"), toggle, reachSize, reachPair,
                new SectionHeaderSetting("Both crosshairs"), blend));
        // A rebuilt page takes over the same rows without keeping the old page's choice.
        new InspectorPage(feature).prepareReveal(reachSize);
        var page = new InspectorPage(feature);
        SectionHeaderSetting.bind(page.meta.settings, "inspector-crosshair-test");
        page.expandColumns();

        assertTrue(normalStyle.isVisible() && normalSize.isVisible() && blend.isVisible());
        assertFalse(toggle.isVisible() || reachSize.isVisible() || reachPair.isVisible());
        page.prepareReveal(blend);
        assertTrue(normalSize.isVisible(), "a shared setting keeps the chosen crosshair");

        page.prepareReveal(reachSize);
        assertTrue(toggle.isVisible() && reachSize.isVisible() && reachPair.isVisible() && blend.isVisible());
        assertFalse(normalStyle.isVisible() || normalSize.isVisible());
        gapVisible.set(false);
        assertFalse(reachPair.isVisible(), "a row's own condition still applies");
        assertEquals(List.of("Reach Indicator", "Both crosshairs"), page.meta.settings.stream()
                .filter(row -> row instanceof SectionHeaderSetting && row.isVisible()).map(row -> row.label).toList());

        page.resetTransientState();
        assertTrue(normalSize.isVisible() && !reachSize.isVisible());
    }

    @Test void columnsReuseSettingsAndTheNextGroupClearsBothColumns() {
        var size = SliderSetting.ofInt("Size", () -> 2, value -> {}, 1, 20);
        var blend = new BooleanSetting("Vanilla Blending", () -> false, value -> {});
        var following = new SectionHeaderSetting("Normal pattern");
        var page = new InspectorPage(new FeatureMetadata("crosshair", "Crosshair", "",
                () -> true, value -> {}, List.of(new SectionHeaderSetting("Normal crosshair"), size,
                new SectionHeaderSetting("Both crosshairs"), blend)));
        SectionHeaderSetting.bind(page.meta.settings, "inspector-test");
        page.expandColumns();
        assertTrue(size.isVisible() && blend.isVisible());
        var layout = new ScreenLayout();
        for (int width : new int[]{442, 441, 460, 330, 461}) {
            layout.begin(null);
            page.resize(width, 72);
            page.begin(0, SplitLayout.GAP);
            int i = 0;
            for (var row : page.meta.settings) {
                page.place(layout, row, "test/" + i++, 0, width, row == size ? 56 : 22, 4);
            }
            page.place(layout, following, "test/following", 0, width, 22, 4);
            var preview = layout.bounds(page.meta.settings.getFirst());
            assertEquals(0, preview.x());
            assertEquals(width, preview.width());
            var left = layout.bounds(size);
            var right = layout.bounds(blend);
            assertEquals(left.x() + 4, width - (right.x() + right.width()));
            if (width >= 442) {
                assertEquals(left.top(), right.top());
                assertTrue(left.x() + left.width() < right.x());
            } else {
                assertEquals(left.x(), right.x());
                assertTrue(right.top() > left.top() + left.height());
            }
            assertTrue(layout.bounds(following).top() > Math.max(left.top() + left.height(), right.top() + right.height()));
        }
    }
}
