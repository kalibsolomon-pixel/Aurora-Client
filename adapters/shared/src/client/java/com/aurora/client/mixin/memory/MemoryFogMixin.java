package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryLayer;
import com.aurora.client.memory.MemoryVisuals;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory's viewer can clear the distance fog from a clip.
 * Harmless alone: it acts only while a clip plays with that part of the picture switched off.
 */
@Mixin(AtmosphericFogEnvironment.class)
public abstract class MemoryFogMixin {
    /** Far enough that nothing loaded fades. */
    private static final float AURORA$CLEAR = 1.0e6f;

    @Inject(method = "setupFog", at = @At("TAIL"))
    private void aurora$memory$fog(FogData data, Camera camera, ClientLevel level, float viewDistance,
                                   DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!MemoryVisuals.hides(MemoryLayer.FOG)) return;
        data.environmentalStart = data.renderDistanceStart = AURORA$CLEAR;
        data.environmentalEnd = data.renderDistanceEnd = data.skyEnd = data.cloudEnd = AURORA$CLEAR * 2;
    }
}
