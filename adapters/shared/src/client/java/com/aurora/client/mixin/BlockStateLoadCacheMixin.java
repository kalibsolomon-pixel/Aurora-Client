package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.performance.ReloadCache;
import com.google.gson.JsonParseException;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelDispatcher;
import net.minecraft.client.resources.model.BlockStateModelLoader;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.StrictJsonParser;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;

/**
 * Reuses parsed immutable built-in {@link BlockStateModelDispatcher} definitions across resource
 * pack reloads and batches blockstate loading into coarse worker chunks (ADR 0009).
 */
@Mixin(BlockStateModelLoader.class)
public abstract class BlockStateLoadCacheMixin {
    @Shadow @Final private static Logger LOGGER;
    @Shadow @Final private static FileToIdConverter BLOCKSTATE_LISTER;

    @Inject(method = "loadBlockStates(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
            at = @At(value = "INVOKE",
                    target = "Ljava/util/concurrent/CompletableFuture;supplyAsync(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"),
            cancellable = true)
    private static void aurora$cachedLoadBlockStates(
            ResourceManager resourceManager,
            Executor executor,
            CallbackInfoReturnable<CompletableFuture<BlockStateModelLoader.LoadedModels>> cir,
            @Local Function<Identifier, StateDefinition<Block, BlockState>> mapper) {
        if (!AuroraConfig.get().perfModelLoadCache) return;

        cir.setReturnValue(CompletableFuture
                .supplyAsync(() -> BLOCKSTATE_LISTER.listMatchingResourceStacks(resourceManager), executor)
                .thenCompose(stacks -> ReloadCache.batches(stacks, executor,
                        IdentityHashMap<BlockState, BlockStateModel.UnbakedRoot>::new,
                        (file, stack, result) -> aurora$loadStack(BLOCKSTATE_LISTER.fileToId(file), stack, mapper, result)))
                .thenApply(BlockStateModelLoader.LoadedModels::new));
    }

    @Unique
    private static void aurora$loadStack(Identifier id, List<Resource> stack,
            Function<Identifier, StateDefinition<Block, BlockState>> mapper,
            Map<BlockState, BlockStateModel.UnbakedRoot> result) {
        var definition = mapper.apply(id);
        if (definition == null) {
            LOGGER.debug("Discovered unknown block state definition {}, ignoring", id);
            return;
        }
        // Preserve pack order and publish only a fully instantiated stack. A parse failure
        // skips one layer, whereas an instantiation failure discards the entire definition.
        Map<BlockState, BlockStateModel.UnbakedRoot> local = new IdentityHashMap<>();
        for (var resource : stack) {
            String pack = resource.sourcePackId();
            BlockStateModelDispatcher dispatcher;
            try {
                dispatcher = ReloadCache.BLOCKSTATES.read(id, resource, reader ->
                        BlockStateModelDispatcher.CODEC.parse(JsonOps.INSTANCE, StrictJsonParser.parse(reader))
                                .getOrThrow(JsonParseException::new));
            } catch (Exception e) {
                LOGGER.error("Failed to load blockstate definition {} from pack {}", id, pack, e);
                continue;
            }
            try {
                local.putAll(dispatcher.instantiate(definition, () -> id + "/" + pack));
            } catch (Exception e) {
                LOGGER.error("Failed to load blockstate definition {}", id, e);
                return;
            }
        }
        result.putAll(local);
    }
}
