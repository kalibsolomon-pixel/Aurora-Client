package com.aurora.client.render;

/**
 * Pure frame scheduler for the 3-texture time-sliced Aurora Sky dome cache.
 *
 * <p>Two textures hold completed keyframes ({@code prevSlot} and {@code currSlot}) that the
 * full-screen sky disc crossfades between. The third texture ({@code bakeSlot}) is baked in
 * vertical column slices across frames for the upcoming keyframe, amortizing procedural shader
 * cost over 4-24 frames while bounding the phase gap and freezing per-key filtering inputs.
 */
public final class AuroraSkyDomeSchedule {
    public static final float TWO_PI = (float) (2.0 * Math.PI);
    public static final float MAX_PHASE_GAP = 0.016f;
    public static final float MAX_PHASE_GAP_ULTRA = 0.009f;
    public static final float ADAPTIVE_MAX_PHASE_GAP = 0.064f;
    public static final float MIN_FRAMES_PER_KEY = 9.0f;
    public static final int DOME_HEIGHT = 384;
    public static final int MIN_SLICES = 4;
    public static final int MAX_SLICES = 24;

    public static final class BakeJob {
        public int slot;
        public float phase;
        public float pixelRad;
        public int colStart;
        public int colEnd;
        public boolean clearTarget;

        void set(int slot, float phase, float pixelRad, int colStart, int colEnd, boolean clearTarget) {
            this.slot = slot;
            this.phase = phase;
            this.pixelRad = pixelRad;
            this.colStart = colStart;
            this.colEnd = colEnd;
            this.clearTarget = clearTarget;
        }
    }

    public static final class Plan {
        public boolean valid;
        public int width;
        public int height;
        public int prevSlot;
        public int currSlot;
        public float blend;
        public int bakeCount;
        public final BakeJob bake0 = new BakeJob();
        public final BakeJob bake1 = new BakeJob();
    }

    private final Plan plan = new Plan();
    private boolean initialized;
    private int lastQuality = -1;
    private int lastPalette = -1;
    private float lastGlow = Float.NaN;
    private float lastPixelRad = Float.NaN;
    private float lastPhase = Float.NaN;
    private boolean hasRateSample;
    private float avgFrameDPhase = 0.001f; // ~60 fps at speed 1.0

    private int prevSlot;
    private int currSlot;
    private float prevPhase;
    private float currPhase;
    private float currSpan;

    private int bakeSlot;
    private float bakeTargetPhase;
    private float bakePixelRad;
    private int bakedCols;
    private int sliceCols;
    private boolean bakeActive;

    public static int domeWidth(int qualityIndex) {
        return switch (Math.clamp(qualityIndex, 0, 2)) {
            case 0 -> 2048;
            case 2 -> 6144;
            default -> 4096;
        };
    }

    public static float maxPhaseGap(int qualityIndex) {
        return qualityIndex >= 2 ? MAX_PHASE_GAP_ULTRA : MAX_PHASE_GAP;
    }

    public static float wrapPhase(float phase) {
        float wrapped = phase % TWO_PI;
        return wrapped < 0f ? wrapped + TWO_PI : wrapped;
    }

    public static float forwardDelta(float from, float to) {
        float d = wrapPhase(to) - wrapPhase(from);
        return d < 0f ? d + TWO_PI : d;
    }

    public void invalidate() {
        initialized = false;
        bakeActive = false;
        bakedCols = 0;
        hasRateSample = false;
        avgFrameDPhase = 0.001f;
        lastPhase = Float.NaN;
    }

