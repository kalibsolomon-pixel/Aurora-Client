package com.aurora.client.adapter;

import net.minecraft.client.telemetry.TelemetryEventSender;
import net.minecraft.client.telemetry.WorldSessionTelemetryManager;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;

/** Version-specific reads for Memory (ADR 0012). */
public final class MemoryNative {
    private MemoryNative() {}

    /**
     * The hand {@code entity} started swinging since the last call, or null.
     * {@code swingTime} is 0 on exactly one tick of each swing.
     */
    public static InteractionHand swingStarted(LivingEntity entity) {
        return entity.swinging && entity.swingTime == 0 ? entity.swingingArm : null;
    }

    /** Clears per-session swing state when recording stops or leaves a world. */
    public static void reset() {}

    /** The login with the camera's own entity id, so the recorded player can spawn under theirs; offline, secure chat off. */
    public static ClientboundLoginPacket viewerLogin(ClientboundLoginPacket p, int playerId) {
        return new ClientboundLoginPacket(playerId, p.hardcore(), p.levels(), p.maxPlayers(), p.chunkRadius(),
                p.simulationDistance(), p.reducedDebugInfo(), false, p.doLimitedCrafting(), p.commonPlayerSpawnInfo(), false, false);
    }

    /** The boss bars on screen (on Hud on this version). */
    public static net.minecraft.client.gui.components.BossHealthOverlay bossOverlay(net.minecraft.client.Minecraft mc) {
        return mc.gui.hud.getBossOverlay();
    }

    /** A world session that reports nothing. */
    public static WorldSessionTelemetryManager noTelemetry() {
        return new WorldSessionTelemetryManager(TelemetryEventSender.DISABLED, false, null, null, java.util.UUID.randomUUID());
    }

    /** The invisible marker entity type the viewer's camera rig uses (EntityTypes on this version). */
    public static net.minecraft.world.entity.EntityType<?> markerType() {
        return net.minecraft.world.entity.EntityTypes.MARKER;
    }
}
