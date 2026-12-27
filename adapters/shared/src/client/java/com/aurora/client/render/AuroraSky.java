package com.aurora.client.render;

import com.aurora.client.config.AuroraConfig;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Parameters for the upper sky disc. Its unused texture matrix travels with the
 * normal transform, leaving the sky color intact for twilight and fallback. */
public final class AuroraSky {
    public static final Vector3f ZERO_OFFSET = new Vector3f();

    private final AuroraSkyMath motion = new AuroraSkyMath();
    private float fade, phase, glow, speed, pixelRad;
    private float lowerR, lowerG, lowerB, upperR, upperG, upperB;
    private int qualityIndex = 1;
    private int paletteIndex = 0;
    private boolean skyVisible = true;

    public void clear() {
        fade = 0f;
    }

    public void extract(AuroraConfig cfg, float stars, long ticks, float partialTick,
                        float cameraPitchDeg, float unzoomedFovDeg, int targetHeight) {
        fade = 0;
        if (!cfg.overlaysEnabled || cfg.customSkyMode != AuroraConfig.CustomSkyMode.AURORA_NIGHT
                || ShaderPackState.irisPackInUse()) return;
        fade = AuroraSkyMath.fade(cfg.customSkyNightOnly, stars);
        if (fade == 0) return;
        speed = cfg.reducedMotion ? 0f : AuroraSkyMath.clamp(cfg.customSkySpeed);
        phase = motion.advance(ticks, partialTick, speed);
        glow = AuroraSkyMath.clamp(cfg.customSkyBrightness);
        qualityIndex = cfg.customSkyQuality == null ? 1 : cfg.customSkyQuality.ordinal();
        paletteIndex = cfg.customSkyPalette == null ? 0 : cfg.customSkyPalette.ordinal();
        if (paletteIndex == 1) {
            lowerR = 0.08f; lowerG = 0.89f; lowerB = 1.0f;
            upperR = 0.26f; upperG = 0.40f; upperB = 1.0f;
        } else if (paletteIndex == 2) {
            lowerR = 0.61f; lowerG = 0.34f; lowerB = 1.0f;
            upperR = 1.0f; upperG = 0.25f; upperB = 0.61f;
        } else {
            lowerR = 0.18f; lowerG = 1.0f; lowerB = 0.49f;
            upperR = 0.55f; upperG = 0.26f; upperB = 1.0f;
        }
        float safeFov = Float.isFinite(unzoomedFovDeg) ? Math.clamp(unzoomedFovDeg, 30f, 120f) : 70f;
        int safeHeight = Math.max(240, targetHeight);
        pixelRad = (float) (2.0 * Math.tan(Math.toRadians(safeFov) * 0.5) / safeHeight);
        // Conservative check: skip dome slice baking only when the top of the frustum stays well below the horizon,
        // leaving headroom for dynamic sprint/speed FOV boosts (up to ~1.5x options FOV).
        skyVisible = !Float.isFinite(cameraPitchDeg) || (cameraPitchDeg - safeFov * 0.75f) <= 2.0f;
    }

    public boolean active() { return fade > 0; }
    public float fade() { return fade; }
    public float phase() { return phase; }
    public float glow() { return glow; }
    public float speed() { return speed; }
    public float pixelRad() { return pixelRad; }
    public boolean skyVisible() { return skyVisible; }
    public int qualityIndex() { return qualityIndex; }
    public int paletteIndex() { return paletteIndex; }
    public float lowerR() { return lowerR; }
    public float lowerG() { return lowerG; }
    public float lowerB() { return lowerB; }
    public float upperR() { return upperR; }
    public float upperG() { return upperG; }
    public float upperB() { return upperB; }

    /**
     * Unified uniform snapshot valid for BOTH the cached dome shader and the direct analytic
     * fallback shader, eliminating any uniform/pipeline ordering race on fallback frames:
     * Col 0: (phase, glow, quality, palette)
     * Col 1: (fade, lower.r, lower.g, lower.b)
     * Col 2: (upper.r, upper.g, upper.b, domeBlend)
     * Col 3: (domeScaleX, domeScaleY, domeOffsetX, domeOffsetY)
     */
    public Matrix4f parameters(float domeBlend, int domeWidth, int domeHeight) {
        float sx = domeWidth > 0 ? (domeWidth - 1f) / domeWidth : 1f;
        float sy = domeHeight > 0 ? (domeHeight - 1f) / domeHeight : 1f;
        float ox = domeWidth > 0 ? 0.5f / domeWidth : 0f;
        float oy = domeHeight > 0 ? 0.5f / domeHeight : 0f;
        return new Matrix4f()
                .m00(phase).m01(glow).m02(qualityIndex).m03(paletteIndex)
                .m10(fade).m11(lowerR).m12(lowerG).m13(lowerB)
                .m20(upperR).m21(upperG).m22(upperB).m23(domeBlend)
                .m30(sx).m31(sy).m32(ox).m33(oy);
    }

    public Matrix4f parameters() {
        return parameters(0f, 0, 0);
    }
}
