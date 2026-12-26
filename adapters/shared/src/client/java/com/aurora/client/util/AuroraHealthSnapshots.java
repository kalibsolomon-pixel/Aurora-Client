package com.aurora.client.util;

import net.minecraft.client.renderer.entity.state.EntityRenderState;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Per-entity-render-state snapshots of health data, captured by Aurora's
 * extractRenderState mixin so the render hook can label health on any
 * {@link net.minecraft.world.entity.LivingEntity} without needing access
 * to the live entity reference inside the (post-1.21.5) state-only render
 * path.
 *
 * <p>Backed by a {@link WeakHashMap} so retired render states age out as
 * the renderer releases them. The map is read on the render thread only;
 * synchronizing on {@link #MAP} is defensive against Fabric API hooks that
 * may touch it from other threads.
 */
public final class AuroraHealthSnapshots {

    public static final class Snapshot {
        public final float health;
        public final float maxHealth;
        public final float absorption;
        public final UUID uuid;
        /** In its hurt animation: vanilla blinks a rise in health only then. */
        public final boolean hurt;
        /** Fully frozen in powder snow: vanilla draws frozen hearts. */
        public final boolean frozen;

        public Snapshot(float health, float maxHealth, float absorption, UUID uuid, boolean hurt, boolean frozen) {
            this.health = health;
            this.maxHealth = maxHealth;
            this.absorption = absorption;
            this.uuid = uuid;
            this.hurt = hurt;
            this.frozen = frozen;
        }
    }

    private static final Map<EntityRenderState, Snapshot> MAP = new WeakHashMap<>();
    private static volatile boolean hasEntries;
    /** Bounded per-UUID reuse cache so steady-health entities reuse their immutable Snapshot across frames. */
    private static final int BY_UUID_CAP = 512;
    private static final Map<UUID, Snapshot> BY_UUID = new HashMap<>(64);

    private AuroraHealthSnapshots() {}

    public static void put(EntityRenderState state, Snapshot snap) {
        if (state == null || snap == null) return;
        synchronized (MAP) {
            MAP.put(state, snap);
            hasEntries = true;
        }
    }

    /** Clears any prior snapshot for a reused/pooled render state when health indicators are skipped. */
    public static void clear(EntityRenderState state) {
        if (!hasEntries || state == null) return;
        synchronized (MAP) {
            MAP.remove(state);
            if (MAP.isEmpty()) hasEntries = false;
        }
    }

    /** True while at least one render-state health snapshot is currently stored. */
    public static boolean hasEntries() {
        return hasEntries;
    }

    /** Captures health data for {@code state}, reusing the entity's immutable Snapshot when values are unchanged. */
    public static Snapshot capture(EntityRenderState state, float health, float maxHealth, float absorption,
                                   UUID uuid, boolean hurt, boolean frozen) {
        if (state == null) return null;
        synchronized (MAP) {
            Snapshot cached = uuid != null ? BY_UUID.get(uuid) : null;
            Snapshot snap;
            if (cached != null && cached.health == health && cached.maxHealth == maxHealth
                    && cached.absorption == absorption && cached.hurt == hurt && cached.frozen == frozen) {
                snap = cached;
            } else {
                snap = new Snapshot(health, maxHealth, absorption, uuid, hurt, frozen);
                if (uuid != null) {
                    if (BY_UUID.size() >= BY_UUID_CAP) BY_UUID.clear();
                    BY_UUID.put(uuid, snap);
                }
            }
            MAP.put(state, snap);
            hasEntries = true;
            return snap;
        }
    }

    public static Snapshot get(EntityRenderState state) {
        if (state == null) return null;
        synchronized (MAP) {
            return MAP.get(state);
        }
    }
}
