package com.aurora.client.util;

import com.aurora.client.ui.util.DampedSpring;
import com.aurora.client.ui.util.Motion;
import java.util.function.DoubleSupplier;

/**
 * Shared scrolling and thumb geometry. Aurora lists use {@link #boundedMotion()}
 * for a critically damped glide. Fractional wheel deltas accumulate on a
 * continuous target while drawing and input share a rounded position.
 * Repeated steps preserve velocity until a reversal, drag or explicit jump.
 *
 * <h2>Default motion without boundedMotion()</h2>
 *
 * <p>Input (wheel, thumb drag, programmatic) moves a <b>target</b>; the
 * rendered position ({@link #current()}) approaches it every frame by
 * {@code alpha = 1 - e^(-dt/τ)} with dt the real elapsed wall-clock time —
 * the frame-rate-independent pattern used across Aurora's screens, so the
 * glide is identical at 60/120/240 Hz. The first frame after construction
 * (or {@link #resetClock()}) uses dt = 16 ms; later frames clamp dt at
 * 80 ms so a pause (window drag, breakpoint, GC) can't produce a huge
 * jump. When the remaining distance drops under the snap epsilon the
 * position locks exactly onto the target (keeps rest-state reads clean
 * and idle frames math-free for the caller's own short-circuits).
 *
 * <h2>τ is owned by the screen, not by this class</h2>
 *
 * <p>Every screen keeps its pre-consolidation feel constant — R2 is a
 * deduplication of the math, deliberately NOT a standardization of the
 * tuning. Pass a fixed τ ({@link #SmoothScroll(double)}) or a supplier
 * ({@link #SmoothScroll(DoubleSupplier)}) for adaptive tables such as
 * AuroraScreen's fps-keyed one. Same for the snap epsilon
 * ({@link #setSnapEpsilon(double)}; the historical values are 0.25 on the
 * detail screen and pack browser, 0.1 on AuroraScreen) and the wheel step,
 * which is a per-call argument for the same reason.
 *
 * <h2>maxScroll is a parameter, not state</h2>
 *
 * <p>Content-height math is bespoke per screen (setting rows, card grids,
 * profile rows) and is sometimes computed differently at input time than
 * at render time — FeatureDetailScreen's input-time bound is one trailing
 * row-gap larger than its render-time one; {@link #advance} re-clamps the
 * target against the render-time bound every frame, so that historical
 * slack is harmless and preserved. Callers pass their own bound to
 * {@link #advance} and {@link #wheel}.
 *
 * <h2>The thumb is opt-in</h2>
 *
 * <p>Screens with no visible scrollbar (FeatureDetailScreen today) simply
 * never call the thumb
 * methods. Screens with one get the shared geometry (thumb height from the
 * view/content ratio, minimum height, y position) and the shared drag
 * state machine; the <b>painting stays with the screen</b> because the two
 * shipped thumbs differ in color source, width and hover semantics — a
 * shared painter would silently change one of them. Center-on-cursor
 * dragging (the pack browser's semantics) is grab-offset dragging with the
 * grab offset fixed at {@code thumbHeight/2}, so one code path covers both
 * it and AuroraScreen's grab-where-clicked semantics; pass
 * {@code jumpCurrent=true} to pin the rendered position during drags (pack
 * browser) or {@code false} to keep easing toward the moving target
 * (AuroraScreen).
 *
 * <p>This class deliberately imports no Minecraft classes — the easing
 * core is plain double math (only the clock and τ are suppliers), which
 * keeps it compilable and differentially testable against a reference
 * implementation with a standalone {@code javac}.
 *
 * <h2>Rollout status</h2>
 *
 * <ul>
 *   <li><b>Piloted</b> on {@code FeatureDetailScreen} (2026-09-08, R2):
 *       fixed τ = 60 ms, snap 0.25, wheel step 30, no thumb.</li>
 *   <li>{@code AuroraScreen} (2026-09-08, R2): fps-adaptive τ table,
 *       snap 0.1, wheel step 30, grab-where-clicked thumb that keeps
 *       easing during drags; one instance per tab, the inactive one's
 *       clock stamped via {@link #touchClock()}.</li>
 *   <li>{@code ResourcePackBrowserScreen} (2026-09-08, R2): two tracks
 *       (grid + sidebar), τ = 80, snap 0.25, wheel steps 40/28, both
 *       thumbs center-on-cursor with the rendered position pinned during
 *       drags; accepted the component's 80 ms dt clamp over the screen's
 *       old 64 (decided — sub-15fps-only observable).</li>
 *   <li>{@code ProfileManagerScreen}/{@code WaypointManagerScreen}
 *       (2026-09-08, R2 Part C — approved new behavior, not a refactor):
 *       these previously had hard-clamped direct scrollY and NO scrollbar;
 *       they gained τ = 60 easing (wheel step 30 unchanged) plus their
 *       first visible thumbs — one shared look for both screens: 3px
 *       ON_OVERLAY capsule, 0x30/0x55(hover+drag) alpha, grab-where-clicked
 *       with the position pinned during drags.</li>
 * </ul>
 */
