package com.aurora.client.util;

/** Optional render-state attachment. No world or entity references survive extraction. */
public interface PlayerMotion {
    /** Null for players without a pose. */
    ActionPose aurora$motion();
    ActionPose aurora$ensureMotion();
}
