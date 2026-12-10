package com.aurora.client.mixin.memory;

import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/**
 * Memory keyframes rebuild the tab list from the client's own player infos;
 * the packet's public constructors only take server players.
 */
@Mixin(ClientboundPlayerInfoUpdatePacket.class)
public interface PlayerInfoUpdatePacketAccessor {
    @Mutable
    @Accessor("entries")
    void aurora$setEntries(List<ClientboundPlayerInfoUpdatePacket.Entry> entries);
}
