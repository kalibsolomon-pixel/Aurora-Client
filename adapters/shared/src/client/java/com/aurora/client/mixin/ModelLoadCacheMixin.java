package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.performance.ReloadCache;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.client.resources.model.cuboid.CuboidModel;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Reuses parsed immutable built-in {@link CuboidModel} definitions across resource pack reloads
 * and batches uncached model JSON parsing into coarse worker chunks (ADR 0009).
 *
 * <p>Every reload still enumerates {@code models/*.json} via {@link ResourceManager}, parses all
 * resource-pack and mod overrides fresh, and runs model discovery and atlas sprite baking fresh.
 */
@Mixin(ModelManager.class)
public abstract class ModelLoadCacheMixin {
    @Shadow @Final private static Logger LOGGER;
    @Shadow @Final private static FileToIdConverter MODEL_LISTER;

    @Inject(method = "loadBlockModels(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
            at = @At("HEAD"), cancellable = true)
    private static void aurora$cachedLoadBlockModels(
            ResourceManager resourceManager,
            Executor executor,
            CallbackInfoReturnable<CompletableFuture<Map<Identifier, UnbakedModel>>> cir) {
        if (!AuroraConfig.get().perfModelLoadCache) return;

        cir.setReturnValue(CompletableFuture
                .supplyAsync(() -> MODEL_LISTER.listMatchingResources(resourceManager), executor)
                .thenCompose(resources -> ReloadCache.batches(resources, executor,
                        HashMap<Identifier, UnbakedModel>::new, (file, resource, result) -> {
                            Identifier id = MODEL_LISTER.fileToId(file);
                            try {
                                result.put(id, ReloadCache.MODELS.read(id, resource, CuboidModel::fromStream));
                            } catch (Exception e) {
                                LOGGER.error("Failed to load model {}", file, e);
                            }
                        }))
                .thenApply(Collections::unmodifiableMap));
    }
}
