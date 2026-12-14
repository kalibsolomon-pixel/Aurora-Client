package com.aurora.client.worldmap.cache;

import com.aurora.client.AuroraClient;
import com.mojang.blaze3d.platform.NativeImage;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * Far-zoom overview layer: a 64×64 box-downsampled copy of every 512×512
 * region tile in a large dedicated LRU (16 KB per region). A tile becomes
 * renderable only after a full-image paint — a one-shot disk load of its
 * region, or a downsample of an already-resident full-res tile. Per-chunk
 * capture refreshes update loaded tiles but never promote unloaded ones
 * (4 of 4096 texels is not an overview). Derived data: never persisted,
 * dropped with the dimension context. Client thread only.
 */
public final class OverviewCache {
    private static final java.util.concurrent.atomic.AtomicLong RESOURCE_SEQUENCE = new java.util.concurrent.atomic.AtomicLong();

    /** One-shot full-paint logging when {@code -Daurora.worldmap.debugTiles=true}. */
    static final boolean DEBUG_TILES = Boolean.getBoolean("aurora.worldmap.debugTiles");
    /** Overview texels per region side. */
    public static final int SIZE = 64;
    /** Blocks per overview texel (512 / 64). */
    public static final int DOWN = WorldMapSize.BLOCKS / SIZE;
    /** Tile budget: 2048 × 16 KB ≈ 32 MB. */
    private static final int CAPACITY = 2048;

    private final Long2ObjectLinkedOpenHashMap<OverviewTile> tiles = new Long2ObjectLinkedOpenHashMap<>(256);

    /** Returns the tile for {@code key}, creating an unloaded one when absent. */
    public OverviewTile acquire(long key) {
        OverviewTile tile = tiles.getAndMoveToLast(key);
        if (tile == null) {
            tile = new OverviewTile(key);
            tiles.put(key, tile);
            if (tiles.size() > CAPACITY) tiles.removeFirst().release();
        }
        return tile;
    }

    /** Like {@link #acquire} but never creates and still updates LRU order. */
    public OverviewTile peek(long key) {
        return tiles.getAndMoveToLast(key);
    }

    /** Releases every tile (dimension/scope switch, disconnect). */
    public void closeAll() {
        while (!tiles.isEmpty()) tiles.removeFirst().release();
    }

    /** A future full paint reads the latest resident pixels. Until then a partial
     * paint would be discarded, so capture alone never creates overview tiles. */
    public void paintChunk(long key, int chunkLx, int chunkLz, NativeImage src) {
        OverviewTile tile = peek(key);
        if (tile != null && tile.isLoaded()) tile.paintChunk(chunkLx, chunkLz, src);
    }

    /** Refreshes a whole overview from a full-res tile image (after disk load). */
    public void repaint(long key, NativeImage src) {
        acquire(key).paintFull(src, "resident-repaint");
    }

    /** One 64×64 downsampled region; lifecycle mirrors {@code RegionTile}. */
    public static final class OverviewTile {

        public final long key;
        private final long resourceSequence = RESOURCE_SEQUENCE.incrementAndGet();
        NativeImage image;
        DynamicTexture tex;
        Identifier texId;
        /** This tile's data source was resolved — resident-tile downsample or
         *  disk load submission (once per lifetime). */
        public volatile boolean loadRequested;
        volatile boolean loaded;
        volatile boolean uploadPending;
        private boolean empty;
        /** One-shot debug logging latch ({@link #DEBUG_TILES}). */
        boolean loggedFullPaint;

        OverviewTile(long key) {
            this.key = key;
        }

        public boolean isLoaded() {
            return loaded;
        }

        public boolean needsUpload() { return uploadPending; }
        public boolean isEmpty() { return empty; }
        public void resolveEmpty() {
            if (image != null) image.fillRect(0, 0, SIZE, SIZE, 0);
            loaded = true; empty = true; uploadPending = true;
        }

        /** Texture identifier — only valid after {@link #ensureGpu()}. */
        public Identifier textureId() {
            return texId;
        }

