package com.aurora.client.ui.util;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.DynamicTexture;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Decodes large UI preview PNGs (~0.9-1.2 MB) asynchronously on virtual threads so
 * opening Aurora Menu or switching to Overlays/Crosshair never stalls the render thread
 * for 30-50 ms inside synchronous {@code SimpleTexture} PNG decoding.
 *
 * <p>Textures are registered as {@link DynamicTexture}s under private IDs and retired
 * through a 3-frame Vulkan-safe ring on resource reload (glass rule 10).
 */
public final class AsyncPreviewTextures {
    private AsyncPreviewTextures() {}

    public static final Identifier POLAR_OCEAN = Identifier.fromNamespaceAndPath("aurora", "textures/preview/polar_ocean.png");
    public static final Identifier CHERRY_GROVE = Identifier.fromNamespaceAndPath("aurora", "textures/preview/cherry_grove.png");
    public static final Identifier VIOLET_MESA = Identifier.fromNamespaceAndPath("aurora", "textures/preview/violet_mesa.png");
    public static final Identifier BOREALIS = Identifier.fromNamespaceAndPath("aurora", "textures/preview/borealis.png");

    private static final AtomicLong SEQ = new AtomicLong();
    private static final int RING_FRAMES = 3;

    private record Entry(Identifier id, DynamicTexture texture) {}
    private record Decoded(long gen, NativeImage image) {}
    private record Request(long gen) {}

    private static final Object LOCK = new Object();
    private static long generation = 1L;
    private static final Map<Identifier, Entry> READY = new HashMap<>();
    private static final Map<Identifier, Request> IN_FLIGHT = new HashMap<>();
    private static final Map<Identifier, Decoded> DECODED = new HashMap<>();
    private static final Map<Identifier, Long> FAILED = new HashMap<>();

    @SuppressWarnings("unchecked")
    private static final List<Entry>[] RETIRED = new List[RING_FRAMES];
    private static int ringIndex;
    static {
        for (int i = 0; i < RING_FRAMES; i++) RETIRED[i] = new ArrayList<>();
    }

