package com.aurora.client.feature.impl;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.feature.Feature;
import com.aurora.client.util.AuroraKey;
import com.aurora.client.util.AuroraKeybinds;
import com.aurora.client.worldmap.WaypointBlocks;
import com.aurora.client.worldmap.MapIdentity;
import com.aurora.client.worldmap.MapTransform;
import com.aurora.client.worldmap.WaypointQuery;
import com.aurora.client.worldmap.WaypointStore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Owns the user-managed waypoint list and the death-waypoint auto-drop.
 *
 * <p>{@link MapIdentity} supplies the current scope. {@link WaypointStore} keeps
 * each world's waypoints and destination consistent. This feature detects
 * deaths, queues saves and supplies nearby markers to the renderer.
 *
 * <p>Death detection uses a simple falling-edge on
 * {@link LocalPlayer#isDeadOrDying()}. The player's last known living
 * block position is remembered so that, on the death frame, the waypoint
 * is dropped exactly where the player stood instead of wherever the
 * client thinks they are after the death tick (which is usually the
 * same, but the explicit cache costs nothing).
 */
public class WaypointFeature implements Feature {
    public static final String ID = "waypoints";

    private static final DateTimeFormatter HHMM =
            DateTimeFormatter.ofPattern("HH:mm");

    private static WaypointFeature instance;
    public static WaypointFeature get() { return instance; }

    private boolean wasAlive = true;
    private boolean hasLastLiving;
    private int lastLivingX, lastLivingY, lastLivingZ;
    private String   lastLivingDim = "minecraft:overworld";
    private Object lastDimKey;
    private String lastDimStr = "minecraft:overworld";
    private String lastScope;
    private Object lastLevel;
    private List<Waypoint> nearby = List.of();
    private List<Waypoint> normalizedList;
    private long revision;
    private int visibilityFingerprint;
    private long lastQueryRevision = -1L;
    private List<Waypoint> lastQuerySource;
    private int lastQuerySourceSize = -1;
    private String lastQueryDim;
    private String lastQueryNav;
    private double lastQueryX = Double.NaN, lastQueryZ = Double.NaN;
    private int lastQueryMaxDist = -1, lastQueryMaxVis = -1;
    public long revision() { return revision; }
    public List<Waypoint> nearbyWaypoints() { return nearby; }

    private String dimensionString(Minecraft client) {
        Object dim = client.level.dimension();
        if (dim == lastDimKey) return lastDimStr;
        lastDimKey = dim;
        lastDimStr = client.level.dimension().identifier().toString();
        return lastDimStr;
    }

    private net.minecraft.client.KeyMapping dropMapping, managerMapping;
    private boolean mappingsResolved;
    private WaypointBlocks.Capture capture;

    public Waypoint preview() { return capture == null ? null : capture.preview(); }

    @Override public String id() { return ID; }

    @Override
    public void onRegister() { instance = this; }

    @Override
    public void onTick(Minecraft client) {
        if (client == null) return;
        AuroraConfig cfg = AuroraConfig.get();
        int hiddenHash = (cfg.waypointHiddenGroups == null || cfg.waypointHiddenGroups.isEmpty())
                ? 0 : cfg.waypointHiddenGroups.hashCode();
        int fingerprint = 31 * (31 * cfg.waypointMaxVisible + cfg.waypointMaxDistance) + hiddenHash;
        if (fingerprint != visibilityFingerprint) { visibilityFingerprint = fingerprint; revision++; }

        if (!mappingsResolved) {
            dropMapping = AuroraKeybinds.mapping("key.aurora.waypoint_drop");
            managerMapping = AuroraKeybinds.mapping("key.aurora.waypoint_manager");
            mappingsResolved = dropMapping != null && managerMapping != null;
        }

        boolean dropPressed = AuroraKeybinds.consumePress(dropMapping);

        // Manager-open keybind. Only fires when no other screen is
        // currently open so it can't steal focus from chat / inventory.
        if (AuroraKeybinds.consumePress(managerMapping) && com.aurora.client.adapter.NativeUi.screen(client) == null && client.player != null) {
            com.aurora.client.adapter.NativeUi.setScreen(client, new com.aurora.client.screen.WaypointManagerScreen(null));
        }

        LocalPlayer p = client.player;
        String scope = scopeKey();
        if (!java.util.Objects.equals(scope, lastScope) || lastLevel != client.level) {
            capture = null;
            wasAlive = true; hasLastLiving = false; lastScope = scope;
            lastLevel = client.level;
            normalizedList = null; revision++;
            lastQueryRevision = -1L;
        }
        if (p == null || client.level == null || scope == null) {
            capture = null;
            wasAlive = true; hasLastLiving = false; nearby = List.of(); lastQueryRevision = -1L; return;
        }

        String dim = dimensionString(client);
        boolean aliveNow = !p.isDeadOrDying();

        if (!aliveNow || com.aurora.client.adapter.NativeUi.screen(client) != null) capture = null;
        else if (dropPressed || capture != null) {
            if (!cfg.waypointMultiBlockDrop) {
                capture = null;
                if (dropPressed) dropAtPlayer("Waypoint", 0xFFFFAA00, false);
            } else {
                boolean held = AuroraKey.isDown(cfg.waypointDropKey);
                BlockPos block = cfg.waypointPaintCrosshair ? aimedBlock(client) : p.blockPosition().below();
                if (capture == null) capture = new WaypointBlocks.Capture(dim);
                if (block != null && (held || dropPressed)) capture.visit(block.getX(), block.getY(), block.getZ());
                if (!held) {
                    Waypoint finished = capture.finish(cfg.waypointDisplay);
                    if (finished != null) addWaypoint(finished);
                    capture = null;
                }
            }
        }

        if (aliveNow) {
            // Cache the last-known living spot so a death-frame drop uses
            // exactly the tile the player was standing on at end-of-tick.
            // Store the block the player is standing on top of (Y-1) so
            // death-respawn waypoints mark the floor rather than the
            // empty tile that holds the player's feet.
            BlockPos bp = p.blockPosition();
            lastLivingX = bp.getX();
            lastLivingY = bp.getY() - 1;
            lastLivingZ = bp.getZ();
            hasLastLiving = true;
            lastLivingDim = dim;
        }

        // Falling edge — just died this tick.
        if (wasAlive && !aliveNow && cfg.deathWaypointEnabled) {
            dropDeathWaypoint(cfg);
        }

        wasAlive = aliveNow;

        if (!cfg.waypointsEnabled && !(cfg.minimapEnabled && cfg.minimapShowWaypoints)) {
            if (!nearby.isEmpty()) nearby = List.of();
            lastQueryRevision = -1L;
            return;
        }

        List<Waypoint> source = currentWorldWaypoints();
        if (source.isEmpty()) {
            if (!nearby.isEmpty()) nearby = List.of();
            lastQueryRevision = -1L;
            return;
        }
        String navId = navigationId();
        int maxDist = MapTransform.bounded(cfg.waypointMaxDistance, 16, 30_000_000);
        int maxVis = cfg.waypointMaxVisible;
        double px = p.getX(), pz = p.getZ();
        if (lastQueryRevision == revision && lastQuerySource == source && lastQuerySourceSize == source.size()
                && lastQueryDim == dim && java.util.Objects.equals(lastQueryNav, navId)
                && lastQueryX == px && lastQueryZ == pz
                && lastQueryMaxDist == maxDist && lastQueryMaxVis == maxVis) {
            return;
        }
        nearby = WaypointQuery.select(source, dim, cfg.waypointHiddenGroups, navId, px, pz, maxDist, maxVis);
        lastQueryRevision = revision;
        lastQuerySource = source;
        lastQuerySourceSize = source.size();
        lastQueryDim = dim;
        lastQueryNav = navId;
        lastQueryX = px;
        lastQueryZ = pz;
        lastQueryMaxDist = maxDist;
        lastQueryMaxVis = maxVis;
    }

    private static BlockPos aimedBlock(Minecraft client) {
        return client.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                ? hit.getBlockPos() : null;
    }

    // ===== Public API used by the manager screen / keybind =====

    /**
     * Drops a waypoint on the block the local player is standing on top
     * of (one tile below {@link net.minecraft.world.entity.Entity#blockPosition}),
     * not the tile occupied by the player's feet — this matches what
     * users mean when they say "mark this spot".
     */
    public Waypoint dropAtPlayer(String name, int color, boolean death) {
        return dropAtPlayer(name, color, death, "");
    }

    public Waypoint dropAtPlayer(String name, int color, boolean death, String group) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) return null;
        BlockPos pos = mc.player.blockPosition().below();
        String dim = mc.level.dimension().identifier().toString();
        Waypoint w = new Waypoint(name, pos.getX(), pos.getY(), pos.getZ(), dim, color);
        w.death = death;
        w.group = group;
        addWaypoint(w);
        return w;
    }

    public void addWaypoint(Waypoint w) {
        addWaypoint(w, false);
    }

    /** A map-created marker and its destination are one edit and one save. */
    public void addWaypoint(Waypoint w, boolean navigate) {
        String scope = scopeKey();
        if (w == null || scope == null) return;
        var cfg = AuroraConfig.get();
        w.id = java.util.UUID.randomUUID().toString();
        WaypointStore.list(cfg, scope, true).add(w);
        if (navigate) WaypointStore.navigate(cfg, scope, w);
        touch();
    }

    public void remove(Waypoint w) {
        if (WaypointStore.remove(AuroraConfig.get(), scopeKey(), w)) touch();
    }

    /** Persist after an in-place edit (rename / recolor / move). */
    public void touch() { revision++; AuroraConfig.save(); }

    public static String scopeKey() {
        MapIdentity identity = MapIdentity.current();
        return identity == null ? null : identity.key();
    }

    public String navigationId() {
        var map = AuroraConfig.get().waypointNavigationByWorld;
        return map == null ? null : map.get(scopeKey());
    }

    public void navigateTo(Waypoint waypoint) {
        if (WaypointStore.navigate(AuroraConfig.get(), scopeKey(), waypoint)) touch();
    }

    /** User-requested copy from an ambiguous old display-name bucket. Original retained. */
    public int importLegacy() {
        MapIdentity identity = MapIdentity.current();
        if (identity == null) return 0;
        var old = AuroraConfig.get().waypointsByWorld.get(identity.legacyScope());
        if (old == null) return 0;
        List<Waypoint> target = WaypointStore.list(AuroraConfig.get(), identity.key(), true);
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Waypoint w : target) if (w != null) ids.add(w.id);
        int count = 0;
        com.google.gson.Gson gson = new com.google.gson.Gson();
        for (int index = 0; index < old.size(); index++) {
            Waypoint original = old.get(index);
            if (original == null) continue;
            // Deterministic legacy ID makes repeating the copy idempotent, including old files without IDs.
            String id = java.util.UUID.nameUUIDFromBytes((identity.legacyScope() + "|" +
                    index + "|" + original.name + "|" + original.createdAtMs)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
            if (!ids.add(id)) continue;
            Waypoint copy = gson.fromJson(gson.toJson(original), Waypoint.class);
            copy.id = id; target.add(copy); count++;
        }
        if (count > 0) { normalizedList = null; touch(); }
        return count;
    }

    /**
     * Returns a live view of the current world's waypoint list — mutations
     * by the manager screen are reflected without any further plumbing.
     * Never null. Empty list when there is no world loaded.
     */
    public List<Waypoint> currentWorldWaypoints() {
        var cfg = AuroraConfig.get();
        String scope = scopeKey();
        List<Waypoint> list = WaypointStore.list(cfg, scope, false);
        if (list == null) {
            if (normalizedList != null) { normalizedList = null; revision++; }
            if (scope != null && cfg.waypointNavigationByWorld != null
                    && cfg.waypointNavigationByWorld.containsKey(scope) && WaypointStore.navigate(cfg, scope, null)) touch();
            return List.of();
        }
        if (normalizedList != list) {
            normalizedList = list;
            if (WaypointStore.repair(cfg, scope, list)) touch();
            else revision++;
        }
        return list;
    }

    // ===== Internals =====

    private void dropDeathWaypoint(AuroraConfig cfg) {
        String scope = scopeKey();
        if (!hasLastLiving || scope == null) return;
        String dim = lastLivingDim != null ? lastLivingDim : "minecraft:overworld";
        String label = "Death @ " + LocalTime.now().format(HHMM);
        WaypointStore.recordDeath(cfg, scope, new Waypoint(label, lastLivingX, lastLivingY,
                lastLivingZ, dim, cfg.deathWaypointColor));
        touch();
    }
}
