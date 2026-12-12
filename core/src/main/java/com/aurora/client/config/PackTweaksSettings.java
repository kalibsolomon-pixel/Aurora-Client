package com.aurora.client.config;

/** The Pack Tweaks card reflects all active effects. Visibility overrides require individual opt-in. */
public final class PackTweaksSettings {
    private PackTweaksSettings() {}

    public static boolean isEnabled(AuroraConfig cfg) {
        return cfg.totemTweaksEnabled
                || cfg.shieldTweaksEnabled
                || cfg.shieldStatusEnabled
                || cfg.underwaterClarityEnabled || cfg.lavaClarityEnabled
                || cfg.motionBlurStrength > 0.001
                || Math.abs(cfg.colorSaturation - 1.0) > 0.001
                || cfg.localTimeEnabled || cfg.localWeatherEnabled
                || cfg.customSkyMode != AuroraConfig.CustomSkyMode.VANILLA
                || !cfg.customSkyShowSun || !cfg.customSkyShowMoon || !cfg.customSkyShowStars
                || cfg.customSkyHideVoid || Math.abs(cfg.customSkyStarBrightness - 1.0) > 1e-4
                || cfg.fireOverlayHide || Math.abs(cfg.fireOverlayHeight) > 1e-4
                || Math.abs(cfg.fireOverlayOpacity - 0.9) > 1e-4
                || !cfg.hurtCamEnabled || Math.abs(cfg.hurtCamStrength - 1.0) > 1e-4;
    }

    public static void setEnabled(AuroraConfig cfg, boolean enabled) {
        if (enabled && isEnabled(cfg)) return;
        cfg.totemTweaksEnabled = enabled;
        cfg.shieldTweaksEnabled = enabled;
        cfg.shieldStatusEnabled = enabled;
        if (enabled) return;

        cfg.underwaterClarityEnabled = false;
        cfg.lavaClarityEnabled = false;
        cfg.motionBlurStrength = 0.0;
        cfg.colorSaturation = 1.0;
        cfg.localTimeEnabled = false;
        cfg.localWeatherEnabled = false;
        cfg.customSkyMode = AuroraConfig.CustomSkyMode.VANILLA;
        cfg.customSkyShowSun = true;
        cfg.customSkyShowMoon = true;
        cfg.customSkyShowStars = true;
        cfg.customSkyStarBrightness = 1.0;
        cfg.customSkyHideVoid = false;
        cfg.fireOverlayHide = false;
        cfg.fireOverlayHeight = 0.0;
        cfg.fireOverlayOpacity = 0.9;
        cfg.hurtCamEnabled = true;
        cfg.hurtCamStrength = 1.0;
    }
}
