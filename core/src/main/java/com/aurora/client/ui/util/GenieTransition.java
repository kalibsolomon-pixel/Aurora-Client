package com.aurora.client.ui.util;

/**
 * macOS Genie-inspired anchored maximize/minimize transition math (design language §9).
 *
 * <p>Rather than a stiff uniform scale around the screen center, a feature detail window
 * emerges from the exact feature card (or list row) that launched it and tucks back into
 * that same slot on close using a two-stage asymmetric axis curve:
 * <ul>
 *   <li><b>Grid card minimize</b> ({@code 1 -> 0}): horizontal edges funnel inward first
 *       toward the card's column, while vertical travel and height collapse trail into the
 *       card's exact slot.</li>
 *   <li><b>Grid card maximize</b> ({@code 0 -> 1}): the window rises vertically out of the
 *       card first, then unfolds its width smoothly into the full detail frame.</li>
 *   <li><b>List row maximize / minimize</b>: width aligns rapidly with the wide list bar
 *       while height smoothly unfurls out of or folds back into the row's vertical band.</li>
 * </ul>
 *
 * <p>Pure core (ADR 0003) and zero per-frame allocation via reusable {@link Pose}.
 */
public final class GenieTransition {

    private GenieTransition() {}

    /**
     * Maximize: leaves the card from rest, accelerates quickly and settles
     * without a crawl. (Before 2026-12-09 this was (0.16, 1, 0.3, 1): about 40%
     * of the travel in the first frame, then the last 1.5% over the final 40%
     * of the time, which read as a jump at the start and a stall at the end.)
     * Starting at zero velocity also keeps the delayed axis free of a kink.
     */
    private static final CubicBezier GENIE_OUT = new CubicBezier(0.33, 0.0, 0.20, 1.0);
    /** Smooth accelerating funnel pull for horizontal pinch on minimize. */
    private static final CubicBezier GENIE_IN_FUNNEL = new CubicBezier(0.42, 0.0, 0.22, 1.0);
    /** Clean accelerating tuck into the anchor slot on minimize. */
    private static final CubicBezier GENIE_IN_TUCK = new CubicBezier(0.32, 0.0, 0.16, 1.0);

    /** Immutable screen-space rectangle in GUI coordinates. */
    public record Rect(float x, float y, float w, float h) {
        public float cx() { return x + w * 0.5f; }
        public float cy() { return y + h * 0.5f; }
        public boolean isValid() { return w > 1f && h > 1f; }
    }

    /** Reusable evaluated pose for one animation frame (zero allocation). */
    public static final class Pose {
        public float x;
        public float y;
        public float w;
        public float h;
        public float scaleX = 1f;
        public float scaleY = 1f;
        public float frameAlpha = 1f;
        public float contentAlpha = 1f;
        public float backdropDepth = 1f;

        public void setRest(Rect target) {
            this.x = target.x();
            this.y = target.y();
            this.w = target.w();
            this.h = target.h();
            this.scaleX = 1f;
            this.scaleY = 1f;
            this.frameAlpha = 1f;
            this.contentAlpha = 1f;
            this.backdropDepth = 1f;
        }
    }

    /**
     * Evaluates the Genie transition pose for linear progress {@code u} in {@code [0, 1]}
     * ({@code 0} = tucked into {@code anchor}, {@code 1} = settled at {@code target}).
     */
    public static void evaluate(boolean opening, float u, Rect anchor, Rect target, Pose out) {
        if (target == null || !target.isValid()) return;
        float clamped = clamp01(u);
        if (anchor == null || !anchor.isValid() || clamped >= 1f) {
            out.setRest(target);
            return;
        }

        boolean listLike = anchor.w() >= target.w() * 0.65f && anchor.h() < target.h() * 0.35f;
        float hx;
        float vy;
        float depth;
        float frameAlpha;
        float contentAlpha;

        if (opening) {
            if (listLike) {
                hx = (float) GENIE_OUT.at(remap(clamped, 0.00f, 0.65f));
                vy = (float) GENIE_OUT.at(remap(clamped, 0.04f, 1.00f));
            } else {
                // Grid card maximize: emerge vertically out of card, unfold width smoothly right behind.
                vy = (float) GENIE_OUT.at(remap(clamped, 0.00f, 0.80f));
                hx = (float) GENIE_OUT.at(remap(clamped, 0.10f, 1.00f));
            }
            depth = (float) GENIE_OUT.at(clamped);
            frameAlpha = smoothstep(0.00f, 0.22f, clamped);
            contentAlpha = smoothstep(0.16f, 0.62f, clamped);
        } else {
            float c = 1f - clamped; // 0 = full window, 1 = tucked into card
            if (listLike) {
                vy = 1f - (float) GENIE_IN_TUCK.at(remap(c, 0.00f, 0.86f));
                hx = 1f - (float) GENIE_IN_FUNNEL.at(remap(c, 0.14f, 1.00f));
            } else {
                // Grid card minimize (macOS Genie): funnel horizontally first, then tuck vertically into slot.
                hx = 1f - (float) GENIE_IN_FUNNEL.at(remap(c, 0.00f, 0.72f));
                vy = 1f - (float) GENIE_IN_TUCK.at(remap(c, 0.14f, 1.00f));
            }
            depth = 1f - (float) GENIE_IN_TUCK.at(c);
            frameAlpha = smoothstep(0.00f, 0.25f, clamped);
            contentAlpha = smoothstep(0.32f, 0.80f, clamped);
        }

        float cx = lerp(anchor.cx(), target.cx(), hx);
        float cy = lerp(anchor.cy(), target.cy(), vy);
        float w = Math.max(1f, lerp(anchor.w(), target.w(), hx));
        float h = Math.max(1f, lerp(anchor.h(), target.h(), vy));

        out.x = cx - w * 0.5f;
        out.y = cy - h * 0.5f;
        out.w = w;
        out.h = h;
        out.scaleX = w / target.w();
        out.scaleY = h / target.h();
        out.frameAlpha = frameAlpha;
        out.contentAlpha = contentAlpha;
        out.backdropDepth = depth;
    }

    /** Parent window recede scale behind a Genie detail screen ({@code 1.0 -> 0.972}). */
    public static float parentRecedeScale(float backdropDepth) {
        return 1f - 0.028f * clamp01(backdropDepth);
    }

    private static float clamp01(float v) {
        return v <= 0f ? 0f : Math.min(1f, v);
    }

    private static float remap(float v, float a, float b) {
        if (b <= a) return v >= b ? 1f : 0f;
        return clamp01((v - a) / (b - a));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = remap(x, edge0, edge1);
        return t * t * (3f - 2f * t);
    }
}
