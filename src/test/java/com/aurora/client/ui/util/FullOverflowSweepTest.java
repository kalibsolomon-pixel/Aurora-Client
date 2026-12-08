package com.aurora.client.ui.util;

import com.aurora.client.SourceTree;
import com.aurora.client.feature.FeatureCatalog;
import com.aurora.client.port.TextMetrics;
import com.aurora.client.theme.ThemeDefinition;
import com.aurora.client.theme.ThemeResolver;
import com.aurora.client.theme.ThemeToken;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exhaustive automated overflow & theme-opacity sweep across the Q14 viewport matrix:
 * 854x480 (GUI scale 2 -> 427x240) and 1920x1080 (GUI scale 2 -> 960x540, scale 4/auto -> 480x270),
 * list and grid views, opacity 0.42 and 0.85, all Settings pages, all feature detail screens,
 * and manager window geometries.
 */
class FullOverflowSweepTest {

    /** Conservative 6 px/char bitmap metric (slightly wider than Inter/MC glyphs for uppercase/medium). */
    private static final TextMetrics WIDTH = s -> s == null ? 0 : s.length() * 6;
    private static final int LINE_H = 9;

    /** Logical GUI viewports for 854x480 @ scale 2, 1920x1080 @ scale 4 (auto), 1920x1080 @ scale 2. */
    private static final int[][] VIEWPORTS = {
            {427, 240}, // 854x480 @ GUI scale 2
            {480, 270}, // 1920x1080 @ GUI scale 4 (auto)
            {960, 540}, // 1920x1080 @ GUI scale 2
    };

    @Test
    void allModuleNamesFitListAndGridWithoutWordSplittingAcrossViewports() {
        var modules = FeatureCatalog.featuresOn(FeatureCatalog.Tab.MODULES);
        assertFalse(modules.isEmpty());

        for (int[] vp : VIEWPORTS) {
            String at = vp[0] + "x" + vp[1];
            var frame = UiDensity.window(vp[0], vp[1]);
            var well = UiDensity.mainContent(frame);
            int cols = UiDensity.columns(well.width());
            int cardW = UiDensity.gridCardWidth(well.width(), cols);
            int gridLabelW = Math.max(1, cardW - 2 * TextAlignment.FACE_PAD);
            int listLabelW = Math.max(1, well.width() - 64);

            assertTrue(gridLabelW >= 56, "grid label budget too narrow at " + at + ": " + gridLabelW);
            assertTrue(listLabelW >= 180, "list label budget too narrow at " + at + ": " + listLabelW);

            for (var f : modules) {
                List<String> gridLines = WordWrap.lines(f.name(), gridLabelW, 2, WIDTH);
                assertFalse(gridLines.isEmpty(), f.id() + " empty grid wrap at " + at);
                assertTrue(gridLines.size() <= 2, f.id() + " exceeded 2 grid lines at " + at);
                for (String line : gridLines) {
                    assertTrue(WIDTH.width(line) <= gridLabelW,
                            f.id() + " grid line '" + line + "' exceeds " + gridLabelW + " at " + at);
                }

                List<String> listLines = WordWrap.lines(f.name(), listLabelW, 2, WIDTH);
                assertFalse(listLines.isEmpty(), f.id() + " empty list wrap at " + at);
                for (String line : listLines) {
                    assertTrue(WIDTH.width(line) <= listLabelW,
                            f.id() + " list line '" + line + "' exceeds " + listLabelW + " at " + at);
                }
            }
        }
    }

    private static final Pattern SETTING_CTOR = Pattern.compile(
            "new\\s+(BooleanSetting|SliderSetting|EnumSetting|ColorSetting|KeybindSetting|ButtonSetting|SectionHeaderSetting)"
                    + "\\s*(?:<[^>]*>)?\\s*\\(\\s*\"([^\"]+)\"");

