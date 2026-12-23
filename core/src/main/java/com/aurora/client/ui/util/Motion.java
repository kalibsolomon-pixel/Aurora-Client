package com.aurora.client.ui.util;

/**
 * Single registry of Aurora's UI motion tokens (design language §9).
 *
 * <p>All hover, press, spring, window, tab/page, list stagger/reflow,
 * rubber-band scroll, and height-expansion timings resolve here rather than
 * scattering numeric literals across screens and controls.
 *
 * <p>Core-only (ADR 0003): no Minecraft, Fabric, LWJGL, Mixin, or Log4j imports.
 */
public final class Motion {

    private Motion() {}

    /** Scale a UI duration once per leg. Reduced Motion always wins. */
    public static double durationScale() {
        var cfg = com.aurora.client.config.AuroraConfig.get();
        return cfg.reducedMotion ? 0 : cfg.transitionSpeed == null ? 1 : cfg.transitionSpeed.durationScale;
    }

    /** Canonical micro-interaction duration (hover enter/exit, compact state transitions). */
    public static final long MICRO_MS = 47L;
    /** Immediate accepted-input compression duration. */
    public static final long PRESS_MS = 30L;
    /** Mechanical recovery duration after press. */
    public static final long RECOVERY_MS = 60L;

    /** Window entry/exit durations and scale floor (glass stays at native rect; chrome/content scale). */
    public static final long WINDOW_OPEN_MS = 50L;
    public static final long WINDOW_CLOSE_MS = 33L;
    public static final float WINDOW_SCALE_FROM = 0.96f;

    /** macOS Genie-inspired anchored feature-detail maximize/minimize durations. */
    public static final long GENIE_OPEN_MS = 67L;
    public static final long GENIE_CLOSE_MS = 57L;

    /** Anchored floating overlay (dropdown / colour editor) entry/exit durations. */
    public static final long OVERLAY_OPEN_MS = 40L;
    public static final long OVERLAY_CLOSE_MS = 30L;

    /** Tab and page directional slide + fade transition. */
    public static final long PAGE_MS = 53L;
    public static final float PAGE_SLIDE_PX = 8f;

    /** Smooth height expansion/collapse for sections and expandable containers. */
    public static final long EXPAND_MS = 53L;

    /** List entrance stagger: first {@link #STAGGER_MAX_ITEMS} items enter {@link #STAGGER_STEP_MS} apart. */
    public static final long STAGGER_STEP_MS = 7L;
    public static final int STAGGER_MAX_ITEMS = 8;
    public static final long STAGGER_ITEM_MS = 60L;
    public static final float STAGGER_SLIDE_PX = 6f;

    /** Search / layout reflow reference duration. */
    public static final long REFLOW_MS = 60L;

    /** Maximum subtle rubber-band overscroll displacement in GUI pixels. */
    public static final float OVERSCROLL_MAX_PX = 18f;

    /**
     * Parameters for a unit-mass damped harmonic oscillator ({@link DampedSpring}).
     *
     * @param stiffness       spring constant {@code k} (natural frequency {@code ω = sqrt(k)})
     * @param damping         damping coefficient {@code c} (damping ratio {@code ζ = c / (2 * sqrt(k))})
     * @param positionEpsilon distance threshold below which the spring snaps to target
     * @param velocityEpsilon speed threshold below which the spring snaps to rest
     */
    public record SpringSpec(float stiffness, float damping, float positionEpsilon, float velocityEpsilon) {
        public double naturalFrequency() {
            return Math.sqrt(stiffness);
        }

        public double dampingRatio() {
            return damping / (2.0 * Math.sqrt(stiffness));
        }
    }

    /** Crisp tactile toggle thumb glide (~1.5% overshoot, 3x faster settle with identical damping ratio). */
    public static final SpringSpec SPRING_TOGGLE = new SpringSpec(4140f, 102f, 0.001f, 0.015f);
    /** Snappy button press recovery. */
    public static final SpringSpec SPRING_PRESS = new SpringSpec(4680f, 102f, 0.0005f, 0.015f);
    /** Smooth near-critically-damped slider thumb jump/step glide. */
    public static final SpringSpec SPRING_SLIDER = new SpringSpec(3780f, 108f, 0.0005f, 0.015f);
    /** Sliding selected pill in segmented controls. */
    public static final SpringSpec SPRING_SEGMENT = new SpringSpec(3960f, 105f, 0.001f, 0.015f);
    /** Critically damped rubber-band overscroll return (zero rebound bounce past 0). */
    public static final SpringSpec SPRING_OVERSCROLL = new SpringSpec(2880f, 108f, 0.05f, 1.5f);
    /** Critical damping. A wheel step covers 90% of its distance in about 120 ms. */
    public static final SpringSpec SPRING_SCROLL = new SpringSpec(1024f, 64f, 0.1f, 3f);
    /** Critically damped card/row rect glide on search filter or grid↔list reflow (zero overshoot). */
    public static final SpringSpec SPRING_REFLOW = new SpringSpec(3420f, 117f, 0.1f, 1.5f);

    // ---- Drag to reorder (DragReorder: resource packs and the server list, 2026-12-07) ----
    /** The lifted card's rise and relax: brisk, with a hint of give as it lands (~4% overshoot). */
    public static final SpringSpec SPRING_LIFT = new SpringSpec(4320f, 93f, 0.001f, 0.015f);
    /** Neighbours parting for the dragged card: quick and nearly critically damped. */
    public static final SpringSpec SPRING_PART = new SpringSpec(4680f, 126f, 0.05f, 1.5f);
    /** The dropped card gliding into its slot, settling just past it and back. */
    public static final SpringSpec SPRING_DROP = new SpringSpec(3960f, 105f, 0.05f, 1.5f);
    /** Lifted card scale at full lift. */
    public static final float DRAG_LIFT_SCALE = 1.03f;
    /** Pointer travel (GUI px) before a press on a row becomes a drag. */
    public static final float DRAG_THRESHOLD_PX = 4f;
}
