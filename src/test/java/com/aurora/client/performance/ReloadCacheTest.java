package com.aurora.client.performance;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.Resource;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class ReloadCacheTest {
    private static Resource resource(PackSource source, String value) {
        // Give the override the same pack id, known pack and resource id as the cached layer.
        var info = new PackLocationInfo("vanilla", Component.empty(), source,
                Optional.of(new KnownPack("minecraft", "core", "test")));
        return new Resource(new PathPackResources(info, Path.of(".")),
                () -> new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)));
    }

    @Test void reloadReadsOverridesFreshAndReusesVanillaAfterRemoval() throws Exception {
        var cache = new ReloadCache<String>(4, value -> true);
        var id = Identifier.parse("minecraft:block/dirt");
        var vanilla = resource(PackSource.BUILT_IN, "base");
        assertEquals("base", cache.read(id, vanilla, r -> new java.io.BufferedReader(r).readLine()));
        for (var source : new PackSource[]{PackSource.DEFAULT, PackSource.SERVER}) {
            for (String edit : new String[]{"one", "two"}) {
                assertEquals(edit, cache.read(id, resource(source, edit), r -> new java.io.BufferedReader(r).readLine()));
            }
        }
        assertEquals("base", cache.read(id, vanilla, r -> fail("cache miss")));
    }

    @Test void failuresAndRegistryDependentResultsAreRetried() throws Exception {
        var cache = new ReloadCache<String>(4, "stable"::equals);
        var id = Identifier.parse("minecraft:item/apple");
        var resource = resource(PackSource.BUILT_IN, "item");
        assertThrows(IOException.class, () -> cache.read(id, resource, r -> { throw new IOException(); }));
        assertNull(cache.read(id, resource, r -> null));
        assertEquals("dynamic", cache.read(id, resource, r -> "dynamic"));
        assertEquals("stable", cache.read(id, resource, r -> "stable"));
        assertEquals("stable", cache.read(id, resource, r -> fail("cache miss")));
    }

    @Test void mergingBatchesKeepsDistinctIdentitiesAndResourceOrder() {
        var resources = new LinkedHashMap<Identifier, Integer>();
        for (int i = 0; i < 100; i++) resources.put(Identifier.parse("test:key" + i), i);
        var first = new String("same");
        var second = new String("same");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var result = ReloadCache.batches(resources, pool, IdentityHashMap<String, Integer>::new,
                    (id, index, out) -> out.put(index % 2 == 0 ? first : second, index)).join();
            assertEquals(2, result.size());
            assertEquals(98, result.get(first));
            assertEquals(99, result.get(second));
        }
    }
}
