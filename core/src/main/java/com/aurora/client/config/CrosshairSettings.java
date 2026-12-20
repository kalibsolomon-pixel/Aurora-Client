package com.aurora.client.config;

import java.util.List;

public final class CrosshairSettings {
    private CrosshairSettings() {}

    public static final IntSetting SIZE = new IntSetting("crosshairSize", "Size", 1, 20, 1,
            cfg -> cfg.crosshairSize, (cfg, value) -> cfg.crosshairSize = value);
    public static final IntSetting THICKNESS = new IntSetting("crosshairThickness", "Thickness", 1, 6, 1,
            cfg -> cfg.crosshairThickness, (cfg, value) -> cfg.crosshairThickness = value);
    public static final IntSetting GAP = new IntSetting("crosshairGap", "Gap", 0, 10, 1,
            cfg -> cfg.crosshairGap, (cfg, value) -> cfg.crosshairGap = value);
    public static final IntSetting INDICATOR_SIZE = new IntSetting("crosshairIndicatorSize", "Indicator Size", 1, 20, 1,
            cfg -> cfg.crosshairIndicatorSize, (cfg, value) -> cfg.crosshairIndicatorSize = value);
    public static final IntSetting INDICATOR_THICKNESS = new IntSetting("crosshairIndicatorThickness", "Indicator Thickness", 1, 6, 1,
            cfg -> cfg.crosshairIndicatorThickness, (cfg, value) -> cfg.crosshairIndicatorThickness = value);
    public static final IntSetting INDICATOR_GAP = new IntSetting("crosshairIndicatorGap", "Indicator Gap", 0, 10, 1,
            cfg -> cfg.crosshairIndicatorGap, (cfg, value) -> cfg.crosshairIndicatorGap = value);

    public static final List<IntSetting> SLIDERS = List.of(SIZE, THICKNESS, GAP, INDICATOR_SIZE, INDICATOR_THICKNESS, INDICATOR_GAP);
}
