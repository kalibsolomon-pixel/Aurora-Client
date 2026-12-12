package com.aurora.client.feature.impl;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.Feature;
import com.aurora.client.hud.ReachReading;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.EntityHitResult;

/** Observe the client's entity attack while vanilla's pick still describes that action. */
public class ReachTrackerFeature implements Feature {
    public static final String ID = "reach_tracker";

    private static ReachReading reading;
    private LocalPlayer source;

    @Override public String id() { return ID; }
    public static ReachReading reading() { return reading; }

    @Override
    public void onRegister() {
        AttackEntityCallback.EVENT.register((player, level, hand, target, hit) -> {
            if (!level.isClientSide() || !AuroraConfig.get().reachEnabled) return InteractionResult.PASS;
            Minecraft client = Minecraft.getInstance();
            if (player == client.player && !player.isSpectator()
                    && client.hitResult instanceof EntityHitResult pick && pick.getEntity() == target) {
                source = client.player;
                reading = new ReachReading(player.getEyePosition().distanceTo(pick.getLocation()), System.nanoTime());
            }
            return InteractionResult.PASS;
        });
    }

    @Override
    public void onTick(Minecraft client) {
        if (reading == null) return;
        if (client == null || client.player != source || !AuroraConfig.get().reachEnabled
                || reading.opacity(System.nanoTime()) <= 0f) {
            reading = null;
            source = null;
        }
    }
}