    /** Kicks off a background PNG decode for {@code source} if not already cached or decoding. */
    public static void preload(Identifier source) {
        if (source == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        ResourceManager resources = mc.getResourceManager();
        if (resources == null) return;
        Request req;
        synchronized (LOCK) {
            long gen = generation;
            if (READY.containsKey(source) || DECODED.containsKey(source) || IN_FLIGHT.containsKey(source)) return;
            Long failedGen = FAILED.get(source);
            if (failedGen != null && failedGen == gen) return;
            req = new Request(gen);
            IN_FLIGHT.put(source, req);
        }
        Thread.ofVirtual().name("Aurora-Preview-" + source.getPath()).start(() -> decodeAsync(source, resources, req));
    }

    private static void decodeAsync(Identifier source, ResourceManager resources, Request req) {
        NativeImage img = null;
        try {
            var opt = resources.getResource(source);
            if (opt.isEmpty()) {
                synchronized (LOCK) {
                    if (IN_FLIGHT.get(source) == req) {
                        IN_FLIGHT.remove(source);
                        if (req.gen() == generation) FAILED.put(source, req.gen());
                    }
                }
                return;
            }
            try (InputStream in = opt.get().open()) {
                img = NativeImage.read(in);
            }
            NativeImage toClose = null;
            synchronized (LOCK) {
                if (IN_FLIGHT.get(source) == req) IN_FLIGHT.remove(source);
                if (req.gen() == generation) {
                    Decoded prev = DECODED.put(source, new Decoded(req.gen(), img));
                    img = null;
                    if (prev != null) toClose = prev.image();
                } else {
                    toClose = img;
                    img = null;
                }
            }
            if (toClose != null) {
                try { toClose.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable e) {
            if (img != null) {
                try { img.close(); } catch (Throwable ignored) {}
            }
            boolean logFail;
            synchronized (LOCK) {
                if (IN_FLIGHT.get(source) == req) IN_FLIGHT.remove(source);
                logFail = req.gen() == generation;
                if (logFail) FAILED.put(source, req.gen());
            }
            if (logFail) {
                AuroraClient.LOGGER.warn("[Preview] Async decode failed for {}; using vanilla loader", source, e);
            }
        }
    }

    /**
     * Render-thread lookup: returns the registered texture {@link Identifier} if ready,
     * uploads an already-decoded {@link NativeImage} immediately (~0.25 ms), falls back to
     * {@code source} on decode failure, or starts async decoding and returns {@code null}
     * while the background thread finishes.
     */
    public static Identifier resolveOrNull(Identifier source) {
        if (source == null) return null;
        Decoded decoded = null;
        long gen;
        synchronized (LOCK) {
            gen = generation;
            Entry ready = READY.get(source);
            if (ready != null) return ready.id();
            Long failedGen = FAILED.get(source);
            if (failedGen != null && failedGen == gen) return source;
            decoded = DECODED.remove(source);
        }
        if (decoded != null) {
            if (decoded.gen() == gen) {
                return registerOnRenderThread(source, decoded.image(), gen);
            }
            try { decoded.image().close(); } catch (Throwable ignored) {}
        }
        preload(source);
        return null;
    }

    /** Uploads at most one already-decoded preview texture during an idle frame. Returns true if work was done. */
    public static boolean uploadOneReady() {
        Identifier key = null;
        Decoded decoded = null;
        long gen;
        synchronized (LOCK) {
            gen = generation;
            var it = DECODED.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                it.remove();
                if (e.getValue() != null && e.getValue().gen() == gen) {
                    key = e.getKey();
                    decoded = e.getValue();
                    break;
                } else if (e.getValue() != null && e.getValue().image() != null) {
                    try { e.getValue().image().close(); } catch (Throwable ignored) {}
                }
            }
        }
        if (decoded != null) {
            registerOnRenderThread(key, decoded.image(), gen);
            return true;
        }
        return false;
    }

    /** True while any async decode is still running or awaiting upload. */
    public static boolean hasPendingWork() {
        synchronized (LOCK) {
            return !IN_FLIGHT.isEmpty() || !DECODED.isEmpty();
        }
    }

    private static Identifier registerOnRenderThread(Identifier source, NativeImage img, long expectedGen) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) {
            try { img.close(); } catch (Throwable ignored) {}
            return source;
        }
        long seq = SEQ.incrementAndGet();
        Identifier id = Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "async_preview/" + seq);
        DynamicTexture tex = null;
        try {
            tex = new DynamicTexture(() -> "aurora_preview_" + seq, img);
            img = null; // Owned by DynamicTexture now.
            tex.register(mc.getTextureManager(), id);
            Entry entry = new Entry(id, tex);
            synchronized (LOCK) {
                if (generation != expectedGen) {
                    RETIRED[ringIndex].add(entry);
                    return source;
                }
                Entry old = READY.put(source, entry);
                if (old != null) RETIRED[ringIndex].add(old);
            }
            return id;
        } catch (Throwable e) {
            if (tex != null) {
                try { mc.getTextureManager().release(id); } catch (Throwable ignored) {}
                try { tex.close(); } catch (Throwable ignored) {}
            } else if (img != null) {
                try { img.close(); } catch (Throwable ignored) {}
            }
            synchronized (LOCK) {
                if (generation == expectedGen) FAILED.put(source, expectedGen);
            }
            AuroraClient.LOGGER.warn("[Preview] Render-thread registration failed for {}; using vanilla loader", source, e);
            return source;
        }
    }

    /** Called on resource reload (ShaderLoad.markApplied): retires cached textures safely across 3 frames. */
    public static void invalidate() {
        List<NativeImage> toClose = new ArrayList<>();
        synchronized (LOCK) {
            generation++;
            FAILED.clear();
            IN_FLIGHT.clear();
            for (Decoded d : DECODED.values()) {
                if (d != null && d.image() != null) toClose.add(d.image());
            }
            DECODED.clear();
            if (!READY.isEmpty()) {
                RETIRED[ringIndex].addAll(READY.values());
                READY.clear();
            }
        }
        for (NativeImage img : toClose) {
            try { img.close(); } catch (Throwable ignored) {}
        }
    }

    /** Advances the 3-frame retirement ring on each frame boundary (Vulkan-safe, glass rule 10). */
    public static void beginFrame() {
        ringIndex = (ringIndex + 1) % RING_FRAMES;
        List<Entry> due = RETIRED[ringIndex];
        if (due.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        var tm = mc != null ? mc.getTextureManager() : null;
        for (Entry e : due) {
            if (tm != null) {
                try { tm.release(e.id()); } catch (Throwable ignored) {}
            }
            try { e.texture().close(); } catch (Throwable ignored) {}
        }
        due.clear();
    }
}