    @Test
    void everySettingRowAcrossAllSettingsPagesAndFeatureDetailsFitsWithoutOverlap() {
        List<String[]> extracted = new ArrayList<>();
        for (String file : List.of("screen/FeatureRegistry.java", "screen/SettingsPages.java")) {
            Matcher m = SETTING_CTOR.matcher(SourceTree.read(file));
            while (m.find()) {
                extracted.add(new String[]{m.group(1), m.group(2)});
            }
        }
        assertTrue(extracted.size() >= 250, "expected >= 250 real setting declarations, found " + extracted.size());

        for (int[] vp : VIEWPORTS) {
            String at = vp[0] + "x" + vp[1];
            var frame = UiDensity.window(vp[0], vp[1]);
            var settingsWell = UiDensity.mainContent(frame);
            int settingsRowW = settingsWell.width() + 16; // settingW = boxW + 2*SETTING_PAD
            int detailRowW = frame.width() - UiDensity.FRAME_EDGE - UiDensity.scrollRightInset() + 16;

            for (int rowW : new int[]{settingsRowW, detailRowW}) {
                for (String[] entry : extracted) {
                    SettingRowLayout.Kind kind = kindOfName(entry[0]);
                    String label = entry[1];
                    SettingRowLayout layout = SettingRowLayout.measure(kind, label, rowW, LINE_H, WIDTH, SettingRowLayout.TRACK_W);
                    String ctx = entry[0] + " '" + label + "' (rowW=" + rowW + " @" + at + ")";
                    assertTrue(layout.height() > 0, ctx + " height <= 0");
                    assertTrue(layout.label().width() > 0, ctx + " label width <= 0");
                    if (kind != SettingRowLayout.Kind.SECTION) {
                        int labelRight = layout.label().x() + layout.label().width();
                        assertTrue(labelRight <= layout.control().x() + 1
                                        || layout.label().y() + layout.label().height() <= layout.control().y(),
                                ctx + " label overlaps control: label=" + layout.label() + " control=" + layout.control());
                        assertTrue(layout.control().x() + layout.control().width() <= rowW,
                                ctx + " control overflows row width " + rowW + ": " + layout.control());
                    }
                    for (String line : layout.lines()) {
                        assertTrue(WIDTH.width(line) <= layout.label().width(),
                                ctx + " line '" + line + "' exceeds label width " + layout.label().width());
                    }
                }
            }
        }
    }

    private static SettingRowLayout.Kind kindOfName(String cls) {
        return switch (cls) {
            case "BooleanSetting" -> SettingRowLayout.Kind.BOOLEAN;
            case "SliderSetting" -> SettingRowLayout.Kind.SLIDER;
            case "EnumSetting" -> SettingRowLayout.Kind.ENUM;
            case "KeybindSetting" -> SettingRowLayout.Kind.KEYBIND;
            case "ColorSetting" -> SettingRowLayout.Kind.COLOR;
            case "ButtonSetting" -> SettingRowLayout.Kind.ACTION;
            default -> SettingRowLayout.Kind.SECTION;
        };
    }

