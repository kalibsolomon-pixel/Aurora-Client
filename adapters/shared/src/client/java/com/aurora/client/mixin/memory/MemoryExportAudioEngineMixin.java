package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryExportAudio;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.audio.SoundBuffer;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundEngineExecutor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/**
 * Coordinates Minecraft's {@code SoundEngine} with loopback audio export
 * (ADR 0012): binds its executor so sample rendering serializes with AL
 * channel calls, holds the loopback device against OS hot-plug reloads, and
 * ensures first-play sound decodes settle before each frame's samples render.
 * Harmless alone: every hook is inert unless loopback export is active.
 */
@Mixin(SoundEngine.class)
public abstract class MemoryExportAudioEngineMixin {
    @Shadow @Final private SoundEngineExecutor executor;

    @Inject(method = "loadLibrary", at = @At("TAIL"))
    private void aurora$memory$bindSoundExecutor(CallbackInfo ci) {
        MemoryExportAudio.bindExecutor(this.executor);
    }

    @Inject(method = "shouldChangeDevice", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$holdLoopbackDevice(CallbackInfoReturnable<Boolean> cir) {
        if (MemoryExportAudio.isLoopbackActive()) {
            cir.setReturnValue(false);
        }
    }

    @ModifyExpressionValue(
            method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/sounds/SoundBufferLibrary;getCompleteBuffer(Lnet/minecraft/resources/Identifier;)Ljava/util/concurrent/CompletableFuture;")
    )
    private CompletableFuture<SoundBuffer> aurora$memory$syncStaticBuffer(CompletableFuture<SoundBuffer> future) {
        if (MemoryExportAudio.isLoopbackActive()) {
            MemoryExportAudio.awaitFuture(future);
        }
        return future;
    }

    @ModifyExpressionValue(
            method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/sounds/SoundBufferLibrary;getStream(Lnet/minecraft/resources/Identifier;Z)Ljava/util/concurrent/CompletableFuture;")
    )
    private CompletableFuture<AudioStream> aurora$memory$syncStreamBuffer(CompletableFuture<AudioStream> future) {
        if (MemoryExportAudio.isLoopbackActive()) {
            MemoryExportAudio.awaitFuture(future);
        }
        return future;
    }
}
