package com.aurora.client.mixin;

import com.aurora.client.util.AuroraItemPhysicsSnapshots;
import com.aurora.client.util.ItemPhysicsStateAccess;
import net.minecraft.client.renderer.entity.state.ItemEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Gives each {@link ItemEntityRenderState} a slot for Item Physics' frame
 * snapshot. Vanilla builds a fresh render state every frame, so the slot dies
 * with it; before 2026-12-10 the snapshot went into a synchronized
 * {@code WeakHashMap} keyed by the state, one insert per dropped item per
 * frame. Harmless alone: the field stays null unless Item Physics fills it.
 */
@Mixin(ItemEntityRenderState.class)
public abstract class ItemEntityRenderStateMixin implements ItemPhysicsStateAccess {
    @Unique private AuroraItemPhysicsSnapshots.Snapshot aurora$physics;

    @Override
    public AuroraItemPhysicsSnapshots.Snapshot aurora$physics() {
        return aurora$physics;
    }

    @Override
    public void aurora$setPhysics(AuroraItemPhysicsSnapshots.Snapshot snapshot) {
        aurora$physics = snapshot;
    }
}