    /**
     * Advances the dome cache state for the current frame and returns a reused {@link Plan}.
     * Callers must validate/allocate GPU resources first and invoke {@link #invalidate()} if
     * textures were recreated before calling this method.
     */
    public Plan advance(float rawPhase, float glow, int qualityIndex, int paletteIndex,
                        float speed, float pixelRad, boolean skyVisible) {
        int q = Math.clamp(qualityIndex, 0, 2);
        int w = domeWidth(q);
        float maxGap = maxPhaseGap(q);
        float phase = wrapPhase(rawPhase);
        float safePixelRad = Float.isFinite(pixelRad) && pixelRad > 1e-6f ? pixelRad : 0.0013f;

        plan.valid = false;
        plan.width = w;
        plan.height = DOME_HEIGHT;
        plan.bakeCount = 0;

        // Zero glow reduces to the trivial night gradient; skip procedural baking entirely.
        if (glow <= 0f) {
            return plan;
        }

        // Track frame-to-frame phase rate for adaptive slicing and keyframe span budgeting.
        if (Float.isFinite(lastPhase) && speed > 0f) {
            float step = forwardDelta(lastPhase, phase);
            if (step > 1e-6f && step < 0.1f) {
                if (!hasRateSample) {
                    avgFrameDPhase = step;
                    hasRateSample = true;
                } else {
                    // Cap single-frame hitch spikes so a 100-300 ms GC pause doesn't widen the gap for seconds,
                    // while sustained FPS drops still adapt within a few frames.
                    float clamped = Math.min(step, 2.0f * avgFrameDPhase);
                    float alpha = clamped > avgFrameDPhase ? 0.35f : 0.12f;
                    avgFrameDPhase = (1.0f - alpha) * avgFrameDPhase + alpha * clamped;
                }
            }
        }
        lastPhase = phase;

        boolean qualityChanged = q != lastQuality;
        boolean paletteChanged = paletteIndex != lastPalette;
        boolean glowChanged = !Float.isFinite(lastGlow) || Math.abs(glow - lastGlow) > 1e-4f;
        boolean resChanged = !Float.isFinite(lastPixelRad)
                || Math.abs(safePixelRad - lastPixelRad) / Math.max(lastPixelRad, 1e-6f) > 0.15f;

        // Handle invisibility BEFORE any bake-producing branch so looking down never bakes.
        if (!skyVisible) {
            if (!initialized || qualityChanged || paletteChanged || glowChanged) {
                return plan;
            }
            if (prevSlot == currSlot || currSpan <= 1e-6f) {
                plan.blend = 0f;
            } else {
                float delta = forwardDelta(prevPhase, phase);
                // Hold the latest completed keyframe cleanly while hidden; resync when visible again.
                plan.blend = delta > Math.PI ? 0f : Math.clamp(delta / currSpan, 0f, 1f);
            }
            return finishPlan();
        }

        boolean draggingGlow = initialized && glowChanged && !qualityChanged && !paletteChanged && !resChanged;

        if (!initialized || qualityChanged || paletteChanged || glowChanged || resChanged) {
            boolean singleKey = speed <= 0f || draggingGlow;
            coldSync(phase, w, speed, maxGap, safePixelRad, singleKey);
            lastQuality = q;
            lastPalette = paletteIndex;
            lastGlow = glow;
            lastPixelRad = safePixelRad;
            return finishPlan();
        }

        // Frozen drift: zero bakes if current phase is still inside the cached interval;
        // otherwise (e.g. froze while hidden after phase advanced), resync a single keyframe.
        if (speed <= 0f) {
            float delta = forwardDelta(prevPhase, phase);
            boolean nearStart = delta >= TWO_PI - 1e-4f;
            boolean inside = (prevSlot == currSlot || currSpan <= 1e-6f)
                    ? (delta <= 1e-4f || nearStart)
                    : (delta <= currSpan + 1e-4f || nearStart);
            if (!inside) {
                coldSync(phase, w, 0f, maxGap, lastPixelRad, true);
                return finishPlan();
            }
            plan.blend = (prevSlot == currSlot || currSpan <= 1e-6f || nearStart)
                    ? 0f : Math.clamp(delta / currSpan, 0f, 1f);
            return finishPlan();
        }

        // Recovering from a single-key state (e.g., after glow drag or speed 0 -> >0):
        // bake one next key immediately so crossfading begins smoothly on frame 1 with zero stall.
        if (prevSlot == currSlot) {
            float sinceCurr = forwardDelta(currPhase, phase);
            float span = chooseSpan(speed, maxGap);
            if (sinceCurr <= span) {
                int nextSlot = (currSlot + 1) % 3;
                float nextPhase = wrapPhase(currPhase + span);
                emitBake(nextSlot, nextPhase, lastPixelRad, 0, w, true);
                prevSlot = currSlot;
                prevPhase = currPhase;
                currSlot = nextSlot;
                currPhase = nextPhase;
                currSpan = span;
                bakeSlot = 3 - prevSlot - currSlot;
                bakeActive = false;
                bakedCols = 0;
                plan.blend = Math.clamp(sinceCurr / currSpan, 0f, 1f);
            } else {
                coldSync(phase, w, speed, maxGap, lastPixelRad, false);
            }
            return finishPlan();
        }

        float activeSpan = chooseSpan(speed, maxGap);
        float delta = forwardDelta(prevPhase, phase);

        // Large forward jump or backward seek: clean cold resync.
        if (delta > currSpan + 2.0f * activeSpan) {
            coldSync(phase, w, speed, maxGap, lastPixelRad, false);
            return finishPlan();
        }

        // Still inside [prevPhase, currPhase): crossfade and incrementally bake the third slot.
        if (delta < currSpan) {
            plan.blend = currSpan > 1e-6f ? Math.clamp(delta / currSpan, 0f, 1f) : 0f;
            if (!bakeActive) {
                bakeSlot = 3 - prevSlot - currSlot;
                bakeTargetPhase = wrapPhase(currPhase + activeSpan);
                bakePixelRad = lastPixelRad;
                startBake(w, Math.max(0.0005f, currSpan - delta));
            }
            if (bakedCols < w) {
                emitNextSlice(w);
            }
            return finishPlan();
        }

        // Passed currPhase: promote bakeSlot if valid and covering current phase.
        float pastCurr = forwardDelta(currPhase, phase);
        if (bakeActive) {
            float nextSpan = forwardDelta(currPhase, bakeTargetPhase);
            if (pastCurr < nextSpan && nextSpan > 1e-6f && nextSpan < Math.PI) {
                if (bakedCols < w) {
                    emitBake(bakeSlot, bakeTargetPhase, bakePixelRad, bakedCols, w, bakedCols == 0);
                    bakedCols = w;
                }
                int oldPrev = prevSlot;
                prevSlot = currSlot;
                prevPhase = currPhase;
                currSlot = bakeSlot;
                currPhase = bakeTargetPhase;
                currSpan = nextSpan;
                bakeSlot = oldPrev;
                bakeActive = false;
                bakedCols = 0;
                plan.blend = currSpan > 1e-6f ? Math.clamp(pastCurr / currSpan, 0f, 1f) : 0f;
                return finishPlan();
            }
        }

        // Moderate forward overshoot past currPhase (e.g. a hitch right after promotion):
        // reuse currSlot as prevSlot and bake only ONE upcoming keyframe instead of two.
        if (pastCurr < activeSpan) {
            int nextSlot = 3 - prevSlot - currSlot;
            float nextPhase = wrapPhase(currPhase + activeSpan);
            emitBake(nextSlot, nextPhase, lastPixelRad, 0, w, true);
            prevSlot = currSlot;
            prevPhase = currPhase;
            currSlot = nextSlot;
            currPhase = nextPhase;
            currSpan = activeSpan;
            bakeSlot = 3 - prevSlot - currSlot;
            bakeActive = false;
            bakedCols = 0;
            plan.blend = Math.clamp(pastCurr / currSpan, 0f, 1f);
            return finishPlan();
        }

        // Jumped past bakeTargetPhase (e.g., long pause or returning from hidden sky): resync.
        coldSync(phase, w, speed, maxGap, lastPixelRad, false);
        return finishPlan();
    }