public final class SmoothScroll {

    /** First-frame dt (ms) before a clock reading exists. */
    private static final double FIRST_FRAME_DT_MS = 16.0;
    /** dt clamp (ms) — the historical value on the two nanoTime screens. */
    private static final double MAX_FRAME_DT_MS = 80.0;

    private double current = 0.0;
    private double target = 0.0;
    /** Wall-clock millis of the previous advance; 0 = next frame is the first. */
    private double lastTickMs = 0.0;

    private final DoubleSupplier tauMs;
    private double snapEpsilon = 0.25;
    private DampedSpring glide;
    /** Opt-in subtle rubber-band overscroll when wheeling past 0 or maxScroll (design language §9). */
    private boolean rubberBand;
    private boolean reducedMotion;
    private final DampedSpring overscroll = new DampedSpring(Motion.SPRING_OVERSCROLL, 0f);

    /** Carry velocity across wheel events and keep all painted layers on the same pixel. */
    public SmoothScroll boundedMotion() {
        glide = new DampedSpring(Motion.SPRING_SCROLL, (float) current);
        return this;
    }

    /** Enables subtle rubber-band stretch when scrolling past 0 or {@code maxScroll}. */
    public SmoothScroll rubberBand() { rubberBand = true; return this; }

    /** Updates the reduced-motion flag (snaps overscroll to 0 immediately when true). */
    public SmoothScroll reducedMotion(boolean reduced) {
        this.reducedMotion = reduced;
        if (reduced) overscroll.snap(0f);
        return this;
    }

    /** Current rubber-band overscroll offset in GUI px (negative past top, positive past bottom, 0 at rest). */
    public float overscrollOffset() {
        return rubberBand && !reducedMotion ? overscroll.value() : 0f;
    }

    /** Thumb drag state; grabOffsetY = cursor Y minus thumb top when the drag began. */
    private boolean dragging = false;
    private double grabOffsetY = 0.0;

    /** Fixed-τ construction (FeatureDetailScreen-style). */
    public SmoothScroll(double tauMs) {
        this(() -> tauMs);
    }

    /**
     * Adaptive-τ construction (e.g. AuroraScreen's fps-keyed table). The
     * supplier is read once per {@link #advance}, so a per-frame fps lookup
     * works unchanged.
     */
    public SmoothScroll(DoubleSupplier tauMs) {
        this.tauMs = tauMs;
    }

    /**
     * Distance under which the position snaps exactly onto the target.
     * Historical values: 0.25 (detail screen, pack browser), 0.1
     * (AuroraScreen). Chainable.
     */
    public SmoothScroll setSnapEpsilon(double eps) {
        this.snapEpsilon = eps;
        return this;
    }

