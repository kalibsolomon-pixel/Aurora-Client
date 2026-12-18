package com.aurora.client.performance;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.minecraft.client.gui.font.providers.UnihexProvider;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelDispatcher;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.VanillaPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.Resource;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Only decoded built-in data survives a reload. Never retain resources, registries or baked models. */
public final class ReloadCache<T> {
    // 26.4.1 ships 4267 models, 1313 blockstates and 1686 items. Overflow just reparses.
    public static final ReloadCache<UnbakedModel> MODELS = new ReloadCache<>(8192, model -> true);
    public static final ReloadCache<BlockStateModelDispatcher> BLOCKSTATES = new ReloadCache<>(2048, block -> true);
    public static final ReloadCache<ClientItem> ITEMS = new ReloadCache<>(2048, item -> item.registrySwapper() == null);

    private record Key(String pack, Identifier id) {}
    private final Cache<Key, T> values;
    private final Predicate<T> reusable;

    ReloadCache(int capacity, Predicate<T> reusable) {
        this.values = CacheBuilder.newBuilder().maximumSize(capacity).build();
        this.reusable = reusable;
    }

    @FunctionalInterface
    public interface Parser<T> {
        T parse(Reader reader) throws Exception;
    }

    public T read(Identifier id, Resource resource, Parser<T> parser) throws Exception {
        Key key = isImmutableBuiltIn(resource) ? new Key(resource.sourcePackId(), id) : null;
        if (key != null) {
            T cached = values.getIfPresent(key);
            if (cached != null) return cached;
        }
        T result;
        try (Reader reader = resource.openAsReader()) {
            result = parser.parse(reader);
        }
        if (key != null && result != null && reusable.test(result)) values.put(key, result);
        return result;
    }

    // A user font can specify arbitrary size overrides even for a built-in Unifont file.
    // Keep at most four tables and never cache overrides to the file itself.
    public record UnihexKey(String pack, Identifier file, List<?> overrides) {}
    public static final Cache<UnihexKey, UnihexProvider> UNIHEX =
            CacheBuilder.newBuilder().maximumSize(4).build();

    @FunctionalInterface
    public interface Loader<R, K, V> {
        void load(Identifier file, R resource, Map<K, V> output);
    }

    /** Each worker writes its own map. Merge in enumeration order, preserving identity maps. */
    public static <R, K, V> CompletableFuture<Map<K, V>> batches(
            Map<Identifier, R> resources, Executor executor, Supplier<Map<K, V>> newMap, Loader<R, K, V> loader) {
        var entries = new ArrayList<>(resources.entrySet());
        int parallelism = Runtime.getRuntime().availableProcessors() * 2;
        int size = Math.max(32, Math.ceilDiv(entries.size(), parallelism));
        var tasks = new ArrayList<CompletableFuture<Map<K, V>>>();
        for (int i = 0; i < entries.size(); i += size) {
            var batch = entries.subList(i, Math.min(i + size, entries.size()));
            tasks.add(CompletableFuture.supplyAsync(() -> {
                Map<K, V> result = newMap.get();
                for (var entry : batch) loader.load(entry.getKey(), entry.getValue(), result);
                return result;
            }, executor));
        }
        return CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new)).thenApply(ignored -> {
            Map<K, V> result = newMap.get();
            for (var task : tasks) result.putAll(task.join());
            return result;
        });
    }

    /**
     * Returns {@code true} only for immutable Minecraft-bundled pack layers (including
     * {@link VanillaPackResources} on 26.1–26.3 and {@code FixedPathPackResources} layers on 26.4+).
     * User ZIP/folder packs, server packs, and third-party mod packs always return {@code false}.
     */
    public static boolean isImmutableBuiltIn(Resource resource) {
        PackResources source = resource.source();
        if (source instanceof VanillaPackResources) return true;
        PackLocationInfo info = source.location();
        if (info.source() != PackSource.BUILT_IN) return false;
        var known = info.knownPackInfo();
        return known.isPresent() && "minecraft".equals(known.get().namespace());
    }
}