    private void coldSync(float phase, int width, float speed, float maxGap,
                          float pixelRad, boolean singleKey) {
        initialized = true;
        bakeActive = false;
        bakedCols = 0;
        if (singleKey) {
            prevSlot = 0;
            currSlot = 0;
            prevPhase = phase;
            currPhase = phase;
            currSpan = 0f;
            bakeSlot = 1;
            emitBake(0, phase, pixelRad, 0, width, true);
            plan.blend = 0f;
        } else {
            float span = chooseSpan(speed, maxGap);
            prevSlot = 0;
            currSlot = 1;
            bakeSlot = 2;
            prevPhase = phase;
            currPhase = wrapPhase(phase + span);
            currSpan = span;
            emitBake(0, prevPhase, pixelRad, 0, width, true);
            emitBake(1, currPhase, pixelRad, 0, width, true);
            plan.blend = 0f;
        }
    }

    private float chooseSpan(float speed, float maxGap) {
        float nominal = Math.min(maxGap, Math.max(0.004f, speed * maxGap));
        // Keep at least ~MIN_FRAMES_PER_KEY frames per keyframe so low FPS + high speed stays within GPU budget.
        float budgetFloor = Math.min(ADAPTIVE_MAX_PHASE_GAP, avgFrameDPhase * MIN_FRAMES_PER_KEY);
        return Math.max(nominal, budgetFloor);
    }

    private void startBake(int width, float remainingSpan) {
        // Spread work across ~85% of the remaining interval (leaving a cushion before promotion).
        float estFrames = remainingSpan / Math.max(avgFrameDPhase, 1e-5f) + 1.0f;
        int slices = Math.clamp(Math.round(estFrames * 0.85f), MIN_SLICES, MAX_SLICES);
        sliceCols = Math.max(1, (width + slices - 1) / slices);
        bakedCols = 0;
        bakeActive = true;
    }

    private void emitNextSlice(int width) {
        int start = bakedCols;
        int end = Math.min(width, start + sliceCols);
        emitBake(bakeSlot, bakeTargetPhase, bakePixelRad, start, end, start == 0);
        bakedCols = end;
    }

    private void emitBake(int slot, float phase, float pixelRad, int colStart, int colEnd, boolean clear) {
        if (plan.bakeCount == 0) {
            plan.bake0.set(slot, phase, pixelRad, colStart, colEnd, clear);
            plan.bakeCount = 1;
        } else {
            plan.bake1.set(slot, phase, pixelRad, colStart, colEnd, clear);
            plan.bakeCount = 2;
        }
    }

    private Plan finishPlan() {
        plan.valid = true;
        plan.prevSlot = prevSlot;
        plan.currSlot = currSlot;
        return plan;
    }
}