    public double current() { return glide != null ? Math.rint(current) : current; }
    public double target() { return target; }

    /** Jumps position and target to {@code v} (no easing). Unclamped — caller's business. */
    public void set(double v) {
        current = target = v;
        if (glide != null) glide.snap((float) v);
        overscroll.snap(0f);
    }

    /**
     * Zeroes the frame clock so the next {@link #advance} uses the nominal
     * first-frame dt instead of the elapsed-since-last-advance value
     * (AuroraScreen does this from {@code init()}; a fresh instance gets it
     * for free, an instance surviving a screen re-init does not).
     */
    public void resetClock() {
        lastTickMs = 0.0;
        overscroll.resetClock();
        if (glide != null) glide.resetClock();
    }

    /**
     * Stamps the frame clock WITHOUT moving the position — for multi-track
     * screens whose inactive track stays frozen but must resume with a
     * fresh dt (AuroraScreen stamps its inactive tab's instance every
     * frame, reproducing its old single shared clock). Injectable-clock
     * variant for differential testing.
     */
    void touchClock(double nowMs) {
        lastTickMs = nowMs;
    }

    /** {@link #touchClock(double)} against the real clock. */
    public void touchClock() {
        touchClock(System.nanoTime() / 1_000_000.0);
    }

    /**
     * Advances the easing one frame against the wall clock. Clamps the
     * target into {@code [0, maxScroll]} first (input-time bounds may be
     * staler/larger — see class javadoc), then moves the current position
     * by the τ-weighted exponential factor and snaps once close enough.
     *
     * @return the new {@link #current()}
     */
    public double advance(double maxScroll) {
        return advance(maxScroll, System.nanoTime() / 1_000_000.0);
    }

    /**
     * Injectable-clock variant of {@link #advance(double)} for differential
     * testing against a reference implementation over scripted frame
     * timelines. {@code nowMs} must be monotonic across calls.
     */
    double advance(double maxScroll, double nowMs) {
        double dt = (lastTickMs == 0.0) ? FIRST_FRAME_DT_MS : Math.min(MAX_FRAME_DT_MS, nowMs - lastTickMs);
        lastTickMs = nowMs;

        if (target < 0) target = 0;
        if (target > maxScroll) target = maxScroll;

        if (rubberBand) {
            long nowNs = Math.round(nowMs * 1_000_000.0);
            if (dragging || reducedMotion) overscroll.snap(0f);
            else overscroll.update(0f, nowNs, false);
        }

        if (glide != null) {
            // Rebase both positions when content disappears, even during an upward glide.
            if (current > maxScroll || current < 0) {
                current = Math.clamp(current, 0, maxScroll);
                glide.snap((float) current);
            }
            double next = glide.update((float) target, Math.round(nowMs * 1_000_000.0), dragging || reducedMotion);
            // The remaining velocity can cross a nearer, newly retargeted endpoint.
            if (glide.isSettled() || (next - target) * (current - target) <= 0) {
                if (!glide.isSettled()) glide.snap((float) target);
                current = target;
            } else current = next;
            return current;
        }

        if (reducedMotion) {
            current = target;
            return current;
        }

        double alpha = 1.0 - Math.exp(-dt / tauMs.getAsDouble());
        double diff = target - current;
        current += diff * alpha;

        if (Math.abs(diff) < snapEpsilon) {
            current = target;
        }
        return current;
    }

