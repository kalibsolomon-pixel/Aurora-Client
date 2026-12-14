package com.aurora.client.mixin;

import com.aurora.client.feature.impl.HitboxPositionSmoother;
import com.aurora.client.hud.HitboxRenderer;
import com.aurora.client.hud.HitboxVisibleEntities;
import com.aurora.client.util.AttackedPlayerTracker;
import com.aurora.client.util.AuroraItemPhysicsSnapshots;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Resets Aurora's per-world transient caches on world join and respawn so
 * stale state from a previous server/world/dimension never leaks into the
 * new one.
 *
 * <p>This is the single chokepoint for the "leave the world tidy" contract.
 * Several renderers and feature helpers keep process-global static maps
 * keyed by entity UUID (hitbox position smoother) plus a frame-timing clock
 * in {@link HitboxRenderer}. Because those values outlive any one
 * {@code ClientLevel}, without an explicit reset they carry position
 * measurements across disconnects, server switches and dimension changes.
 *
 * <p>The visible symptom of that leakage was block outlines / overlays and
 * especially the <b>targeted hitbox</b> behaving oddly when rejoining or
 * switching worlds (e.g. "launching another instance" / reconnecting): the
 * hitbox position smoother would ease from a stale previous-world position
 * toward the fresh one on the first frames (read as the box sliding or
 * snapping in from nowhere), and the throttle detector's bundling factor
 * could be poisoned by stale per-entity cadence samples -- which in turn
 * scaled the smoothing incorrectly. {@code handleLogin} covers every
 * server/singleplayer join; {@code handleRespawn} covers death-respawn and
 * dimension travel within the same server (where the connection stays up
 * but entities are rebuilt).
 *
 * <p>{@link AttackedPlayerTracker} was already cleared here; the render
 * caches are now cleared from the same spot.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPlayNetworkHandlerWorldJoinMixin {

    @Inject(method = "handleLogin", at = @At("HEAD"))
    private void aurora$clearOnJoin(ClientboundLoginPacket packet, CallbackInfo ci) {
        if (!net.minecraft.client.Minecraft.getInstance().isSameThread()) return;
        aurora$resetRenderCaches();
        AttackedPlayerTracker.clear();
        com.aurora.client.util.StreamerPrivacy.resetSession();
        var totems = com.aurora.client.feature.impl.TotemPopFeature.get();
        if (totems != null) totems.resetAll();
        com.aurora.client.feature.impl.HotbarBounceTracker.resetSession();
    }

    @Inject(method = "handleRespawn", at = @At("HEAD"))
    private void aurora$clearOnRespawn(ClientboundRespawnPacket packet, CallbackInfo ci) {
        if (!net.minecraft.client.Minecraft.getInstance().isSameThread()) return;
        aurora$resetRenderCaches();
        AttackedPlayerTracker.clear();
    }

    /**
     * Drop every process-global per-entity render cache so the new world
     * starts from a clean slate. Safe to call repeatedly; all clears are
     * idempotent.
     */
    private static void aurora$resetRenderCaches() {
        // Hitbox position smoother: stale (x,y,z) per UUID would otherwise
        // ease from the old world's location on the first rendered frames.
        HitboxPositionSmoother.clearAll();
        HitboxVisibleEntities.clear();
        AuroraItemPhysicsSnapshots.clearTracks();
        // Reset the frame-rate-independent easing clock so a stale timestamp
        // from the previous world doesn't poison the first frame's dtSec.
        HitboxRenderer.resetFrameTiming();
        // Alert latches (durability fingerprints, effect-expiry flags) and
        // their HUD rows belong to the world they were observed in.
        com.aurora.client.hud.AlertHudState.clearAll();
        com.aurora.client.feature.impl.ArmorAlertFeature.resetSession();
        var statusAlerts = com.aurora.client.feature.impl.StatusAlertFeature.get();
        if (statusAlerts != null) statusAlerts.resetSession();
    }
}
