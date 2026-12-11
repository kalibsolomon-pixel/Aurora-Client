package com.aurora.client.screen.setting;

import com.aurora.client.SourceTree;
import com.aurora.client.theme.ThemeDefinition;
import com.mojang.blaze3d.platform.InputConstants;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies slider interval snapping, non-multiple minimum reachability,
 * theme slider step counts, and the source-level guard against overly fine
 * production sliders.
 */
class SliderIntervalsTest {

    @Test
    void decimalStepsSnapWithoutFloatingPointDrift() {
        AtomicReference<Double> v = new AtomicReference<>(0.1);
        SliderSetting row = SliderSetting.of("Beam Width", v::get, v::set, 0.1, 1.0, 0.1);
        assertEquals(9, row.steps());
        assertEquals(0.1, row.step(), 1e-12);

        row.slider.setValue(0.3);
        assertEquals(0, Double.compare(0.3, v.get()), "0.3 must snap to exact IEEE 754 0.3, got " + v.get());
        row.slider.setValue(0.7);
        assertEquals(0, Double.compare(0.7, v.get()), "0.7 must snap to exact IEEE 754 0.7, got " + v.get());

        AtomicReference<Double> pct = new AtomicReference<>(0.0);
        SliderSetting pctRow = SliderSetting.of("Opacity", pct::get, pct::set, 0.0, 1.0, 0.05).percent();
        assertEquals(20, pctRow.steps());
        pctRow.slider.setValue(0.15);
        assertEquals(0, Double.compare(0.15, pct.get()), "0.15 must snap to exact 0.15, got " + pct.get());
        pctRow.slider.setValue(0.35);
        assertEquals(0, Double.compare(0.35, pct.get()), "0.35 must snap to exact 0.35, got " + pct.get());
    }

    @Test
    void intAndDoubleSlidersWithOffsetMinRemainReachableByKeysAndDrag() {
        AtomicInteger pct = new AtomicInteger(1);
        SliderSetting threshold = SliderSetting.ofInt("Threshold (%)", pct::get, pct::set, 1, 100, 5);
        assertEquals(20, threshold.steps());
        assertTrue(threshold.slider.onKeyPress(InputConstants.KEY_RIGHT, 0));
        assertEquals(5, pct.get(), "stepping right from min=1 lands on first multiple of 5");
        assertTrue(threshold.slider.onKeyPress(InputConstants.KEY_LEFT, 0));
        assertEquals(1, pct.get(), "stepping left from 5 clamps back to min=1");

        AtomicReference<Double> look = new AtomicReference<>(0.1);
        SliderSetting lookRow = SliderSetting.of("Look Length", look::get, look::set, 0.1, 20.0, 0.5);
        assertEquals(40, lookRow.steps());
        assertTrue(lookRow.slider.onKeyPress(InputConstants.KEY_RIGHT, 0));
        assertEquals(0.5, look.get(), 1e-12);
        assertTrue(lookRow.slider.onKeyPress(InputConstants.KEY_LEFT, 0));
        assertEquals(0.1, look.get(), 1e-12);
    }

    @Test
    void themeSlidersReportRealStepCountsAndSnapInProperIntervals() {
        assertEquals(10, ThemeDefinition.MAX_BLUR_RADIUS);
        assertEquals(10, ThemeDefinition.DEFAULT_BLUR_RADIUS);

        AtomicReference<Double> opacity = new AtomicReference<>(0.5);
        ThemeOpacitySetting opacityRow = new ThemeOpacitySetting("Background Opacity", opacity::get, opacity::set);
        assertEquals(20, opacityRow.steps());
        assertEquals(0.05, opacityRow.step(), 1e-12);
        assertTrue(opacityRow.onKeyPress(InputConstants.KEY_RIGHT, 0));
        assertEquals(0, Double.compare(0.55, opacity.get()), "opacity increments by 5%");

        AtomicReference<Double> blur = new AtomicReference<>(5.0);
        ThemeSliderSetting blurRow = new ThemeSliderSetting("Blur Radius", blur::get, blur::set,
                ThemeDefinition.MIN_BLUR_RADIUS, ThemeDefinition.MAX_BLUR_RADIUS, 1, true);
        assertEquals(10, blurRow.steps());
        assertEquals(1.0, blurRow.step(), 1e-12);
    }

    @Test
    void productionDoubleSlidersDeclareExplicitSteps() {
        // Every SliderSetting.of(...) in production screens must pass an explicit 6th step argument
        // rather than falling back to the legacy 0.01 micro-step.
        Pattern call = Pattern.compile("SliderSetting\\.of\\(");
        List<String> offending = new ArrayList<>();
        for (String path : List.of(
                "screen/FeatureRegistry.java",
                "screen/SettingsPages.java",
                "screen/setting/ItemScaleSetting.java",
                "screen/setting/ParticleRowSetting.java",
                "screen/setting/SoundVolumeSetting.java")) {
            String src = SourceTree.read(path);
            Matcher m = call.matcher(src);
            while (m.find()) {
                int args = countTopLevelArgs(src, m.end() - 1);
                if (args < 6) {
                    long line = src.substring(0, m.start()).lines().count();
                    offending.add(path + ":" + line + " (" + args + " args)");
                }
            }
        }
        assertTrue(offending.isEmpty(),
                "Every production SliderSetting.of(...) must pass an explicit step interval: " + offending);
    }

    private static int countTopLevelArgs(String src, int openParen) {
        int depth = 0, commas = 0;
        boolean inStr = false, esc = false, hasContent = false;
        for (int i = openParen; i < src.length(); i++) {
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
                if (depth == 0) return hasContent ? commas + 1 : 0;
            } else if (c == ',' && depth == 1) {
                commas++;
            } else if (depth == 1 && !Character.isWhitespace(c)) {
                hasContent = true;
            }
        }
        throw new AssertionError("Unclosed SliderSetting.of(");
    }
}
