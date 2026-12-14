package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.MemoryNative;
import com.aurora.client.mixin.memory.PlayerInfoUpdatePacketAccessor;
import com.mojang.datafixers.util.Pair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.RemoteChatSession;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The packets Memory builds itself (ADR 0012), on the client thread once per tick:
 *
 * <ul>
 *   <li>A keyframe every {@link #KEYFRAME_INTERVAL_MS}: the retained login and
 *       world state, weather, the tab list and every entity in one tick, then
 *       every loaded chunk a few at a time: {@link #CHUNK_BUDGET_NANOS} per
 *       tick, or more only when that would not finish the keyframe within
 *       {@link #KEYFRAME_SPREAD_TICKS} (very large render distances), so no
 *       frame stalls.</li>
 *   <li>The local player, whom the server sends nothing about: a spawn after
 *       each keyframe, then movement, head turns, swings, equipment and pose.</li>
 * </ul>
 */
public final class MemoryCapture {
    static final long KEYFRAME_INTERVAL_MS = 30_000;
    /** Chunk work per tick: keeps keyframe-window p95 close to steady play without stalling frames. */
    private static final long CHUNK_BUDGET_NANOS = 120_000;
    /** Only while waiting for Record or Resume. Periodic buffer snapshots keep their normal budget. */
    private static final long START_BUDGET_NANOS = 750_000;
    /** A keyframe's chunks are spread over at most this many ticks (20 s), safely inside the 30 s interval. */
    private static final int KEYFRAME_SPREAD_TICKS = 400;
    private static final int MAX_CHUNKS = 4_225;
    private static final EquipmentSlot[] EQUIPMENT_SLOTS = EquipmentSlot.values();
    private static final net.minecraft.world.scores.DisplaySlot[] DISPLAY_SLOTS = net.minecraft.world.scores.DisplaySlot.values();
    private static final EnumSet<ClientboundPlayerInfoUpdatePacket.Action> INFO_ACTIONS = EnumSet.of(
            ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_HAT,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LIST_ORDER);

    /** Packed {@link ChunkPos#asLong(int, int)} queue for the keyframe in progress (zero per-chunk boxing). */
    private static long[] pendingChunks;
    private static int pendingHead;
    private static int pendingTail;
    /** Entity ID queue drained across ticks during keyframe construction so busy lobbies never spike tick 0. */
    private static int[] pendingEntities;
    private static int pendingEntityHead;
    private static int pendingEntityTail;
    /** Set from whichever thread switches protocols; the client thread acts on it. */
    private static volatile boolean resetRequested;
    private static ClientLevel keyframeLevel;
    private static ClientLevel lastObservedLevel;
    private static LocalPlayer lastObservedPlayer;
    private static int keyframeTicks;
    private static boolean recordingKeyframe;
    private static long lastKeyframeMs;

    private static boolean selfSpawned;
    private static double lastX, lastY, lastZ;
    private static float lastYRot, lastXRot, lastHeadRot;
    private static boolean lastOnGround;
    private static int lastPoseSignature;
    private static final ItemStack[] lastEquipment = new ItemStack[EQUIPMENT_SLOTS.length];

    private MemoryCapture() {}

    private static volatile boolean keyframeRequested;

    /** A recording starts or resumes. Only its own complete keyframe can make the recording playable. */
    static void requestKeyframe() {
        keyframeRequested = true;
    }

    /** A quick pause and resume can queue behind the previous manual frame. */
    static boolean waitingForFrame() {
        return keyframeRequested && recordingKeyframe && pendingChunks != null;
    }

    static int preparationPercent() {
        if (pendingTail <= 0 || pendingChunks == null) return 0;
        return Math.min(99, 100 * pendingHead / pendingTail);
    }

    /** A new session or play phase: the next keyframe is a full interval away. */
    static void reset() {
        resetRequested = true;
    }

    /** Immediately releases world/item references when Memory stops. */
    static void stopAndClear() {
        keyframeRequested = false;
        resetRequested = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.isSameThread()) clearClientState();
    }

    /** Immediately releases world/item references when disconnecting from a world. */
    static void onDisconnect() {
        keyframeRequested = false;
        resetRequested = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.isSameThread()) clearClientState();
    }

    private static void clearClientState() {
        pendingChunks = null;
        pendingHead = 0;
        pendingTail = 0;
        pendingEntities = null;
        pendingEntityHead = 0;
        pendingEntityTail = 0;
        keyframeLevel = null;
        lastObservedLevel = null;
        lastObservedPlayer = null;
        selfSpawned = false;
        Arrays.fill(lastEquipment, null);
        MemoryNative.reset();
    }

    private static void applyReset() {
        resetRequested = false;
        clearClientState();
        lastKeyframeMs = MemoryRecorder.now();
    }

    public static void tick(Minecraft mc) {
        if (resetRequested) applyReset();
        if (!MemoryRecorder.playing()) return;
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || mc.getConnection() == null) return;

        // Detect respawn or dimension change: re-spawn the local player immediately so replays
        // never leave the player invisible until the next 30-second keyframe.
        if (lastObservedLevel != null && level != lastObservedLevel) {
            selfSpawned = false;
            Arrays.fill(lastEquipment, null);
            MemoryRecorder.clearClocks();
        } else if (lastObservedPlayer != null && player != lastObservedPlayer) {
            selfSpawned = false;
            Arrays.fill(lastEquipment, null);
        }
        lastObservedLevel = level;
        lastObservedPlayer = player;

        boolean requested = keyframeRequested && MemoryRecording.preparing();
        boolean pending = MemoryRecorder.BUFFER.keyframeInProgress();
        // A periodic snapshot may still have hundreds of chunks left, and a new listener cannot
        // use it. Replace that unfinished snapshot. Never repeatedly interrupt a manual snapshot
        // when someone toggles Pause, or the rolling buffer could be starved of complete frames.
        if (pending && (!requested || recordingKeyframe)) {
            continueKeyframe(level, player);
        } else if ((requested || MemoryRecorder.now() - lastKeyframeMs >= KEYFRAME_INTERVAL_MS)
                && MemoryRecorder.hasLogin()) {
            keyframeRequested = false;
            recordingKeyframe = requested;
            beginKeyframe(mc, level, player);
        }
        localPlayer(player);
    }

    private static void beginKeyframe(Minecraft mc, ClientLevel level, LocalPlayer player) {
        // Keyframes start an interval apart, so a clip starts at most that much before the time asked for.
        lastKeyframeMs = MemoryRecorder.now();
        MemoryRecorder.BUFFER.beginKeyframe(lastKeyframeMs);
        MemoryRecorder.emitRetained(level);
        weather(mc, level);
        tabList(mc.getConnection());
        scoreboard(level.getScoreboard());
        bossBars(mc);
        // Queue entity IDs and spread serialization with chunks across ticks (capped by budget)
        // so crowded PvP lobbies with 200+ entities never spike tick 0.
        pendingEntityHead = 0;
        pendingEntityTail = 0;
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == player) continue;
            if (pendingEntities == null) pendingEntities = new int[128];
            else if (pendingEntityTail == pendingEntities.length) {
                pendingEntities = Arrays.copyOf(pendingEntities, pendingEntities.length * 2);
            }
            pendingEntities[pendingEntityTail++] = entity.getId();
        }
        selfSpawned = false;
        localPlayer(player);

        keyframeLevel = level;
        keyframeTicks = 0;
        ChunkPos center = player.chunkPosition();
        int radius = Math.max(2, mc.options.getEffectiveRenderDistance()) + 1;
        int max = Math.min(MAX_CHUNKS, (2 * radius + 1) * (2 * radius + 1));
        if (pendingChunks == null || pendingChunks.length < max) pendingChunks = new long[max];
        pendingHead = 0;
        pendingTail = 0;
        var chunkSource = level.getChunkSource();
        int cx0 = center.x();
        int cz0 = center.z();
        for (int dx = -radius; dx <= radius && pendingTail < MAX_CHUNKS; dx++) {
            int cx = cx0 + dx;
            for (int dz = -radius; dz <= radius && pendingTail < MAX_CHUNKS; dz++) {
                int cz = cz0 + dz;
                if (chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false) != null) {
                    pendingChunks[pendingTail++] = ((long) cx & 0xFFFFFFFFL) | (((long) cz & 0xFFFFFFFFL) << 32);
                }
            }
        }
        if (pendingEntityHead >= pendingEntityTail && pendingHead >= pendingTail) {
            finishKeyframe();
            keyframeLevel = null;
            pendingChunks = null;
            pendingEntities = null;
        }
        // Entities and chunks start streaming on the next tick so tick 0 never stacks on top of world state.
    }

    private static void finishKeyframe() {
        boolean preparing = MemoryRecording.preparing();
        MemoryRecorder.BUFFER.endKeyframe(MemoryRecorder.now());
        if (preparing && MemoryRecorder.BUFFER.listenerReady()) {
            MemoryRecording.indicate("Recording now");
        }
    }

    private static void continueKeyframe(ClientLevel level, LocalPlayer player) {
        if (level != keyframeLevel || (pendingChunks == null && pendingEntities == null)) {
            // Changed worlds mid-keyframe: the chunks/entities queued belong to the old one.
            MemoryRecorder.BUFFER.abortKeyframe();
            if (MemoryRecording.preparing()) keyframeRequested = true;
            pendingChunks = null;
            pendingHead = 0;
            pendingTail = 0;
            pendingEntities = null;
            pendingEntityHead = 0;
            pendingEntityTail = 0;
            keyframeLevel = null;
            lastKeyframeMs = MemoryRecorder.now();
            return;
        }
        boolean starting = recordingKeyframe && MemoryRecording.preparing();
        long deadline = System.nanoTime() + (starting ? START_BUDGET_NANOS : CHUNK_BUDGET_NANOS);
        int ticksLeft = Math.max(1, KEYFRAME_SPREAD_TICKS - keyframeTicks++);
        // Drain queued entities first (fast per-entity cost, bounded by the shared tick budget).
        if (pendingEntities != null && pendingEntityHead < pendingEntityTail) {
            int entRemaining = pendingEntityTail - pendingEntityHead;
            int entDue = Math.max(4, (int) Math.ceil((double) entRemaining / Math.max(1, ticksLeft / 4)));
            int entDone = 0;
            while (pendingEntityHead < pendingEntityTail && (entDone < entDue || System.nanoTime() < deadline)) {
                Entity e = level.getEntity(pendingEntities[pendingEntityHead++]);
                if (e != null && e != player && !e.isRemoved()) {
                    entity(e);
                    entDone++;
                }
            }
            if (pendingEntityHead >= pendingEntityTail) {
                pendingEntities = null;
                pendingEntityHead = 0;
                pendingEntityTail = 0;
            }
            if (System.nanoTime() >= deadline && pendingHead < pendingTail) {
                return;
            }
        }
        if (pendingChunks != null && pendingHead < pendingTail) {
            // At least the share that still finishes the keyframe in time, whatever the clock says.
            int remaining = pendingTail - pendingHead;
            int due = (int) Math.ceil((double) remaining / ticksLeft);
            int done = 0;
            var chunkSource = level.getChunkSource();
            var lightEngine = level.getLightEngine();
            while (pendingHead < pendingTail && (done < due || System.nanoTime() < deadline)) {
                done++;
                long packed = pendingChunks[pendingHead++];
                int cx = (int) packed;
                int cz = (int) (packed >>> 32);
                LevelChunk chunk = chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                try {
                    MemoryRecorder.emit(MemoryRecordKind.STATE,
                            new ClientboundLevelChunkWithLightPacket(chunk, lightEngine, null, null));
                } catch (RuntimeException e) {
                    AuroraClient.LOGGER.debug("Memory skipped chunk {},{} in a keyframe", cx, cz, e);
                }
            }
        }
        if ((pendingEntities == null || pendingEntityHead >= pendingEntityTail)
                && (pendingChunks == null || pendingHead >= pendingTail)) {
            finishKeyframe();
            pendingChunks = null;
            pendingHead = 0;
            pendingTail = 0;
            pendingEntities = null;
            pendingEntityHead = 0;
            pendingEntityTail = 0;
            keyframeLevel = null;
        }
    }

    private static void weather(Minecraft mc, ClientLevel level) {
        MemoryRecorder.emit(MemoryRecordKind.STATE, new ClientboundGameEventPacket(
                level.isRaining() ? ClientboundGameEventPacket.START_RAINING : ClientboundGameEventPacket.STOP_RAINING, 0));
        MemoryRecorder.emit(MemoryRecordKind.STATE, new ClientboundGameEventPacket(
                ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, level.getRainLevel(1)));
        MemoryRecorder.emit(MemoryRecordKind.STATE, new ClientboundGameEventPacket(
                ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, level.getThunderLevel(1)));
        if (mc.gameMode != null) {
            MemoryRecorder.emit(MemoryRecordKind.STATE, new ClientboundGameEventPacket(
                    ClientboundGameEventPacket.CHANGE_GAME_MODE, mc.gameMode.getPlayerMode().getId()));
        }
    }

    /**
     * Teams, objectives, scores and which objective shows where: the server
     * sends them once, so a clip starting later would lose the sidebar and
     * team colours without them.
     */
    private static void scoreboard(net.minecraft.world.scores.Scoreboard scoreboard) {
        for (net.minecraft.world.scores.PlayerTeam team : scoreboard.getPlayerTeams()) {
            MemoryRecorder.emit(MemoryRecordKind.STATE,
                    net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(team, true));
        }
        for (net.minecraft.world.scores.Objective objective : scoreboard.getObjectives()) {
            MemoryRecorder.emit(MemoryRecordKind.STATE, new net.minecraft.network.protocol.game.ClientboundSetObjectivePacket(
                    objective, net.minecraft.network.protocol.game.ClientboundSetObjectivePacket.METHOD_ADD));
            for (net.minecraft.world.scores.PlayerScoreEntry entry : scoreboard.listPlayerScores(objective)) {
                MemoryRecorder.emit(MemoryRecordKind.STATE, new net.minecraft.network.protocol.game.ClientboundSetScorePacket(
                        entry.owner(), objective.getName(), entry.value(),
                        java.util.Optional.ofNullable(entry.display()), java.util.Optional.ofNullable(entry.numberFormatOverride())));
            }
        }
        for (net.minecraft.world.scores.DisplaySlot slot : DISPLAY_SLOTS) {
            net.minecraft.world.scores.Objective shown = scoreboard.getDisplayObjective(slot);
            if (shown != null) {
                MemoryRecorder.emit(MemoryRecordKind.STATE,
                        new net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket(slot, shown));
            }
        }
    }

    /** The boss bars on screen, sent once by the server like the scoreboard. */
    private static void bossBars(Minecraft mc) {
        if (!(MemoryNative.bossOverlay(mc) instanceof com.aurora.client.mixin.memory.BossHealthOverlayAccessor overlay)) return;
        for (net.minecraft.world.BossEvent event : List.copyOf(overlay.aurora$events().values())) {
            MemoryRecorder.emit(MemoryRecordKind.STATE, net.minecraft.network.protocol.game.ClientboundBossEventPacket.createAddPacket(event));
        }
    }

    /** The tab list, so player entities can spawn and show their skins. Chat sessions are left out. */
    private static void tabList(ClientPacketListener connection) {
        Set<PlayerInfo> listed = Set.copyOf(connection.getListedOnlinePlayers());
        List<ClientboundPlayerInfoUpdatePacket.Entry> entries = new ArrayList<>();
        for (PlayerInfo info : connection.getOnlinePlayers()) {
            entries.add(new ClientboundPlayerInfoUpdatePacket.Entry(info.getProfile().id(), info.getProfile(),
                    listed.contains(info), info.getLatency(), info.getGameMode(), info.getTabListDisplayName(),
                    info.showHat(), info.getTabListOrder(), (RemoteChatSession.Data) null));
        }
        ClientboundPlayerInfoUpdatePacket packet = new ClientboundPlayerInfoUpdatePacket(INFO_ACTIONS, List.of());
        if (!((Object) packet instanceof PlayerInfoUpdatePacketAccessor accessor)) return;
        accessor.aurora$setEntries(entries);
        MemoryRecorder.emit(MemoryRecordKind.STATE, packet);
    }

    private static void entity(Entity entity) {
        int data = 0;
        if (entity instanceof FallingBlockEntity falling) data = Block.getId(falling.getBlockState());
        else if (entity instanceof HangingEntity hanging) data = hanging.getDirection().get3DDataValue();
        else if (entity instanceof Projectile projectile && projectile.getOwner() != null) data = projectile.getOwner().getId();

        if (entity instanceof BlockAttachedEntity attached) {
            MemoryRecorder.emit(MemoryRecordKind.STATE, new ClientboundAddEntityPacket(entity, data, attached.getPos()));
        } else {
            MemoryRecorder.emit(MemoryRecordKind.STATE, addEntity(entity, data));
        }
        entityState(MemoryRecordKind.STATE, entity);
        if (!entity.getPassengers().isEmpty()) {
            MemoryRecorder.emit(MemoryRecordKind.STATE, new ClientboundSetPassengersPacket(entity));
        }
    }

    private static ClientboundAddEntityPacket addEntity(Entity entity, int data) {
        return new ClientboundAddEntityPacket(entity.getId(), entity.getUUID(), entity.getX(), entity.getY(), entity.getZ(),
                entity.getXRot(), entity.getYRot(), entity.getType(), data, entity.getDeltaMovement(), entity.getYHeadRot());
    }

    private static void entityState(byte kind, Entity entity) {
        List<SynchedEntityData.DataValue<?>> values = entity.getEntityData().getNonDefaultValues();
        if (values != null && !values.isEmpty()) {
            MemoryRecorder.emit(kind, new ClientboundSetEntityDataPacket(entity.getId(), values));
        }
        if (entity instanceof LivingEntity living) {
            List<Pair<EquipmentSlot, ItemStack>> equipment = null;
            for (EquipmentSlot slot : EQUIPMENT_SLOTS) {
                ItemStack stack = living.getItemBySlot(slot);
                if (!stack.isEmpty()) {
                    if (equipment == null) equipment = new ArrayList<>(EQUIPMENT_SLOTS.length);
                    // Encoded synchronously inside emit() and discarded immediately, so no copy is needed.
                    equipment.add(Pair.of(slot, stack));
                }
            }
            if (equipment != null) MemoryRecorder.emit(kind, new ClientboundSetEquipmentPacket(entity.getId(), equipment));
        }
    }

    /** The local player as other players see them; replays show you as an ordinary player entity. */
    private static void localPlayer(LocalPlayer player) {
        if (!selfSpawned) {
            selfSpawned = true;
            MemoryRecorder.emit(MemoryRecordKind.LOCAL, addEntity(player, 0));
            entityState(MemoryRecordKind.LOCAL, player);
            rememberPosition(player);
            lastPoseSignature = poseSignature(player);
            for (EquipmentSlot slot : EQUIPMENT_SLOTS) lastEquipment[slot.ordinal()] = player.getItemBySlot(slot).copy();
            return;
        }

        if (player.getX() != lastX || player.getY() != lastY || player.getZ() != lastZ
                || player.getYRot() != lastYRot || player.getXRot() != lastXRot || player.onGround() != lastOnGround) {
            MemoryRecorder.emit(MemoryRecordKind.LOCAL, ClientboundEntityPositionSyncPacket.of(player));
        }
        if (player.getYHeadRot() != lastHeadRot) {
            MemoryRecorder.emit(MemoryRecordKind.LOCAL,
                    new ClientboundRotateHeadPacket(player, (byte) Mth.floor(player.getYHeadRot() * 256.0F / 360.0F)));
        }
        rememberPosition(player);

        InteractionHand swing = MemoryNative.swingStarted(player);
        if (swing != null) {
            MemoryRecorder.emit(MemoryRecordKind.LOCAL, new ClientboundAnimatePacket(player, swing == InteractionHand.MAIN_HAND ? 0 : 3));
        }

        List<Pair<EquipmentSlot, ItemStack>> changed = null;
        for (EquipmentSlot slot : EQUIPMENT_SLOTS) {
            ItemStack now = player.getItemBySlot(slot);
            ItemStack prev = lastEquipment[slot.ordinal()];
            if (prev != null && ItemStack.matches(now, prev)) continue;
            ItemStack copy = now.copy();
            lastEquipment[slot.ordinal()] = copy;
            if (changed == null) changed = new ArrayList<>();
            changed.add(Pair.of(slot, copy));
        }
        if (changed != null) MemoryRecorder.emit(MemoryRecordKind.LOCAL, new ClientboundSetEquipmentPacket(player.getId(), changed));

        int pose = poseSignature(player);
        if (pose != lastPoseSignature) {
            lastPoseSignature = pose;
            List<SynchedEntityData.DataValue<?>> values = player.getEntityData().getNonDefaultValues();
            if (values != null) MemoryRecorder.emit(MemoryRecordKind.LOCAL, new ClientboundSetEntityDataPacket(player.getId(), values));
        }
    }

    private static void rememberPosition(LocalPlayer player) {
        lastX = player.getX();
        lastY = player.getY();
        lastZ = player.getZ();
        lastYRot = player.getYRot();
        lastXRot = player.getXRot();
        lastHeadRot = player.getYHeadRot();
        lastOnGround = player.onGround();
    }

    /** The synced flags a viewer can see: pose, sneaking, sprinting, gliding, using an item and which hand. */
    private static int poseSignature(LocalPlayer player) {
        int signature = player.getPose().ordinal();
        if (player.isShiftKeyDown()) signature |= 1 << 8;
        if (player.isSprinting()) signature |= 1 << 9;
        if (player.isFallFlying()) signature |= 1 << 10;
        if (player.isUsingItem()) signature |= 1 << 11;
        if (player.getUsedItemHand() == InteractionHand.OFF_HAND) signature |= 1 << 12;
        if (player.isInvisible()) signature |= 1 << 13;
        return signature;
    }
}
