package com.aurora.client.ui.util;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * List entrance stagger and search/layout reflow motion (design language §9).
 *
 * <ul>
 *   <li><b>Stagger</b>: the first {@link Motion#STAGGER_MAX_ITEMS} (8) visible
 *       items settle in {@link Motion#STAGGER_STEP_MS} (20 ms) apart over
 *       {@link Motion#STAGGER_ITEM_MS} (180 ms); items at index ≥ 8 appear
 *       immediately with zero lag.</li>
 *   <li><b>Reflow</b>: tracks each item's unscrolled layout coordinates
 *       {@code (x, y)} with a {@link DampedSpring} pair
 *       ({@link Motion#SPRING_REFLOW}). Because coordinates are unscrolled,
 *       normal scrolling never lags cards, while search filtering or grid↔list
 *       switches smoothly glide surviving cards to their new slots.</li>
 * </ul>
 */
public final class ListMotion {

    private long staggerStartNs;
    private boolean staggerActive;

    private static final class Entry {
        final DampedSpring x;
        final DampedSpring y;
        final DampedSpring w;
        final DampedSpring h;
        boolean sized;
        /** The spec this entry's springs use now, and a one-glide override (a dropped card). */
        Motion.SpringSpec applied = Motion.SPRING_REFLOW, override;

        void use(Motion.SpringSpec spec) {
            if (applied == spec) return;
            applied = spec;
            x.spec(spec); y.spec(spec); w.spec(spec); h.spec(spec);
        }

        Entry(float initX, float initY) {
            this.x = new DampedSpring(Motion.SPRING_REFLOW, initX);
            this.y = new DampedSpring(Motion.SPRING_REFLOW, initY);
            this.w = new DampedSpring(Motion.SPRING_REFLOW, 0f);
            this.h = new DampedSpring(Motion.SPRING_REFLOW, 0f);
        }

        Entry(float initX, float initY, float initW, float initH) {
            this.x = new DampedSpring(Motion.SPRING_REFLOW, initX);
            this.y = new DampedSpring(Motion.SPRING_REFLOW, initY);
            this.w = new DampedSpring(Motion.SPRING_REFLOW, initW);
            this.h = new DampedSpring(Motion.SPRING_REFLOW, initH);
            this.sized = true;
        }
    }

    private final Map<Object, Entry> reflow = new HashMap<>();
    /** The spring feel for every reflow glide: {@link Motion#SPRING_REFLOW}, or another while a mode wants it. */
    private Motion.SpringSpec reflowSpec = Motion.SPRING_REFLOW;

    /**
     * Sets the spring every tracked item reflows with from now on (arranging cards uses the
     * brisker {@link Motion#SPRING_PART}). Items in flight keep their position and velocity.
     */
    public void reflowSpec(Motion.SpringSpec spec) {
        reflowSpec = spec;
    }

    /** Starts an entrance stagger wave at {@code nowNs}. */
    public void beginStagger(long nowNs) {
        this.staggerStartNs = nowNs;
        this.staggerActive = true;
    }

    /** Stops any active stagger wave. */
    public void clearStagger() {
        this.staggerActive = false;
    }

    /**
     * Eased entrance progress in {@code [0, 1]} for item {@code index}.
     * Always {@code 1f} when {@code reducedMotion} is enabled, when
     * {@code index >= Motion.STAGGER_MAX_ITEMS}, or after the wave completes.
     */
    public float staggerProgress(int index, long nowNs, boolean reducedMotion) {
        if (!staggerActive || reducedMotion || index < 0 || index >= Motion.STAGGER_MAX_ITEMS) {
            return 1f;
        }
        double scale = Motion.durationScale();
        if (scale <= 0.0) {
            staggerActive = false;
            return 1f;
        }
        double stepMs = Motion.STAGGER_STEP_MS * scale;
        double itemMs = Motion.STAGGER_ITEM_MS * scale;
        double elapsedMs = (nowNs - staggerStartNs) / 1_000_000.0 - index * stepMs;
        if (elapsedMs <= 0.0) return 0f;
        if (elapsedMs >= itemMs) {
            if (index == Motion.STAGGER_MAX_ITEMS - 1) staggerActive = false;
            return 1f;
        }
        return (float) CubicBezier.EASE_OUT.at(elapsedMs / itemMs);
    }

    /** Vertical slide offset (GUI px) for item {@code index} during entrance stagger. */
    public float staggerOffsetY(int index, long nowNs, boolean reducedMotion) {
        float p = staggerProgress(index, nowNs, reducedMotion);
        return p >= 1f ? 0f : Motion.STAGGER_SLIDE_PX * (1f - p);
    }

    /**
     * Advances the reflow springs for {@code key} toward unscrolled layout
     * coordinates {@code (targetX, targetY)} and returns the horizontal/vertical
     * delta {@code (animated - target)} in {@code outDelta[0..1]}.
     *
     * <p>Zero per-frame allocation on steady keys: the caller passes a reusable
     * 2-element scratch array. First-seen keys and {@code reducedMotion} snap
     * directly to target so delta is {@code (0, 0)}.
     */
    public void reflowDelta(Object key, float targetX, float targetY, long nowNs, boolean reducedMotion, float[] outDelta) {
        Entry entry = reflow.get(key);
        if (entry == null) {
            entry = new Entry(targetX, targetY);
            reflow.put(key, entry);
            entry.x.update(targetX, nowNs, true);
            entry.y.update(targetY, nowNs, true);
            outDelta[0] = 0f;
            outDelta[1] = 0f;
            return;
        }
        float ax = entry.x.update(targetX, nowNs, reducedMotion);
        float ay = entry.y.update(targetY, nowNs, reducedMotion);
        outDelta[0] = ax - targetX;
        outDelta[1] = ay - targetY;
    }

    /**
     * Advances 4-axis reflow springs {@code (x, y, w, h)} toward the target
     * unscrolled layout rectangle and writes the animated rectangle into
     * {@code outRect[0..3]} ({@code x, y, w, h}).
     *
     * <p>Zero per-frame allocation on steady keys. First-seen keys and
     * {@code reducedMotion} snap directly to the target rectangle.
     */
    public void reflowRect(Object key, float targetX, float targetY, float targetW, float targetH,
                           long nowNs, boolean reducedMotion, float[] outRect) {
        Entry entry = reflow.get(key);
        if (entry == null) {
            entry = new Entry(targetX, targetY, targetW, targetH);
            reflow.put(key, entry);
            entry.x.update(targetX, nowNs, true);
            entry.y.update(targetY, nowNs, true);
            entry.w.update(targetW, nowNs, true);
            entry.h.update(targetH, nowNs, true);
            outRect[0] = targetX;
            outRect[1] = targetY;
            outRect[2] = targetW;
            outRect[3] = targetH;
            return;
        }
        entry.use(entry.override != null ? entry.override : reflowSpec);
        if (!entry.sized) {
            entry.w.snap(targetW);
            entry.h.snap(targetH);
            entry.w.update(targetW, nowNs, true);
            entry.h.update(targetH, nowNs, true);
            entry.sized = true;
        }
        outRect[0] = entry.x.update(targetX, nowNs, reducedMotion);
        outRect[1] = entry.y.update(targetY, nowNs, reducedMotion);
        outRect[2] = entry.w.update(targetW, nowNs, reducedMotion);
        outRect[3] = entry.h.update(targetH, nowNs, reducedMotion);
        if (entry.override != null && entry.x.isSettled() && entry.y.isSettled()) entry.override = null;
    }

    /**
     * Rebases every tracked item's unscrolled Y coordinate by {@code deltaY}
     * (e.g. when switching between grid and list layouts anchors the scroll
     * position to the top visible card). Visual screen positions stay continuous.
     */
    public void shiftY(float deltaY) {
        if (deltaY == 0f || reflow.isEmpty()) return;
        for (Entry entry : reflow.values()) {
            entry.y.shift(deltaY);
        }
    }

    /**
     * When a tracked item's previous animated Y sits completely outside the
     * visible band {@code [minY, maxY]} while its new target enters the band,
     * clamps its starting Y to just past the nearer viewport edge so entering
     * cards glide cleanly from the edge instead of streaking across the panel.
     */
    public void clampOffscreenOrigin(Object key, float targetY, float targetH, float minY, float maxY) {
        Entry entry = reflow.get(key);
        if (entry == null) return;
        boolean targetVisible = targetY + targetH > minY && targetY < maxY;
        if (!targetVisible) return;
        float curY = entry.y.value();
        float curH = entry.sized ? entry.h.value() : targetH;
        if (curY + curH < minY - targetH) {
            entry.y.snap(minY - targetH);
        } else if (curY > maxY + targetH) {
            entry.y.snap(maxY + targetH);
        }
    }

    /**
     * Pins a tracked item's unscrolled position to {@code (x, y)} at rest, so its next
     * reflow glides from there on {@code glide} until it settles (a dragged card, released,
     * lands in its slot on {@link Motion#SPRING_DROP}).
     */
    public void place(Object key, float x, float y, Motion.SpringSpec glide) {
        Entry entry = reflow.get(key);
        if (entry == null) return;
        entry.x.snap(x);
        entry.y.snap(y);
        entry.override = glide;
    }

    /** Snaps all tracked items to their next target on the next sample (e.g. window resize). */
    public void clearReflow() {
        reflow.clear();
    }

    /** Drops reflow entries whose keys are no longer in {@code liveKeys}. */
    public void retainReflowKeys(Set<?> liveKeys) {
        if (reflow.isEmpty()) return;
        Iterator<Object> it = reflow.keySet().iterator();
        while (it.hasNext()) {
            if (!liveKeys.contains(it.next())) it.remove();
        }
    }

    /** Number of currently tracked reflow entries. */
    public int trackedCount() {
        return reflow.size();
    }
}
