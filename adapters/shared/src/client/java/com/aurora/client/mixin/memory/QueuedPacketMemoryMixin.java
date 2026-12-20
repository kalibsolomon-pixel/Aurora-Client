package com.aurora.client.mixin.memory;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.memory.MemoryRecorder;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory (ADR 0012): records a queued packet as the client thread handles it.
 * This runs before any listener method, so features that cancel a handler
 * (Better Hitreg) do not hide the packet from the recording.
 */
@Mixin(targets = "net.minecraft.network.PacketProcessor$ListenerAndPacket")
public abstract class QueuedPacketMemoryMixin {
    @Shadow @Final private PacketListener listener;
    @Shadow @Final private Packet<?> packet;

    @Inject(method = "handle", at = @At("HEAD"))
    private void aurora$memory$handle(CallbackInfo ci) {
        if (!AuroraConfig.get().memoryEnabled && !MemoryRecorder.awaitingProfile()) return;
        MemoryRecorder.onHandled(listener, packet);
    }
}
