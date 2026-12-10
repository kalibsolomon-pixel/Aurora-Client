package com.aurora.client.adapter;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;

/** Version-specific reads for Memory (ADR 0012). */
public final class MemoryNative {
    /** Only the local player is tracked. */
    private static LivingEntity.SwingDescription lastSwing;

    private MemoryNative() {}

    /**
     * The hand {@code entity} started swinging since the last call, or null.
     * Every swing on 26.3 is a new {@code SwingDescription}.
     */
    public static InteractionHand swingStarted(LivingEntity entity) {
        LivingEntity.SwingDescription swing = entity.getCurrentSwing();
        LivingEntity.SwingDescription last = lastSwing;
        lastSwing = swing;
        return swing != null && swing != last ? swing.hand() : null;
    }
}
