package com.aurora.client.config;

import com.aurora.client.feature.FeatureCatalog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PackTweaksSettingsTest {
    @Test void enablingTheCardLeavesVisibilityOverridesOptIn() throws Exception {
        var cfg = AuroraConfig.defaults();
        assertFalse(PackTweaksSettings.isEnabled(cfg));
        PackTweaksSettings.setEnabled(cfg, true);
        assertTrue(PackTweaksSettings.isEnabled(cfg));
        assertTrue(cfg.totemTweaksEnabled && cfg.shieldTweaksEnabled && cfg.shieldStatusEnabled);
        for (String field : FeatureCatalog.require("pack_tweaks").offByDefault()) {
            assertFalse(AuroraConfig.class.getField(field).getBoolean(cfg), field);
        }
    }

    @Test void individualSettingsCountWithoutEnablingUnrelatedEffects() {
        var cfg = AuroraConfig.defaults();
        cfg.underwaterClarityEnabled = true;
        cfg.underwaterFogMultiplier = 13;
        assertTrue(PackTweaksSettings.isEnabled(cfg));
        PackTweaksSettings.setEnabled(cfg, true);
        assertFalse(cfg.totemTweaksEnabled || cfg.shieldTweaksEnabled || cfg.lavaClarityEnabled);
        assertTrue(cfg.underwaterClarityEnabled);
        PackTweaksSettings.setEnabled(cfg, false);
        assertFalse(PackTweaksSettings.isEnabled(cfg));
        assertEquals(13, cfg.underwaterFogMultiplier);
        cfg.customSkyStarBrightness = 2;
        assertTrue(PackTweaksSettings.isEnabled(cfg));
        PackTweaksSettings.setEnabled(cfg, false);
        assertFalse(PackTweaksSettings.isEnabled(cfg));
    }
}
