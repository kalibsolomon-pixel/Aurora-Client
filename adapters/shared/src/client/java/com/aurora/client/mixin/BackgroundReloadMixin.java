package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.resourcepack.BackgroundReload;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.server.packs.resources.ReloadInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Leave resource preparation, application, callbacks and the pending reload queue with Minecraft. */
@Mixin(Minecraft.class)
public abstract class BackgroundReloadMixin {
    @Shadow private CompletableFuture<Void> pendingReload;

    // Use the same single pending slot as a visible loading screen. The private
    // recovery overload bypasses this hook so Minecraft can roll back immediately.
    @Inject(method = "reloadResourcePacks()Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true)
    private void aurora$queueReload(CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!BackgroundReload.inProgress()) return;
        if (pendingReload == null) pendingReload = new CompletableFuture<>();
        cir.setReturnValue(pendingReload);
    }

    @ModifyExpressionValue(method = "runTick", at = @At(value = "FIELD", ordinal = 0,
            target = "Lnet/minecraft/client/Minecraft;pendingReload:Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> aurora$waitForReload(CompletableFuture<Void> pending) {
        return BackgroundReload.inProgress() ? null : pending;
    }

    @WrapOperation(method = "reloadResourcePacks*", at = @At(value = "NEW",
            target = "net/minecraft/client/gui/screens/LoadingOverlay"))
    private LoadingOverlay aurora$prepareReload(Minecraft client, ReloadInstance reload,
            Consumer<Optional<Throwable>> finish, boolean fadeIn, Operation<LoadingOverlay> original) {
        // Recovery uses fadeIn=false. Startup constructs its overlay outside this method.
        if (!fadeIn || !BackgroundReload.canStart(client)) return original.call(client, reload, finish, fadeIn);
        // A detached overlay never renders, so it cannot wait for its first fade-in frame.
        LoadingOverlay overlay = original.call(client, reload, finish, false);
        BackgroundReload.begin(overlay, reload);
        return overlay;
    }

    @Inject(method = "reloadResourcePacks()Ljava/util/concurrent/CompletableFuture;", at = @At("RETURN"))
    private void aurora$detachReload(CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        Minecraft client = (Minecraft) (Object) this;
        if (BackgroundReload.owns(NativeUi.overlay(client))) NativeUi.setOverlay(client, null);
    }
}
