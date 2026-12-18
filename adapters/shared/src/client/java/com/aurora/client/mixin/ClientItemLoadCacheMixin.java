package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.performance.ReloadCache;
import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.resources.model.ClientItemInfoLoader;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.PlaceholderLookupProvider;
import net.minecraft.util.StrictJsonParser;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.Reader;
import java.util.HashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Reuses parsed immutable built-in {@link ClientItem} definitions across resource pack reloads
 * and batches uncached item definition parsing into coarse worker chunks (ADR 0009).
 */
@Mixin(ClientItemInfoLoader.class)
public abstract class ClientItemLoadCacheMixin {
    @Shadow @Final private static Logger LOGGER;
    @Shadow @Final private static FileToIdConverter LISTER;

    @Inject(method = "scheduleLoad(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
            at = @At("HEAD"), cancellable = true)
    private static void aurora$cachedScheduleLoad(
            ResourceManager resourceManager,
            Executor executor,
            CallbackInfoReturnable<CompletableFuture<ClientItemInfoLoader.LoadedClientInfos>> cir) {
        if (!AuroraConfig.get().perfModelLoadCache) return;

        RegistryAccess.Frozen registryAccess = ClientRegistryLayer.createRegistryAccess().compositeAccess();
        cir.setReturnValue(CompletableFuture
                .supplyAsync(() -> LISTER.listMatchingResources(resourceManager), executor)
                .thenCompose(resources -> ReloadCache.batches(resources, executor,
                        HashMap<Identifier, ClientItem>::new, (file, resource, result) -> {
                            Identifier id = LISTER.fileToId(file);
                            try {
                                ClientItem item = ReloadCache.ITEMS.read(id, resource,
                                        reader -> aurora$parse(reader, registryAccess, id, resource.sourcePackId()));
                                if (item != null) result.put(id, item);
                            } catch (Exception e) {
                                LOGGER.error("Failed to open item model {} from pack '{}'", file, resource.sourcePackId(), e);
                            }
                        }))
                .thenApply(ClientItemInfoLoader.LoadedClientInfos::new));
    }

    @Unique
    private static ClientItem aurora$parse(Reader reader, RegistryAccess.Frozen registries,
            Identifier id, String pack) throws Exception {
        PlaceholderLookupProvider lookup = new PlaceholderLookupProvider(registries);
        RegistryOps<JsonElement> ops = lookup.createSerializationContext(JsonOps.INSTANCE);
        return ClientItem.CODEC.parse(ops, StrictJsonParser.parse(reader))
                .ifError(err -> LOGGER.error("Couldn't parse item model '{}' from pack '{}': {}", id, pack, err.message()))
                .result()
                .map(item -> lookup.hasRegisteredPlaceholders() ? item.withRegistrySwapper(lookup.createSwapper()) : item)
                .orElse(null);
    }
}
