package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryExport;
import it.unimi.dsi.fastutil.floats.FloatUnaryOperator;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * While Memory exports a video, the game clock moves exactly one video frame
 * per rendered frame instead of by the wall clock, so every frame of the
 * video is evenly spaced however long the game took to draw it. The body
 * is vanilla's with the frame's length in place of the elapsed time.
 * Harmless alone: it acts only while an export runs.
 */
@Mixin(DeltaTracker.Timer.class)
public abstract class MemoryExportClockMixin {
    @Shadow private float deltaTicks;
    @Shadow private float deltaTickResidual;
    @Shadow private long lastMs;
    @Shadow @Final private float msPerTick;
    @Shadow @Final private FloatUnaryOperator targetMsptProvider;

    @Inject(method = "advanceGameTime", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$exportClock(long currentMs, CallbackInfoReturnable<Integer> cir) {
        float frameMs = MemoryExport.frameMs();
        if (frameMs < 0) return;
        if (MemoryExport.takeClockReset()) deltaTickResidual = 0;
        deltaTicks = frameMs / targetMsptProvider.apply(msPerTick);
        lastMs = currentMs;
        deltaTickResidual += deltaTicks;
        int ticks = (int) deltaTickResidual;
        deltaTickResidual -= ticks;
        cir.setReturnValue(ticks);
    }
}
