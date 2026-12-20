package com.aurora.client.mixin.memory;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.memory.MemoryRecorder;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory (ADR 0012): a packet queued for the client thread is recorded when
 * that thread handles it, not when it arrives, so keyframes built on the
 * client thread line up with the packets around them.
 */
@Mixin(PacketProcessor.class)
public abstract class PacketProcessorMemoryMixin {
    @Inject(method = "scheduleIfPossible", at = @At("HEAD"))
    private void aurora$memory$queued(PacketListener listener, Packet<?> packet, CallbackInfo ci) {
        if (!AuroraConfig.get().memoryEnabled && !MemoryRecorder.awaitingProfile()) return;
        MemoryRecorder.markQueued();
    }
}
