package com.aurora.client.worldmap.cache;

import com.aurora.client.worldmap.storage.WorldMapStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class RegionCacheTest {
    @Test void fullCacheOnlySavesToReplenishEvictionCandidates() {
        var cache = new RegionCache(8, RegionCache.RegionTile::release, tile -> !tile.dirty && !tile.saving);
        try {
            for (int i = 0; i < 7; i++) cache.acquire(i).dirty = true;
            assertEquals(0, cache.savesNeededForEviction(4), "below capacity");
            cache.acquire(7).dirty = true;
            assertEquals(4, cache.savesNeededForEviction(4));
            cache.peek(0).saving = true;
            cache.peek(1).saving = true;
            assertEquals(2, cache.savesNeededForEviction(4));
            assertNull(cache.acquire(8), "pending saves stay pinned");
            cache.peek(0).saving = false; // stale revision or failed write, still dirty
            assertEquals(3, cache.savesNeededForEviction(4));
            cache.peek(1).saving = false;
            for (int i = 1; i <= 3; i++) cache.peek(i).dirty = false;
            assertEquals(1, cache.savesNeededForEviction(4));
            cache.peek(4).dirty = false;
            assertEquals(0, cache.savesNeededForEviction(4));
            assertNotNull(cache.acquire(8));
            assertNull(cache.peek(1), "pressure checks leave the oldest clean victim first");
            assertTrue(cache.peek(0).dirty);
            assertEquals(0, cache.savesNeededForEviction(4));
        } finally { cache.closeAll(); }
    }

    @Test void repeatedReadsMatchAccessOrderAcrossMissesEvictionsAndClose() {
        var cache = new RegionCache(8, RegionCache.RegionTile::release);
        var expected = new java.util.LinkedHashMap<Long, RegionCache.RegionTile>(8, .75f, true);
        var random = new Random(213);
        try {
            assertNull(cache.peek(0));
            var zero = cache.acquire(0);
            assertSame(zero, cache.peek(0));
            cache.closeAll();
            assertNull(cache.peek(0));
            for (int i = 0; i < 5_000; i++) {
                long key = RegionCache.key(random.nextInt(-2, 3), random.nextInt(-2, 3));
                var tile = expected.get(key);
                assertSame(tile, cache.peek(key));
                if (random.nextBoolean()) {
                    var acquired = cache.acquire(key);
                    if (tile == null) {
                        if (expected.size() == 8) expected.pollFirstEntry();
                        tile = acquired;
                        expected.put(key, tile);
                        assertNotNull(tile);
                        assertEquals(key, tile.key);
                    }
                    assertSame(tile, acquired);
                }
                assertSame(tile, cache.peek(key));
                assertEquals(List.copyOf(expected.values()), List.copyOf(cache.residents()));
                if (i % 177 == 0) {
                    cache.closeAll();
                    expected.clear();
                    assertNull(cache.peek(key));
                }
            }
        } finally { cache.closeAll(); }
    }

    @Test void cleanRegionsSatisfyTheReserveThroughoutRepeatedCaptures() {
        var cache = new RegionCache(64, RegionCache.RegionTile::release, tile -> !tile.dirty && !tile.saving);
        try {
            var residents = cache.residents();
            for (int i = 0; i < 64; i++) cache.acquire(i);
            assertEquals(64, residents.size());
            assertThrows(UnsupportedOperationException.class, residents::clear);
            var hot = cache.peek(0);
            hot.imageForCapture();
            for (int i = 0; i < 100; i++) {
                hot.markCaptured(i, i + 1);
                assertEquals(0, cache.savesNeededForEviction(4));
                cache.acquire(64 + i);
            }
            assertSame(hot, cache.peek(0));
            assertTrue(hot.dirty);
            assertEquals(100, hot.revision);
        } finally { cache.closeAll(); }
    }

    @Test void missingAndUnreadableRegionsHaveNoBackingUntilCapture(@TempDir Path dir) throws Exception {
        var storage = WorldMapStorage.at(dir);
        var regions = new RegionCache(8, RegionCache.RegionTile::release);
        var overviews = new OverviewCache();
        try {
            for (int i = 0; i < 2; i++) {
                if (i == 1) Files.write(storage.fileFor(i, 0), new byte[]{1, 2});
                long key = RegionCache.key(i, 0);
                var tile = regions.acquire(key);
                var result = new CompletableFuture<WorldMapStorage.LoadedRegion>();
                assertTrue(storage.submitLoad(key, i, 0, result::complete));
                tile.restore(result.get(10, TimeUnit.SECONDS));
                assertTrue(tile.isLoaded());
                assertNull(tile.image());
                assertFalse(tile.uploadPending);
                tile.ensureGpu();
                assertNull(tile.textureId());
                var overview = overviews.acquire(key);
                overview.paintResident(tile);
                assertTrue(overview.isLoaded());
                assertTrue(overview.isEmpty());
                assertNull(overview.image);
                if (i == 1) {
                    assertFalse(tile.writable);
                    assertThrows(IllegalStateException.class, tile::imageForCapture);
                    continue;
                }
                assertTrue(tile.writable);
                var image = tile.imageForCapture();
                image.fillRect(496, 496, 16, 16, 0xff13579b);
                tile.markCaptured(1023, 42);
                overviews.paintChunk(key, 31, 31, image);
                assertFalse(overview.isEmpty());
                assertTrue(overview.needsUpload());
                assertEquals(0xff13579b, overview.image.getPixel(63, 63));
                assertEquals(0, overview.image.getPixel(61, 63));
                assertTrue(tile.dirty && tile.uploadPending);
                assertEquals(42, tile.snapshotStamps()[1023]);
                assertEquals(0, tile.snapshotStamps()[0]);
                assertEquals(0, image.getPixel(0, 0));
            }
        } finally { regions.closeAll(); overviews.closeAll(); }
    }

    @Test void bulkLoadAndResidentOverviewPreserveAllChannelsAndPartialAlpha(@TempDir Path dir) throws Exception {
        var regions = new RegionCache(8, RegionCache.RegionTile::release);
        var overviews = new OverviewCache();
        try {
            var tile = regions.acquire(1);
            int[] pixels = new Random(53).ints(WorldMapStorage.PIXELS).toArray();
            // Maximal weighted sums, fully transparent pixels and both sides of 15% coverage.
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int i = y * WorldMapStorage.BLOCKS + x;
                    pixels[i] = 0xffffffff;
                    pixels[i + 8] = y * 8 + x < 9 ? 0xff123456 : 0;
                    pixels[i + 16] = y * 8 + x < 10 ? 0xff123456 : 0;
                }
            }
            long[] stamps = new long[WorldMapStorage.STAMP_COUNT];
            stamps[1023] = 99;
            var payload = new WorldMapStorage.LoadedRegion(1, stamps, pixels, true);
            tile.restore(payload);
            assertArrayEquals(pixels, tile.snapshotPixels());
            assertArrayEquals(stamps, tile.snapshotStamps());
            assertTrue(tile.uploadPending);
            assertFalse(tile.dirty);
            assertThrows(IllegalStateException.class, () -> tile.restore(payload));
            overviews.paintChunk(1, 0, 0, tile.image());
            assertNull(overviews.peek(1));
            var resident = overviews.acquire(1);
            overviews.paintChunk(1, 0, 0, tile.image());
            assertNull(resident.image);
            resident.paintResident(tile);
            var disk = overviews.acquire(2);
            var storage = WorldMapStorage.at(dir);
            var saved = new CompletableFuture<Boolean>();
            assertTrue(storage.submitSave(1, -1, 2, stamps, pixels, saved::complete));
            assertTrue(saved.get(10, TimeUnit.SECONDS));
            var overview = new CompletableFuture<int[]>();
            assertTrue(storage.submitOverview(-1, 2, overview::complete));
            int[] reduced = overview.get(10, TimeUnit.SECONDS);
            assertEquals(64 * 64, reduced.length);
            assertThrows(IllegalArgumentException.class, () -> disk.paintOverview(pixels));
            disk.paintOverview(reduced);
            assertArrayEquals(disk.image.getPixelsABGR(), resident.image.getPixelsABGR());
            assertEquals(0xffffffff, disk.image.getPixel(0, 0));
            assertEquals(0, disk.image.getPixel(1, 0));
            assertEquals(0xff563412, disk.image.getPixel(2, 0));
            tile.imageForCapture().setPixel(0, 0, 0xff123456);
            tile.markCaptured(1023, 101);
            assertEquals(99, stamps[1023]);
            assertNotEquals(pixels[0], tile.snapshotPixels()[0]);
        } finally { regions.closeAll(); overviews.closeAll(); }
    }

    @Test void overviewHitsKeepTheirLruPositionAcrossCapacityPressure() {
        var cache = new OverviewCache();
        try {
            for (int i = 0; i < 2048; i++) cache.acquire(i);
            var first = cache.peek(0);
            cache.acquire(2048);
            assertSame(first, cache.peek(0));
            assertNull(cache.peek(1));
        } finally { cache.closeAll(); }
    }

    @Test void dirtyRegionsCannotBeEvictedBeforePersistenceAndImagesStartTransparent() {
        RegionCache cache = new RegionCache(8, RegionCache.RegionTile::release, tile -> !tile.dirty && !tile.saving);
        try {
            for (int i = 0; i < 8; i++) {
                var tile = cache.acquire(i);
                assertEquals(0, tile.imageForCapture().getPixel(511, 511));
                tile.dirty = true;
            }
            assertNull(cache.acquire(99)); assertEquals(8, cache.size());
            var saved = cache.peek(3); saved.dirty = false; saved.saving = true;
            assertNull(cache.acquire(99));
            saved.saving = false;
            assertNotNull(cache.acquire(99)); assertNull(cache.peek(3));
        } finally { cache.closeAll(); }
    }
    @Test void residentReadsPreserveAccessEvictionAndMissesDoNotCreate() {
        List<Long> evicted = new ArrayList<>();
        RegionCache cache = new RegionCache(8, tile -> { evicted.add(tile.key); tile.release(); });
        try {
            for (int i = 0; i < 8; i++) cache.acquire(RegionCache.key(i - 4, -7));
            long oldest = RegionCache.key(-4, -7), second = RegionCache.key(-3, -7);
            assertNotNull(cache.peek(oldest));
            assertNull(cache.peek(Long.MIN_VALUE));
            assertEquals(8, cache.size());
            cache.acquire(RegionCache.key(19, -7));
            assertEquals(List.of(second), evicted);
            assertNotNull(cache.peek(oldest));
            assertNull(cache.peek(second));
        } finally { cache.closeAll(); }
        assertEquals(9, evicted.size());
        assertEquals(9, evicted.stream().distinct().count());
        assertEquals(0, cache.size());
    }

    @Test void packedNegativeKeysRemainDistinctAndPixelsSurviveReads() {
        RegionCache cache = new RegionCache(8, RegionCache.RegionTile::release);
        try {
            assertSame(cache.acquire(0L), cache.peek(0L));
            for (int x : new int[]{Integer.MIN_VALUE, -1, 0, Integer.MAX_VALUE}) {
                long key = RegionCache.key(x, -5);
                assertEquals(x, RegionCache.regionX(key));
                assertEquals(-5, RegionCache.regionZ(key));
                var tile = cache.acquire(key);
                tile.imageForCapture().setPixel(2, 3, 0xff13579b);
                tile.markCaptured(7, 12345);
                assertSame(tile, cache.peek(key));
                assertSame(tile, cache.acquire(key));
                assertEquals(0xff13579b, cache.peek(key).image().getPixel(2, 3));
                assertEquals(12345, cache.peek(key).snapshotStamps()[7]);
            }
        } finally { cache.closeAll(); }
    }
}
