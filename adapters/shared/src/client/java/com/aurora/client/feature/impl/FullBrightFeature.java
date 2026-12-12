package com.aurora.client.feature.impl;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.Feature;
import com.aurora.client.feature.FullBrightOverride;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.mixin.SimpleOptionMixin;
import net.minecraft.client.Minecraft;

/**
 * Full Bright via gamma override. Vanilla caps gamma at 1.0; we bypass that
 * by directly writing the backing value (via SimpleOptionMixin) when our
 * feature is enabled, and restore the user's latest brightness on disable.
 *
 * <p>The target gamma is configurable via {@code cfg.fullBrightGamma}, a
 * percentage (100..1500). 100% = vanilla full-bright (gamma 1.0), 500% =
 * the legacy hardcoded value, 1500% = brightest available. The slider
 * stores percent rather than the raw double so the UI can display whole
 * numbers and keep the SliderSetting widget reusable.
 */
public class FullBrightFeature implements Feature {
    public static final String ID = "full_bright";

    @Override public String id() { return ID; }

    private static volatile FullBrightOverride override;

    /** Active until the tick that actually restores the option, including a pending disable. */
    public static Double ownGamma(double current) {
        var active = override;
        return active == null ? null : active.brightnessFor(current);
    }

    @Override
    public void onTick(Minecraft client) {
        AuroraConfig cfg = AuroraConfig.get();
        var previous = override;
        if (!cfg.fullBright && previous == null) return;
        if (client == null || client.options == null || MixinHealth.failed("SimpleOptionMixin")) return;
        var gamma = client.options.gamma();
        if (!((Object) gamma instanceof SimpleOptionMixin<?> accessor)) return;
        double current = gamma.get();
        FullBrightOverride next = cfg.fullBright
                ? FullBrightOverride.update(previous, current, cfg.fullBrightGamma) : null;
        double target = next == null ? previous.brightnessFor(current) : next.applied();
        if (current != target) {
            @SuppressWarnings("unchecked")
            var writable = (SimpleOptionMixin<Double>) accessor;
            writable.aurora$forceSetValue(target);
        }
        if (previous != next) override = next;
    }
}
