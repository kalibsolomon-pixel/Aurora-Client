package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.PackTweaksMath;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Client-side local time override on Minecraft 1.21.11 (Overlays, off by default).
 */
@Mixin(Level.class)
public abstract class LocalTimeMixin {

    @Inject(method = "getDayTime", at = @At("HEAD"), cancellable = true)
    private void aurora$overrideLocalTime(CallbackInfoReturnable<Long> cir) {
        if (!((Object) this instanceof net.minecraft.client.multiplayer.ClientLevel)) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.overlaysEnabled) return;
        if (!cfg.localTimeEnabled || com.aurora.client.memory.MemoryViewer.watching()) return;
        cir.setReturnValue((long) PackTweaksMath.clampTimeTicks(cfg.localTimeTicks));
    }
}
