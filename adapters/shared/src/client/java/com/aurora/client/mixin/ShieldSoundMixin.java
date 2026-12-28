package com.aurora.client.mixin;

import com.aurora.client.feature.impl.ShieldStatusFeature;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe only after vanilla dispatches to the client thread. */
@Mixin(ClientPacketListener.class)
public abstract class ShieldSoundMixin {
    @Inject(method = "handleSoundEvent", at = @At("TAIL"))
    private void aurora$shieldSound(ClientboundSoundPacket packet, CallbackInfo ci) {
        ShieldStatusFeature.observeSound(packet);
    }
}
