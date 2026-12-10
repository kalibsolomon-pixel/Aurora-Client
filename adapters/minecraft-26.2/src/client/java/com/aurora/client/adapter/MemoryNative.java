package com.aurora.client.adapter;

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
}
