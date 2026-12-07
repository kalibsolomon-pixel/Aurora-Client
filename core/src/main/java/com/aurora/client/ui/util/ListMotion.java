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

        Entry(float initX, float initY) {
            this.x = new DampedSpring(Motion.SPRING_REFLOW, initX);
            this.y = new DampedSpring(Motion.SPRING_REFLOW, initY);
        }
    }

    private final Map<Object, Entry> reflow = new HashMap<>();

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
        double elapsedMs = (nowNs - staggerStartNs) / 1_000_000.0 - index * (double) Motion.STAGGER_STEP_MS;
        if (elapsedMs <= 0.0) return 0f;
        if (elapsedMs >= Motion.STAGGER_ITEM_MS) {
            if (index == Motion.STAGGER_MAX_ITEMS - 1) staggerActive = false;
            return 1f;
        }
        return (float) CubicBezier.EASE_OUT.at(elapsedMs / (double) Motion.STAGGER_ITEM_MS);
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
