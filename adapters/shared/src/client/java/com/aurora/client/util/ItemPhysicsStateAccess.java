package com.aurora.client.util;

/**
 * Added to {@code ItemEntityRenderState} by {@code ItemEntityRenderStateMixin}
 * so the frame's {@link AuroraItemPhysicsSnapshots.Snapshot} rides on the
 * render state itself instead of a shared side map. The mixin may be absent:
 * read it with {@code instanceof}, never a cast.
 */
public interface ItemPhysicsStateAccess {
    AuroraItemPhysicsSnapshots.Snapshot aurora$physics();

    void aurora$setPhysics(AuroraItemPhysicsSnapshots.Snapshot snapshot);
}