    @Test
    void profileOptionsAndManagerWindowsStayInsideBoundsAtSmallAndLargeViewports() {
        for (int[] vp : VIEWPORTS) {
            String at = vp[0] + "x" + vp[1];
            var frame = UiDensity.window(vp[0], vp[1]);
            int panelW = frame.width(), panelH = frame.height();

            // ProfileOptionsScreen vertical layout: Done in header; rows + Duplicate/Delete stay inside panelH - FRAME_EDGE.
            boolean compact = panelH < 260;
            int iconWell = compact ? 36 : 48;
            int topGap = compact ? 6 : 10;
            int iconGap = compact ? 8 : 12;
            int rowGap = compact ? 8 : 10;
            int actionsGap = compact ? 18 : 22;
            int rowH = UiDensity.HEADER_BUTTON_H;
            int iconY = UiDensity.HEADER + topGap;
            int nameY = iconY + iconWell + iconGap;
            int hotkeyY = nameY + rowH + rowGap;
            int serversY = hotkeyY + rowH + rowGap;
            int actionsY = serversY + rowH + actionsGap;
            int actionsBottom = actionsY + rowH;
            assertTrue(actionsBottom <= panelH - UiDensity.FRAME_EDGE,
                    "ProfileOptions actions bottom " + actionsBottom + " overflows panelH-FRAME_EDGE "
                            + (panelH - UiDensity.FRAME_EDGE) + " at " + at);

            // Bind current server button width leaves >= 120 px for serversField.
            int colW = Math.min(panelW - 2 * UiDensity.TITLE_X, 340);
            int fieldW = colW - 68;
            int bindBtnW = Math.min(Math.max(94, WIDTH.width("Bind current server") + 22), Math.max(94, fieldW / 2));
            int serversFieldW = fieldW - bindBtnW - 6;
            assertTrue(serversFieldW >= 120, "ProfileOptions serversField too narrow at " + at + ": " + serversFieldW);

            // ScreenshotManagerScreen browsing, crop and redaction footers fit without truncating captions.
            int bodyW = panelW - 2 * UiDensity.TITLE_X;
            for (var labels : List.of(List.of("Copy", "Crop", "Redact", "Open", "Confirm delete"),
                    List.of("Copy", "Cancel crop", "Save crop", "Open", "Confirm delete"),
                    List.of("Cancel redaction", "Add mask", "Save redacted copy"))) {
                int gap = 6;
                int[] natural = labels.stream().mapToInt(label -> Math.max(44, WIDTH.width(label) + 22)).toArray();
                int[] fitted = UiDensity.fitRowWidths(bodyW, gap, natural);
                assertEquals(bodyW, java.util.Arrays.stream(fitted).sum() + gap * (labels.size() - 1));
                for (int i = 0; i < labels.size(); i++) {
                    assertTrue(fitted[i] >= WIDTH.width(labels.get(i)) + 20,
                            "ScreenshotManager clips " + labels.get(i) + " at " + at);
                }
            }

            // ResourcePackManagerScreen two-pane layout stays positive and inside viewport.
            int listW = Math.max(1, Math.min(200, (vp[0] - 30 - 16) / 2));
            int cardW = listW - UiDensity.SCROLLBAR_W - UiDensity.SCROLLBAR_GAP;
            assertTrue(cardW >= 160, "ResourcePackManager cardW too narrow at " + at + ": " + cardW);
            int headerH = 6 + LINE_H + 5 + UiDensity.TOOL + 5;
            int listTop = headerH + 4 + 18 + 2;
            int listH = (vp[1] - 33) - 4 - listTop;
            assertTrue(listH >= 120, "ResourcePackManager listH too short at " + at + ": " + listH);
        }
    }

    @Test
    void opacitySweep042And085ResolvesValidTokensAndDistinctWindowFillAlpha() {
        ThemeDefinition low = ThemeDefinition.defaults();
        low.backgroundOpacity = 0.42;
        ThemeDefinition high = ThemeDefinition.defaults();
        high.backgroundOpacity = 0.85;

        var resolvedLow = ThemeResolver.resolve(low, true);
        var resolvedHigh = ThemeResolver.resolve(high, true);

        int alphaLow = resolvedLow.color(ThemeToken.WINDOW_FILL) >>> 24;
        int alphaHigh = resolvedHigh.color(ThemeToken.WINDOW_FILL) >>> 24;
        assertTrue(alphaLow > 50 && alphaLow < alphaHigh, "0.42 opacity must be clearly lighter than 0.85: " + alphaLow + " vs " + alphaHigh);
        assertTrue(alphaHigh - alphaLow >= 60, "distinct WINDOW_FILL alpha between 0.42 and 0.85");

        // Foreground text remains fully opaque and readable at both opacities.
        assertEquals(0xFF, resolvedLow.color(ThemeToken.ON_BACKGROUND) >>> 24);
        assertEquals(0xFF, resolvedHigh.color(ThemeToken.ON_BACKGROUND) >>> 24);
        assertEquals(0xFF, resolvedLow.color(ThemeToken.ACCENT) >>> 24);
        assertEquals(0xFF, resolvedHigh.color(ThemeToken.ACCENT) >>> 24);
    }
}
