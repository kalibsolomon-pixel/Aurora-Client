package com.aurora.client.mixin.memory;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.memory.MemoryRecorder;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory (ADR 0012): notes the client connection's protocol, and records the
 * few packets the client handles as they arrive instead of on the client
 * thread. It only reads; nothing is cancelled, changed or delayed.
 */
@Mixin(Connection.class)
public abstract class ConnectionMemoryMixin {
    @Inject(method = "handleDisconnection", at = @At("HEAD"))
    private void aurora$memory$closed(CallbackInfo ci) {
        if (MemoryRecorder.awaitingProfile()) MemoryRecorder.abortConfiguration((Connection) (Object) this);
    }

    @Inject(method = "setupInboundProtocol", at = @At("RETURN"))
    private void aurora$memory$protocol(ProtocolInfo<?> protocol, PacketListener listener, CallbackInfo ci) {
        if (protocol.id() == net.minecraft.network.ConnectionProtocol.CONFIGURATION) {
            var server = listener instanceof ServerDataAccessor accessor ? accessor.aurora$serverData() : null;
            if (!(listener instanceof ServerDataAccessor) || !com.aurora.client.config.profile.ProfileManager.getInstance()
                    .memoryForServer(server == null ? null : server.ip)) {
                MemoryRecorder.abortConfiguration((Connection) (Object) this);
                return;
            }
        } else if (!AuroraConfig.get().memoryEnabled && !MemoryRecorder.awaitingProfile()) return;
        MemoryRecorder.onInboundProtocol((Connection) (Object) this, protocol);
    }

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            at = @At("HEAD"))
    private void aurora$memory$read(ChannelHandlerContext ctx, Packet<?> packet, CallbackInfo ci) {
        if (!AuroraConfig.get().memoryEnabled && !MemoryRecorder.awaitingProfile()) return;
        MemoryRecorder.beginRead((Connection) (Object) this);
    }

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            at = @At("RETURN"))
    private void aurora$memory$readDone(ChannelHandlerContext ctx, Packet<?> packet, CallbackInfo ci) {
        if (!AuroraConfig.get().memoryEnabled && !MemoryRecorder.awaitingProfile()) return;
        MemoryRecorder.endRead((Connection) (Object) this, packet);
    }
}