        /** Creates and registers the GPU texture on first use. Client thread only. */
        public void ensureGpu() {
            if (tex != null || image == null) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getTextureManager() == null) return;
            String hex = Long.toHexString(key) + "_" + resourceSequence;
            texId = Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "worldmap/ov_" + hex);
            tex = new DynamicTexture(() -> "worldmap_ov_" + hex, image);
            mc.getTextureManager().register(texId, tex);
            tex.upload();
            uploadPending = false;
        }

        /** Uploads pending pixels if (and only if) a GPU texture exists. */
        public void flushUpload() {
            if (tex != null && uploadPending) {
                tex.upload();
                uploadPending = false;
            }
        }

        /** Frees GPU + CPU memory. */
        public void release() {
            if (tex != null) {
                try {
                    // TextureManager.release also closes the texture.
                    Minecraft.getInstance().getTextureManager().release(texId);
                } catch (Throwable ignored) {
                }
                tex = null;
                texId = null;
            }
            if (image != null) {
                image.close();
                image = null;
            }
        }

        /** A first partial update needs transparent neighbours. Full paints overwrite every pixel. */
        private void ensureImage(boolean clear) {
            if (image == null) image = new NativeImage(NativeImage.Format.RGBA, SIZE, SIZE, clear);
        }

        public void paintResident(RegionCache.RegionTile region) {
            if (region.image() == null) resolveEmpty();
            else paintFull(region.image(), "resident");
        }

        /** Full repaint from the full-res tile image (ARGB reads). */
        void paintFull(NativeImage src, String source) {
            ensureImage(false);
            for (int ty = 0; ty < SIZE; ty++) {
                for (int tx = 0; tx < SIZE; tx++) {
                    image.setPixel(tx, ty, average(src, tx << 3, ty << 3));
                }
            }
            finishFullPaint(source);
        }

        /**
         * Repaints the 2×2 texels covered by one 16×16-block chunk. Live
         * refresh only — never marks the tile loaded (4 texels of 4096 is
         * not a renderable overview; the bulk paints do that).
         */
        void paintChunk(int chunkLx, int chunkLz, NativeImage src) {
            ensureImage(true);
            int tx0 = chunkLx << 1, tz0 = chunkLz << 1;
            for (int tz = tz0; tz < tz0 + 2; tz++) {
                for (int tx = tx0; tx < tx0 + 2; tx++) {
                    image.setPixel(tx, tz, average(src, tx << 3, tz << 3));
                }
            }
            finishPartialPaint();
        }

        /** Full repaint from an ABGR disk payload (the .wmr pixel layout). */
        public void paintAbgr(int[] abgr, String source) {
            ensureImage(false);
            for (int ty = 0; ty < SIZE; ty++) {
                for (int tx = 0; tx < SIZE; tx++) {
                    int a = 0, g = 0;
                    long redBlue = 0;
                    for (int y = 0; y < 8; y++) {
                        int row = ((ty << 3) + y) << 9; // BLOCKS == 512 wide
                        for (int x = 0; x < 8; x++) {
                            int p = abgr[row + (tx << 3) + x];
                            if (p == 0) continue;
                            int pa = p >>> 24;
                            a += pa;
                            // Weight both channels together. Each sum fits in 22 bits,
                            // so red (low word) cannot carry into blue (high word).
                            redBlue += (((long) (p & 0xFF0000) << 16) | (p & 255)) * pa;
                            g += ((p >>> 8) & 0xFF) * pa;
                        }
                    }
                    image.setPixel(tx, ty, pack(a, (int) redBlue, g, (int) (redBlue >>> 32)));
                }
            }
            finishFullPaint(source);
        }

        /** Full-image paint: the tile is now complete and renderable. */
        private void finishFullPaint(String source) {
            loaded = true;
            empty = false;
            uploadPending = true;
            if (DEBUG_TILES && !loggedFullPaint) {
                loggedFullPaint = true;
                logPaintSummary(source);
            }
        }

        /**
         * Debug aid for the far-zoom color-flood investigation: logs this
         * tile's key, paint source and average painted color once per
         * lifetime. Many tiles logging identical averages would mean the
         * content pipeline is feeding every tile the same pixels — the
         * exact "one tile's color floods the map" signature.
         */
        private void logPaintSummary(String source) {
            long r = 0, g = 0, b = 0;
            int opaque = 0;
            for (int ty = 0; ty < SIZE; ty++) {
                for (int tx = 0; tx < SIZE; tx++) {
                    int p = image.getPixel(tx, ty); // ARGB
                    if ((p >>> 24) == 0) continue;
                    opaque++;
                    r += (p >>> 16) & 0xFF;
                    g += (p >>> 8) & 0xFF;
                    b += p & 0xFF;
                }
            }
            String where = Long.toHexString(key) + " (" + RegionCache.regionX(key)
                    + "," + RegionCache.regionZ(key) + ")";
            if (opaque == 0) {
                AuroraClient.LOGGER.info("[WorldMap] ov paint {} src={} fully transparent", where, source);
            } else {
                AuroraClient.LOGGER.info("[WorldMap] ov paint {} src={} avgRGB=({},{},{}) opaque={}/{}",
                        where, source, r / opaque, g / opaque, b / opaque, opaque, SIZE * SIZE);
            }
        }

        /** Partial (per-chunk) refresh: upload only; load state is unchanged. */
        private void finishPartialPaint() {
            empty = false;
            uploadPending = true;
        }

        /** Alpha-weighted 8×8 average read as ARGB via {@code getPixel}. */
        private static int average(NativeImage src, int x0, int y0) {
            int a = 0, r = 0, g = 0, b = 0;
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int p = src.getPixel(x0 + x, y0 + y);
                    if (p == 0) continue;
                    int pa = p >>> 24;
                    a += pa;
                    r += ((p >>> 16) & 0xFF) * pa;        // ARGB
                    g += ((p >>> 8) & 0xFF) * pa;
                    b += (p & 0xFF) * pa;
                }
            }
            return pack(a, r, g, b);
        }

        /** Packs weighted sums into an opaque ARGB texel (transparent under 15% cover). */
        private static int pack(int a, int r, int g, int b) {
            // Each weighted channel is bounded by 64 * 255 * 255.
            if (a < 64 * 255 * 15 / 100) return 0;
            int rr = (r + a / 2) / a;
            int gg = (g + a / 2) / a;
            int bb = (b + a / 2) / a;
            return 0xFF000000 | (rr << 16) | (gg << 8) | bb;
        }
    }
}
