package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.Camera;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sound Listener Throttle (ADR 0009): vanilla queues a listener update on
 * the sound thread every frame, two OpenAL calls each, even while the camera
 * is still. An update identical to the last one sent is dropped. The memory
 * is cleared whenever the sound library restarts, since that resets the
 * listener. Uses primitive fields to stay allocation-free while moving.
 */
@Mixin(SoundEngine.class)
public abstract class SoundEngineListenerMixin {
    @Unique private boolean aurora$hasLast;
    @Unique private double aurora$px, aurora$py, aurora$pz;
    @Unique private float aurora$fx, aurora$fy, aurora$fz;
    @Unique private float aurora$ux, aurora$uy, aurora$uz;

    @Inject(method = "updateSource", at = @At("HEAD"), cancellable = true)
    private void aurora$skipUnchanged(Camera camera, CallbackInfo ci) {
        if (!AuroraConfig.get().perfSoundListenerThrottle || !camera.isInitialized()) {
            aurora$hasLast = false;
            return;
        }
        Vec3 pos = camera.position();
        Vector3fc fwd = camera.forwardVector();
        Vector3fc up = camera.upVector();
        if (aurora$hasLast
                && aurora$px == pos.x && aurora$py == pos.y && aurora$pz == pos.z
                && aurora$fx == fwd.x() && aurora$fy == fwd.y() && aurora$fz == fwd.z()
                && aurora$ux == up.x() && aurora$uy == up.y() && aurora$uz == up.z()) {
            ci.cancel();
            return;
        }
        aurora$hasLast = true;
        aurora$px = pos.x; aurora$py = pos.y; aurora$pz = pos.z;
        aurora$fx = fwd.x(); aurora$fy = fwd.y(); aurora$fz = fwd.z();
        aurora$ux = up.x(); aurora$uy = up.y(); aurora$uz = up.z();
    }

    @Inject(method = "loadLibrary", at = @At("HEAD"))
    private void aurora$forgetOnRestart(CallbackInfo ci) {
        aurora$hasLast = false;
    }
}
