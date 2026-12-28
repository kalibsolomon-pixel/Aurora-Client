package com.aurora.client.util;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.MotionBlurType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackTweaksMathTest {

    @Test void motionBlurBlendIsZeroWhenOffAndFrameRateIndependent() {
        assertEquals(0.0f, PackTweaksMath.motionBlurBlend(0.0, 1.0 / 60.0));
        assertEquals(0.0f, PackTweaksMath.motionBlurBlend(-0.2, 1.0 / 60.0));
        assertEquals(0.5f, PackTweaksMath.motionBlurBlend(0.5, 1.0 / 60.0), 1e-4f);
        float at120 = PackTweaksMath.motionBlurBlend(0.5, 1.0 / 120.0);
        assertEquals(0.5f, at120 * at120, 1e-3f, "two 120 FPS frames should decay like one 60 FPS frame");
        assertTrue(PackTweaksMath.motionBlurBlend(5.0, 1.0 / 60.0) <= 0.851f);
    }

    @Test void blurTypesSelectDifferentInputsAndFadeRates() {
        double dt = 1.0 / 60;
        for (var type : MotionBlurType.values()) {
            assertEquals(type == MotionBlurType.DIRECTIONAL || type == MotionBlurType.HYBRID, type.usesCamera());
            assertEquals(type != MotionBlurType.DIRECTIONAL, type.usesHistory());
            assertEquals(0f, PackTweaksMath.motionBlurWeight(type, 0, dt));
            assertEquals(0f, PackTweaksMath.motionBlurWeight(type, 0.85, 0.2));
            assertEquals(0f, PackTweaksMath.motionBlurWeight(type, 0.85, Double.NaN));
        }
        assertEquals(0.6f, PackTweaksMath.motionBlurWeight(MotionBlurType.CLASSIC, 0.6, dt));
        assertEquals(0f, PackTweaksMath.motionBlurWeight(MotionBlurType.DIRECTIONAL, 0.6, dt));
        assertEquals(0.3f, PackTweaksMath.motionBlurWeight(MotionBlurType.HYBRID, 0.6, dt));
        assertEquals(0.5f, PackTweaksMath.motionBlurWeight(MotionBlurType.FRAME_BLEND, 0.85, dt));
        assertEquals(0.25f, PackTweaksMath.motionBlurWeight(MotionBlurType.FRAME_BLEND, 0.425, dt / 2));
        float natural = PackTweaksMath.motionBlurWeight(MotionBlurType.NATURAL, 0.6, dt);
        float faster = PackTweaksMath.motionBlurWeight(MotionBlurType.NATURAL, 0.6, dt / 2);
        assertTrue(natural < 0 && natural > -0.6, "negative selects edge-aware fading, shorter than Classic");
        assertEquals(-natural, faster * faster, 1e-6);
    }

    @Test void postEffectActiveOnlyWhenNonNeutral() {
        assertFalse(PackTweaksMath.isPostEffectActive(0.0, 1.0));
        assertTrue(PackTweaksMath.isPostEffectActive(0.25, 1.0));
        assertTrue(PackTweaksMath.isPostEffectActive(0.0, 1.3));
        assertTrue(PackTweaksMath.isPostEffectActive(0.0, 0.0));
    }

    @Test void localTimeAndWeatherBounds() {
        assertEquals(0, PackTweaksMath.clampTimeTicks(-100));
        assertEquals(6000, PackTweaksMath.clampTimeTicks(6000));
        assertEquals(23999, PackTweaksMath.clampTimeTicks(50000));

        assertEquals(0.0f, PackTweaksMath.rainLevel(AuroraConfig.LocalWeather.CLEAR));
        assertEquals(0.0f, PackTweaksMath.thunderLevel(AuroraConfig.LocalWeather.CLEAR));
        assertEquals(1.0f, PackTweaksMath.rainLevel(AuroraConfig.LocalWeather.RAIN));
        assertEquals(0.0f, PackTweaksMath.thunderLevel(AuroraConfig.LocalWeather.RAIN));
        assertEquals(1.0f, PackTweaksMath.rainLevel(AuroraConfig.LocalWeather.THUNDER));
        assertEquals(1.0f, PackTweaksMath.thunderLevel(AuroraConfig.LocalWeather.THUNDER));
    }

    @Test void customSkyAndStarsComputeExpectedValues() {
        assertEquals(0x123456, PackTweaksMath.skyRgb(AuroraConfig.CustomSkyMode.VANILLA, 0xFF0000, 0x123456));
        assertEquals(0xABCDEF, PackTweaksMath.skyRgb(AuroraConfig.CustomSkyMode.CUSTOM_COLOR, 0xFFABCDEF, 0x123456));
        assertEquals(0, PackTweaksMath.sunriseSunsetArgb(AuroraConfig.CustomSkyMode.CLEAR_DAY, 0x55FF0000));
        assertEquals(0.0f, PackTweaksMath.starBrightness(0.8f, 1.0f, 2.0, false));
        assertTrue(PackTweaksMath.starBrightness(0.0f, 1.0f, 1.0, true) >= 0.69f);
    }

    @Test void fireSettingsClampCleanly() {
        assertEquals(-0.50, PackTweaksMath.clampFireHeight(-2.0));
        assertEquals(0.20, PackTweaksMath.clampFireHeight(1.0));
        assertEquals(0x00FFFFFF, PackTweaksMath.fireColor(0.0));
        assertEquals(0xFFFFFFFF, PackTweaksMath.fireColor(1.0));
        assertEquals(0xE6FFFFFF, PackTweaksMath.fireColor(0.9));
    }
}
