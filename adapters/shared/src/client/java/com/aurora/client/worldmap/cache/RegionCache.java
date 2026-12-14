package com.aurora.client.worldmap.cache;

import com.aurora.client.AuroraClient;
import com.aurora.client.worldmap.storage.WorldMapStorage.LoadedRegion;
import com.mojang.blaze3d.platform.NativeImage;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.function.Predicate;

/**
 * LRU cache of region tiles. One tile = 32×32 chunks = one 512×512
 * {@link NativeImage} backed by a lazily-created {@link DynamicTexture}.
 *
 * <h2>Why regions instead of per-chunk textures</h2>
 * Any viewport can only ever touch a handful of regions (≤ ~12 at the
 * farthest MVP zoom), so the fullscreen map renders in at most a dozen
 * blits per frame — a straight GPU-side composite with no per-frame
 * recompositing, mirroring how the minimap draws its single terrain
 * texture.
 *
 * <h2>Threading contract</h2>
 * Every method must be called on the client thread: NativeImage pixel
 * writes/uploads and {@code TextureManager} registration are client/render
 * thread only. Disk IO lives in {@code WorldMapStorage} and only ever sees
 * plain-array snapshots handed over by {@code WorldMapClient}.
 *
 * <h2>Eviction</h2>
 * Reads move their primitive key to the end, so the eldest entry is the least
 * recently <em>used</em> (rendered or captured), not the least recently
 * created. WorldMapClient pins dirty and saving tiles until a durable save
 * covers their latest revision. Its eviction listener releases clean tiles.
 */
public final class RegionCache {
    private static final java.util.concurrent.atomic.AtomicLong RESOURCE_SEQUENCE = new java.util.concurrent.atomic.AtomicLong();

    /** Notified on the client thread whenever a tile falls out of the LRU. */
    public interface EvictionListener {
        void onEvict(RegionTile tile);
    }

    private final int capacity;
    private final EvictionListener listener;
    private final Predicate<RegionTile> evictable;
    // The minimap samples this map per texel. Primitive keys avoid boxing every
    // lookup outside Long's tiny cache while retaining the original access LRU.
    private final Long2ObjectLinkedOpenHashMap<RegionTile> tiles = new Long2ObjectLinkedOpenHashMap<>(64);

    private final Collection<RegionTile> residents = Collections.unmodifiableCollection(tiles.values());

    // Adjacent minimap cells usually share a region. A repeated hit is already
    // newest in LRU order. An empty cache starts with a known miss for key zero.
    private long lastKey;
    private RegionTile lastTile;

    public RegionCache(int capacity, EvictionListener listener) {
        this(capacity, listener, tile -> true);
    }

    public RegionCache(int capacity, EvictionListener listener, Predicate<RegionTile> evictable) {
        this.capacity = Math.max(8, Math.min(256, capacity));
        this.listener = listener;
        this.evictable = evictable;
    }

    /** Packs a region coordinate pair into a long map key. */
    public static long key(int rx, int rz) {
        return ((long) rx << 32) | (rz & 0xFFFFFFFFL);
    }

    public static int regionX(long key) { return (int) (key >> 32); }
    public static int regionZ(long key) { return (int) key; }

    /**
     * Returns the tile for {@code key}, creating an empty (all-transparent)
     * tile when absent, and bumps its LRU position. Newly created tiles
     * start with {@code loaded == false} — the caller owns submitting the
     * disk load and flipping the flag when it completes.
     */
    public RegionTile acquire(long key) {
        RegionTile tile = peek(key);
        if (tile == null) {
            if (tiles.size() >= capacity && !evictOne()) return null;
            tile = new RegionTile(key);
            tiles.put(key, tile);
            remember(key, tile);
        }
        return tile;
    }

    /** Like {@link #acquire} but never creates; resident reads still bump LRU order. */
    public RegionTile peek(long key) {
        if (lastKey != key) remember(key, tiles.getAndMoveToLast(key));
        return lastTile;
    }

    private void remember(long key, RegionTile tile) {
        lastKey = key;
        lastTile = tile;
    }

    /** Live LRU order for client-thread sweeps. Do not acquire or peek while iterating. */
    public Collection<RegionTile> residents() {
        return residents;
    }

    /** At capacity, save only enough dirty tiles to restore the requested eviction
     * reserve. Count pending saves optimistically, then check again next tick.
     * Only evictOne decides whether a tile may actually be released. */
    public int savesNeededForEviction(int reserve) {
        if (tiles.size() < capacity || reserve <= 0) return 0;
        for (RegionTile tile : tiles.values()) {
            if (tile.saving || evictable.test(tile)) reserve--;
            if (reserve == 0) break;
        }
        return reserve;
    }

    public int size() {
        return tiles.size();
    }

    /** Flush+release every tile (scope/dimension switch, disconnect). */
    public void closeAll() {
        Iterator<RegionTile> it = tiles.values().iterator();
        while (it.hasNext()) {
            RegionTile tile = it.next();
            it.remove();
            remember(tile.key, null);
            listener.onEvict(tile);
        }
    }

