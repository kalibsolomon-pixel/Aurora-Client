package com.aurora.client.screen;

import com.aurora.client.SourceTree;
import com.aurora.client.ui.component.TooltipPresenter;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Enforces the 2026-12-06 tooltip, description and shortcut contracts (Q8, Q9, Q17, Q33–Q35).
 */
class SettingDescriptionsAndTooltipsTest {

    private static final Pattern SETTING_START = Pattern.compile(
            "(?:new\\s+(?:BooleanSetting|SliderSetting|EnumSetting|ColorSetting|KeybindSetting|TextSetting"
                    + "|SegmentedSetting|ButtonSetting|ToggleGroupSetting|AccentSetting|ThemeOpacitySetting"
                    + "|ThemeSliderSetting|KeyListSetting)\\s*(?:<[^>]*>)?\\s*\\("
                    + "|(?:SliderSetting|EnumSetting|SegmentedSetting|ButtonSetting|BooleanSetting|ColorSetting)\\.\\w+\\s*\\("
                    + "|hitregToggle\\s*\\()");

    @Test
    void everyLabeledSettingHasADescription() {
        List<String> missing = new ArrayList<>();
        for (String path : List.of("screen/FeatureRegistry.java", "screen/SettingsPages.java")) {
            String src = stripLineComments(SourceTree.read(path));
            Matcher m = SETTING_START.matcher(src);
            while (m.find()) {
                int start = m.start();
                String prefix = src.substring(Math.max(0, start - 40), start).trim();
                if (prefix.endsWith("BooleanSetting")) continue; // helper method declaration
                if (src.startsWith("new BooleanSetting(label", start)) continue; // hitregToggle helper body

                int end = findChainedCallEnd(src, m.end() - 1);
                String expr = src.substring(start, end);
                if (!expr.contains(".description(") && !expr.contains(".valueDescriptions(")) {
                    int line = 1 + (int) src.substring(0, start).chars().filter(c -> c == '\n').count();
                    String firstLine = expr.split("\n", 2)[0].trim();
                    missing.add(path + ":" + line + " -> " + firstLine);
                }
            }
        }
        assertTrue(missing.isEmpty(),
                "Every labeled setting must define .description(...) or .valueDescriptions(...), missing:\n"
                        + String.join("\n", missing));
    }

    @Test
    void tooltipDwellIs500MsAndSupportsKeyboardFocus() {
        assertEquals(500L, TooltipPresenter.DWELL_MS, "Tooltip dwell must be 500 ms (Q33)");
        String presenter = SourceTree.read("ui/component/TooltipPresenter.java");
        assertTrue(presenter.contains("offerFocused("), "TooltipPresenter must accept keyboard-focus tooltip offers (Q35)");
        assertTrue(presenter.contains("getLastInputType().isKeyboard()"),
                "Keyboard-focus tooltips must activate only for keyboard navigation");
    }

    @Test
    void ctrlFSearchAndBindCurrentServerShortcutsExist() {
        String aurora = SourceTree.read("screen/SplitMenu.java");
        assertTrue(aurora.contains("InputConstants.KEY_F") && aurora.contains("hasControlDownWithQuirk()"),
                "Sidebar must handle Ctrl+F search shortcut (Q8)");
        String header = SourceTree.read("screen/setting/SectionHeaderSetting.java");
        assertTrue(SourceTree.read("screen/InspectorPage.java").contains(".description(entry.pageSummary)"));
        assertTrue(header.contains("TooltipPresenter.offer(this, currentDescription()"),
                "Settings group hints must appear as heading tooltips (Q34c)");
        assertTrue(header.contains("TooltipPresenter.offerFocused(this, currentDescription()"),
                "Settings group hints must also appear on keyboard focus (Q35)");

        String profileOpts = SourceTree.read("screen/ProfileOptionsScreen.java");
        assertTrue(profileOpts.contains("Component.literal(\"Bind current server\")"),
                "ProfileOptionsScreen must show a 'Bind current server' button while connected (Q9)");
    }

    @Test
    void detailHeaderIsSingleLineWithHoverTooltipAndIconButtonsCarryTooltips() {
        String detail = SourceTree.read("screen/FeatureDetailScreen.java");
        assertTrue(detail.contains("fullHeaderDescription"),
                "FeatureDetailScreen must keep full description for hover tooltip (Q34a)");
        assertTrue(detail.contains("TooltipPresenter.offer(meta, fullHeaderDescription"),
                "FeatureDetailScreen must offer full description when hovering the 1-line header (Q34a)");

        for (String path : List.of(
                "ui/component/IconButton.java",
                "ui/component/IconAction.java",
                "screen/setting/FeatureSetting.java",
                "screen/ProfileManagerScreen.java",
                "screen/ResourcePackManagerScreen.java")) {
            String src = SourceTree.read(path);
            assertTrue(src.contains("TooltipPresenter.offerFocused("),
                    path + " must offer keyboard-focus tooltips (Q35)");
        }
        String packMgr = SourceTree.read("screen/ResourcePackManagerScreen.java");
        assertTrue(packMgr.contains("\"Move up\"") && packMgr.contains("\"Move down\"")
                && packMgr.contains("\"Remove pack\""),
                "ResourcePackManagerScreen mini icon buttons must carry tooltips (Q34b)");
    }

    private static String stripLineComments(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean inStr = false, esc = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                out.append(c);
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inStr = false;
            } else if (c == '"') {
                inStr = true;
                out.append(c);
            } else if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '/') {
                while (i < s.length() && s.charAt(i) != '\n') i++;
                if (i < s.length()) out.append('\n');
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static int findChainedCallEnd(String src, int openParen) {
        int i = openParen;
        int depth = 0;
        boolean inStr = false, esc = false;
        while (i < src.length()) {
            char c = src.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inStr = false;
            } else if (c == '"') {
                inStr = true;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    int j = i + 1;
                    while (j < src.length()) {
                        while (j < src.length() && Character.isWhitespace(src.charAt(j))) j++;
                        if (j < src.length() && src.charAt(j) == '.') {
                            j++;
                            while (j < src.length() && (Character.isLetterOrDigit(src.charAt(j)) || src.charAt(j) == '_')) j++;
                            if (j < src.length() && src.charAt(j) == '(') {
                                int d2 = 0;
                                boolean s2 = false, e2 = false;
                                while (j < src.length()) {
                                    char ch = src.charAt(j);
                                    if (s2) {
                                        if (e2) e2 = false;
                                        else if (ch == '\\') e2 = true;
                                        else if (ch == '"') s2 = false;
                                    } else if (ch == '"') {
                                        s2 = true;
                                    } else if (ch == '(') {
                                        d2++;
                                    } else if (ch == ')') {
                                        d2--;
                                        if (d2 == 0) { j++; break; }
                                    }
                                    j++;
                                }
                            } else {
                                break;
                            }
                        } else {
                            break;
                        }
                    }
                    return j;
                }
            }
            i++;
        }
        return src.length();
    }
}
