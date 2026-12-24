package com.aurora.client.config;

import com.aurora.client.ui.util.SettingRowLayout;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class InspectorPreferencesTest {
    @Test void releaseThemeUsesTheNewPairWithoutChangingOpacityOrBlur() {
        var theme = new AuroraConfig().themeOrDefault();
        assertEquals(0xFF283540, theme.background);
        assertEquals(0xFFB5E3BE, theme.accent);
        assertEquals(.82, theme.backgroundOpacity);
        assertEquals(10, theme.blurRadius);
    }

    @Test void collectionEditsCompareValuesAgainstTheShippedOverrides() {
        var cfg = new AuroraConfig();
        var items = new FeaturePreferences("item_scale", List.of("itemScale"));
        var particles = new FeaturePreferences("particles", List.of("particle"));
        var keys = new FeaturePreferences("keystrokes", List.of("keystrokes"));
        var effects = new FeaturePreferences("alerts", List.of("effectExpiry"));
        assertFalse(items.modified(cfg));
        assertFalse(particles.modified(cfg));
        var saved = items.snapshot(cfg);
        var apple = cfg.itemScales.get("minecraft:golden_apple");
        float old = apple.pitch;
        apple.pitch = 47;
        assertTrue(items.modified(cfg));
        assertFalse(Arrays.equals(saved, items.snapshot(cfg)));
        apple.pitch = old;
        assertFalse(items.modified(cfg));
        cfg.particleScale.put("minecraft:flame", 1f);
        assertFalse(particles.modified(cfg));
        cfg.particleScale.put("minecraft:flame", 2f);
        assertTrue(particles.modified(cfg));
        cfg.particleScale.remove("minecraft:flame");
        assertFalse(particles.modified(cfg));
        cfg.keystrokesExtraKeys.add(7);
        cfg.effectExpiryIncludedEffects.add("minecraft:speed");
        assertTrue(keys.modified(cfg));
        assertTrue(effects.modified(cfg));
    }

    @Test void narrowRowMovesControlBelowWholeWordsAndKeepsValueHitTestInSync() {
        var label = "Background opacity";
        var row = SettingRowLayout.measure(SettingRowLayout.Kind.SLIDER, label, 184, 11,
                s -> s.length() * 7, 80, 24).trailingSliderValue()
                .stackIfClipped(label, 184, 11, 0, true, s -> s.length() * 7);
        assertEquals(label, String.join(" ", row.lines()));
        assertFalse(row.inline());
        assertTrue(row.control().y() >= row.label().height());
        assertTrue(row.value().y() >= row.label().height());
        assertTrue(row.value().y() + row.value().height() <= row.height());
    }
}