    /** Dirty/saving tiles stay resident until their snapshot is durable. */
    private boolean evictOne() {
        Iterator<RegionTile> it = tiles.values().iterator();
        while (it.hasNext()) {
            RegionTile tile = it.next();
            if (!evictable.test(tile)) continue;
            it.remove();
            remember(tile.key, null);
            listener.onEvict(tile);
            return true;
        }
        return false;
    }
    // ================================================================
    //  Tile
    // ================================================================

    /**
     * One 512×512 region tile. Lifecycle:
     * <ol>
     *   <li>Created transparent; {@code loaded == false} while the disk load
     *       is in flight (captures for the region are deferred until then so
     *       the load result can never overwrite fresh captures).</li>
     *   <li>Pixels painted chunk-by-chunk by {@code ChunkCapturer} (opaque
     *       ARGB for explored chunks; transparent texels show the screen's
     *       void background).</li>
     *   <li>GPU texture created lazily on first draw — tiles that are never
     *       rendered never touch the TextureManager.</li>
     *   <li>Released on LRU eviction or cache close once clean.</li>
     * </ol>
     */
    public static final class RegionTile {

        public final long key;
        private final long resourceSequence = RESOURCE_SEQUENCE.incrementAndGet();
        /** Per-chunk last-capture timestamp (ms); 0 = never captured. */
        private long[] stamps;
        private NativeImage image;
        DynamicTexture tex;
        Identifier texId;

        /** Has unsaved pixel changes. */
        public volatile boolean dirty;
        /** Pixels changed since the last GPU upload. */
        public volatile boolean uploadPending;
        /** A disk load has been submitted for this tile (once per lifetime). */
        public volatile boolean loadRequested;
        /** Disk load completed (or there was nothing on disk). */
        public volatile boolean loaded;
        public boolean saving;
        public boolean writable = true;
        public long revision;


        RegionTile(long key) {
            this.key = key;
        }

        /** Missing and unreadable regions stay transparent without allocating a 1 MiB image.
         * Only a successful disk read or the first live capture needs backing storage. */
        public void restore(LoadedRegion payload) {
            if (loaded || image != null) throw new IllegalStateException("Region already populated");
            if (!payload.empty()) {
                image = new NativeImage(NativeImage.Format.RGBA, WorldMapSize.BLOCKS, WorldMapSize.BLOCKS, false);
                // NativeImage stores the same raw ABGR ints as the region file.
                MemoryUtil.memIntBuffer(image.getPointer(), WorldMapSize.BLOCKS * WorldMapSize.BLOCKS)
                        .put(payload.pixels());
                stamps = payload.stamps().clone();
                uploadPending = true;
            }
            writable = payload.valid();
            loaded = true;
        }

        /** The rest of a newly explored region must stay transparent. */
        public NativeImage imageForCapture() {
            if (!writable) throw new IllegalStateException("Cannot capture into an unreadable region");
            if (image == null) {
                image = new NativeImage(NativeImage.Format.RGBA, WorldMapSize.BLOCKS, WorldMapSize.BLOCKS, true);
                stamps = new long[WorldMapSize.CHUNKS * WorldMapSize.CHUNKS];
            }
            return image;
        }

        public void markCaptured(int index, long timestamp) {
            stamps[index] = timestamp;
            dirty = true;
            revision++;
            uploadPending = true;
        }

        /** Read-only access. Null until there is terrain to sample or draw. */
        public NativeImage image() { return image; }
        public long[] snapshotStamps() { return stamps.clone(); }

        public boolean isLoaded() { return loaded; }
        public boolean isDirty() { return dirty; }

        /** Texture identifier — only valid after {@link #ensureGpu()}. */
        public Identifier textureId() {
            return texId;
        }

        /**
         * Creates and registers the GPU texture on first use. Client thread
         * only. Safe to call repeatedly.
         */
        public void ensureGpu() {
            if (tex != null || image == null) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getTextureManager() == null) return;
            String hex = Long.toHexString(key) + "_" + resourceSequence;
            texId = Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "worldmap/" + hex);
            tex = new DynamicTexture(() -> "worldmap_" + hex, image);
            mc.getTextureManager().register(texId, tex);
            uploadPending = false; // The image constructor already uploaded this revision.
        }

        /** Uploads pending pixels if (and only if) a GPU texture exists. */
        public void flushUpload() {
            if (tex != null && uploadPending) {
                tex.upload();
                uploadPending = false;
            }
        }

        /**
         * Snapshot of the raw pixels for the IO thread. Must be called on
         * the client thread (NativeImage read).
         */
        public int[] snapshotPixels() {
            return image.getPixelsABGR();
        }

        /** Frees GPU and CPU memory after the last required save. */
        public void release() {
            if (tex != null) {
                // Defer GPU texture + backing image release until next frame start so pending GUI blits stay valid.
                com.aurora.client.ui.util.UiLayerCache.retireTexture(texId, tex, image);
                tex = null;
                texId = null;
                image = null;
                stamps = null;
                return;
            }
            if (image != null) {
                image.close();
                image = null;
                stamps = null;
            }
        }
    }
}

