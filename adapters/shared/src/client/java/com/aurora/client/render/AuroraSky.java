package com.aurora.client.render;

import com.aurora.client.config.AuroraConfig;
import org.joml.Matrix4f;

/** Parameters for the upper sky disc. Its unused texture matrix travels with the
 * normal transform, leaving the sky color intact for twilight and fallback. */
public final class AuroraSky {
    private final AuroraSkyMath motion = new AuroraSkyMath();
    private float fade, phase, glow, quality, palette;

    public void extract(AuroraConfig cfg, float stars, long ticks, float partialTick) {
        fade = 0;
        if (!cfg.overlaysEnabled || cfg.customSkyMode != AuroraConfig.CustomSkyMode.AURORA_NIGHT
                || ShaderPackState.irisPackInUse()) return;
        fade = AuroraSkyMath.fade(cfg.customSkyNightOnly, stars);
        if (fade == 0) return;
        phase = motion.advance(ticks, partialTick, cfg.reducedMotion ? 0 : cfg.customSkySpeed);
        glow = AuroraSkyMath.clamp(cfg.customSkyBrightness);
        quality = cfg.customSkyQuality == null ? 1 : cfg.customSkyQuality.ordinal();
        palette = cfg.customSkyPalette == null ? 0 : cfg.customSkyPalette.ordinal();
    }

    public boolean active() { return fade > 0; }
    public float fade() { return fade; }

    // Dynamic uniforms may retain their inputs until upload. Keep each draw's snapshot immutable.
    public Matrix4f parameters() {
        return new Matrix4f().m00(phase).m01(glow).m02(quality).m03(palette).m10(fade);
    }
}
