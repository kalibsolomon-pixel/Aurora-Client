package com.aurora.client.feature.impl;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.Feature;
import com.aurora.client.util.WorldScope;
import net.minecraft.client.Minecraft;

/**
 * Accumulates real wall-clock time spent in-world. Two counters are
 * maintained simultaneously:
 * <ul>
 *   <li>A global total ({@link AuroraConfig#playtimeTotalMs}).</li>
 *   <li>A per-scope map ({@link AuroraConfig#playtimePerWorld}) keyed
 *       by {@link WorldScope#current()} so each server / SP world tracks
 *       its own time.</li>
 * </ul>
 *
 * <p>Time advances only when {@code mc.level != null} and the game is
 * not paused — pause menus, the title screen, and dimension transitions
 * never count against playtime.
 *
 * <p>Persistence: the counters ride along with every config save and the
 * {@code Aurora-ConfigSave} shutdown hook. Saving serializes the whole
 * config on the client thread (a few ms before the JIT warms it), so the
 * tracker adds only two saves of its own: once when you leave a world, and
 * every 60 s while the Info HUD's Playtime row is shown, unless another save
 * went out in that minute. With the row hidden a crash can lose the current
 * session's time, never earlier sessions'.
 */
public class PlaytimeFeature implements Feature {
    public static final String ID = "playtime";

    /** Last wall-clock millis we accounted for; sentinel until first tick. */
    private long lastWallMs = -1L;
    /** Wall-clock millis of the last counted delta; compared with the last save. */
    private long lastCountedMs = 0L;
    /** Wall-clock millis of this tracker's own last save, so a failed save is not retried every tick. */
    private long lastAutoSaveMs = 0L;
    /** How often to flush the running counters to disk while the row is shown. */
    private static final long AUTOSAVE_INTERVAL_MS = 60_000L;

    @Override public String id() { return ID; }

    @Override
    public void onTick(Minecraft client) {
        long now = System.currentTimeMillis();

        if (client == null || client.level == null) {
            // Leaving a world is the cheap moment to persist the session.
            if (lastCountedMs > AuroraConfig.lastSaveMs()) {
                lastCountedMs = 0L;
                AuroraConfig.save();
            }
            lastWallMs = -1L;
            return;
        }

        // Reset baseline whenever play is paused — we don't want the gap
        // between pause and resume to land in either world's bucket.
        if (client.isPaused()) {
            lastWallMs = -1L;
            return;
        }

        if (lastWallMs < 0L) {
            lastWallMs = now;
            return;
        }

        long delta = now - lastWallMs;
        lastWallMs = now;
        // Guard against a stale baseline (e.g. system sleep) — anything
        // longer than 5s clearly isn't real play, drop it.
        if (delta <= 0L || delta > 5_000L) return;

        AuroraConfig cfg = AuroraConfig.get();
        cfg.playtimeTotalMs += delta;

        String scope = WorldScope.current();
        if (!"none".equals(scope)) {
            cfg.playtimePerWorld.merge(scope, delta, Long::sum);
        }
        lastCountedMs = now;

        if (cfg.infoShowPlaytime
                && now - Math.max(lastAutoSaveMs, AuroraConfig.lastSaveMs()) >= AUTOSAVE_INTERVAL_MS) {
            lastAutoSaveMs = now;
            AuroraConfig.save();
        }
    }
}
