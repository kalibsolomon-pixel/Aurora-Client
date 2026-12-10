package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryExportAudio;
import com.aurora.client.memory.MemoryExportAudioPlan;
import com.mojang.blaze3d.audio.Library;
import org.jspecify.annotations.Nullable;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.SOFTLoopback;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.IntBuffer;

/**
 * Switches OpenAL to an {@code ALC_SOFT_loopback} device while a Memory
 * export with game audio runs (ADR 0012). Harmless alone: every hook is
 * inert unless {@link MemoryExportAudio} actively requests loopback.
 */
@Mixin(Library.class)
public abstract class MemoryExportAudioLibraryMixin {
    @Shadow private long currentDevice;

    @Inject(method = "openDeviceOrFallback", at = @At("HEAD"), cancellable = true)
    private static void aurora$memory$openLoopbackDevice(@Nullable String preferredDevice,
                                                         @Nullable String systemDefaultDevice,
                                                         CallbackInfoReturnable<Long> cir) {
        if (!MemoryExportAudio.wantsLoopback()) return;
        long device = MemoryExportAudio.openLoopbackDevice();
        if (device != 0L) {
            cir.setReturnValue(device);
        }
    }

    @Inject(method = "createAttributes", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$loopbackContextAttributes(MemoryStack stack, boolean enableHrtf,
                                                         CallbackInfoReturnable<IntBuffer> cir) {
        if (!MemoryExportAudio.isLoopbackDevice(this.currentDevice)) return;
        IntBuffer attr = stack.callocInt(15);
        attr.put(ALC10.ALC_FREQUENCY).put(MemoryExportAudioPlan.SAMPLE_RATE);
        attr.put(SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT).put(SOFTLoopback.ALC_STEREO_SOFT);
        attr.put(SOFTLoopback.ALC_FORMAT_TYPE_SOFT).put(SOFTLoopback.ALC_SHORT_SOFT);
        int numHrtf = ALC10.alcGetInteger(this.currentDevice, 6548);
        if (numHrtf > 0) {
            attr.put(6546).put(enableHrtf ? 1 : 0);
            attr.put(6550).put(0);
        }
        attr.put(6554).put(1);
        cir.setReturnValue(attr.put(0).flip());
    }

    @Inject(method = "isCurrentDeviceDisconnected", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$loopbackNeverDisconnected(CallbackInfoReturnable<Boolean> cir) {
        if (MemoryExportAudio.isLoopbackDevice(this.currentDevice)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "cleanup", at = @At("HEAD"))
    private void aurora$memory$clearLoopbackOnCleanup(CallbackInfo ci) {
        MemoryExportAudio.onLibraryCleanup(this.currentDevice);
    }
}