    /**
     * Wheel input: moves the target {@code -vertical * step} pixels and
     * clamps it into {@code [0, maxScroll]}. The step stays a per-call
     * argument (historical values: 30 on three screens, 28/40 on the pack
     * browser's sidebar/grid) — this class does not own tuning.
     *
     * @return the new {@link #target()}
     */
    public double wheel(double vertical, double step, double maxScroll) {
        double delta = -vertical * step;
        // Reversal should brake immediately, even with several queued notches.
        if (glide != null && delta * (target - current) < 0) set(current);
        double raw = target + delta;
        if (rubberBand && !reducedMotion && !dragging) {
            double excess = 0.0;
            if (raw < 0.0) excess = raw;
            else if (raw > maxScroll) excess = raw - maxScroll;
            if (excess != 0.0) {
                float maxPx = com.aurora.client.ui.util.Motion.OVERSCROLL_MAX_PX;
                float currentOs = overscroll.value();
                float room = Math.max(0f, maxPx - Math.abs(currentOs));
                // Asymptotic resistance: each wheel notch stretches softly without ever exceeding OVERSCROLL_MAX_PX.
                float pull = (float) (Math.signum(excess) * Math.min(room, Math.abs(excess) * 0.25 * (room / maxPx)));
                long nowNs = lastTickMs > 0.0 ? Math.round(lastTickMs * 1_000_000.0) : System.nanoTime();
                overscroll.displace(pull, nowNs);
            }
        }
        return retarget(raw, maxScroll);
    }

    public double retarget(double position, double maxScroll) {
        if (glide != null && (position - current) * glide.velocity() < 0) glide.snap((float) current);
        target = position;
        if (target < 0) target = 0;
        if (target > maxScroll) target = maxScroll;
        return target;
    }

    // ------------------------------------------------------------------
    //  Optional scrollbar thumb: geometry + drag state machine
    // ------------------------------------------------------------------

    /** Scroll progress {@code current / maxScroll} clamped to [0, 1]. */
    public double ratio(double maxScroll) {
        if (maxScroll <= 0) return 0.0;
        double r = current / maxScroll;
        return r < 0.0 ? 0.0 : (r > 1.0 ? 1.0 : r);
    }

    /**
     * Thumb height for a track of {@code trackH} pixels: the viewport's
     * fraction of the total content height ({@code trackH / (trackH +
     * maxScroll)}), floored at {@code minThumbH} — the formula all shipped
     * thumbs use.
     */
    public double thumbHeight(double trackH, double maxScroll, double minThumbH) {
        double viewRatio = trackH / (trackH + maxScroll);
        return Math.max(minThumbH, trackH * viewRatio);
    }

    /** Thumb top Y for a track spanning [{@code trackY}, {@code trackY} + {@code trackH}]. */
    public double thumbY(double trackY, double trackH, double maxScroll, double minThumbH) {
        double thumbH = thumbHeight(trackH, maxScroll, minThumbH);
        return trackY + (trackH - thumbH) * ratio(maxScroll);
    }

    public boolean isDragging() { return dragging; }

    /**
     * Starts a thumb drag. {@code grabOffsetY} is the cursor's distance from
     * the thumb's top at grab time ({@code mouseY - thumbY(...)}) for
     * grab-where-clicked semantics, or {@code thumbHeight(...) / 2} for
     * center-on-cursor semantics — both shipped variants are the same math.
     * Hit-testing is the screen's business (hit zones differ per screen).
     */
    public void beginThumbDrag(double grabOffsetY) {
        dragging = true;
        this.grabOffsetY = grabOffsetY;
    }

    /**
     * Maps an absolute cursor Y to a scroll value and applies it while a
     * drag is active. Bounded lists always track the pointer directly.
     * Exponential lists ease to it unless {@code jumpCurrent} is true.
     */
    public void dragThumb(double mouseY, double trackY, double trackH, double maxScroll,
                          double minThumbH, boolean jumpCurrent) {
        double thumbH = thumbHeight(trackH, maxScroll, minThumbH);
        double thumbTop = mouseY - grabOffsetY;
        double v = (thumbTop - trackY) / Math.max(1.0, trackH - thumbH) * maxScroll;
        if (v < 0) v = 0;
        if (v > maxScroll) v = maxScroll;
        target = v;
        if (jumpCurrent || glide != null) set(v);
    }

    /** Ends a thumb drag (idempotent). */
    public void endThumbDrag() {
        dragging = false;
    }
}
