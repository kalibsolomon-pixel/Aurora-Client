package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.health.MixinHealth;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thumbnail capture and lazy GPU texture cache for Memory's library (ADR 0012).
 *
 * <p><b>Capture:</b> queued from Save Clip, Start Recording, or Save Range and
 * executed inside {@code GuiRendererGlassMixin} right after the world renders
 * and before the GUI/HUD is drawn. Uses {@link Screenshot#takeScreenshot}
 * (async readback, never stalling the render thread), downscales to
 * {@value MemoryLibrary#THUMBNAIL_TARGET_WIDTH} px wide on
 * {@link MemoryRecorder#WORKER}, and atomically writes {@code <clip file>.png}.
 *
 * <p><b>Display cache:</b> decodes sidecar PNGs off-thread on demand, uploads
 * bounded batches on the render thread, and defers all GPU texture releases to
 * {@link #drainRetired()} inside {@code UiLayerCache.beginFrame()} (glass rule 10).
 */
public final class MemoryThumbnails {
    private static final int MAX_CACHED = 48;
    private static final int UPLOADS_PER_FRAME = 3;
    private static final long CAPTURE_TIMEOUT_MS = 15_000L;
    private static final long WORLD_READY_FALLBACK_MS = 4_000L;
    private static final int WORLD_WARMUP_FRAMES = 20;

    private static final AtomicLong SEQ = new AtomicLong();

    /** Lazily created decode pool with idle timeout so zero thumbnail threads exist outside the library. */
    private static final class DecodePool {
        static final ExecutorService EXECUTOR = create();
        private static ExecutorService create() {
            ThreadPoolExecutor exec = new ThreadPoolExecutor(2, 2, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
                Thread t = new Thread(r, "Aurora-Memory-Thumbs");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });
            exec.allowCoreThreadTimeOut(true);
            return exec;
        }
    }

    public record LoadedTexture(Identifier id, DynamicTexture texture, int width, int height) {}

    private record Decoded(Path clipFile, NativeImage image) {}

    private record Retired(Identifier id, DynamicTexture texture) {}

    // ---- Capture state ----

    private static final List<CaptureHandle> PENDING = new ArrayList<>();
    private static volatile boolean hasPending;

    /**
     * Links an in-flight world-frame capture with the final clip or recording file
     * path. All file writes and state transitions run on {@link MemoryRecorder#WORKER}.
     */
    public static final class CaptureHandle {
        private final boolean waitForWorld;
        private final long createdMs = System.currentTimeMillis();
        private int worldFrames;

        // Accessed exclusively on MemoryRecorder.WORKER.
        private Path targetFile;
        private boolean isRecordingTarget;
        private boolean discarded;
        private boolean writtenToRecording;
        private NativeImage scaledImage;

        private CaptureHandle(boolean waitForWorld) {
            this.waitForWorld = waitForWorld;
        }

        /** Binds this capture to a finished clip file (or null to discard). Call on {@link MemoryRecorder#WORKER}. */
        public void bindOrDiscard(Path clipFile) {
            if (clipFile == null) {
                discard();
                return;
            }
            targetFile = clipFile;
            isRecordingTarget = false;
            flushIfReady();
        }

        /**
         * Binds this capture to an active {@code .recording} file so the thumbnail
         * is persisted immediately and survives crashes. Call on {@link MemoryRecorder#WORKER}.
         */
        public void bindRecording(Path recordingFile) {
            if (recordingFile == null || discarded) return;
            targetFile = recordingFile;
            isRecordingTarget = true;
            flushIfReady();
        }

        /**
         * Called on {@link MemoryRecorder#WORKER} after {@code MemoryRecordingFile.finish}
         * completes. If the thumbnail was already written beside the {@code .recording}
         * file, {@code finish} already moved or deleted it; otherwise we write directly
         * to {@code finalClip} or discard.
         */
        public void onRecordingFinished(Path finalClip) {
            if (writtenToRecording) {
                if (finalClip != null) notifyWritten(finalClip);
                discard();
                return;
            }
            if (finalClip == null) {
                discard();
            } else {
                targetFile = finalClip;
                isRecordingTarget = false;
                flushIfReady();
            }
        }

        /** Cancels and releases any captured image. Call on {@link MemoryRecorder#WORKER}. */
        public void discard() {
            discarded = true;
            if (scaledImage != null) {
                scaledImage.close();
                scaledImage = null;
            }
        }

        /** Delivers a downscaled thumbnail owned by this handle. Runs on {@link MemoryRecorder#WORKER}. */
        void deliver(NativeImage image) {
            if (discarded || image == null) {
                if (image != null) image.close();
                return;
            }
            if (scaledImage != null) scaledImage.close();
            scaledImage = image;
            flushIfReady();
        }

        private void flushIfReady() {
            if (discarded || targetFile == null || scaledImage == null) return;
            NativeImage image = scaledImage;
            scaledImage = null;
            try (image) {
                writeSidecar(targetFile, image);
                if (isRecordingTarget) {
                    writtenToRecording = true;
                } else {
                    notifyWritten(targetFile);
                }
            } catch (IOException | RuntimeException e) {
                AuroraClient.LOGGER.warn("Memory could not write thumbnail for {}", targetFile, e);
            }
        }
    }

    // ---- Display cache state ----

    private static final Queue<Retired> RETIRED = new ConcurrentLinkedQueue<>();
    private static final Queue<Path> PENDING_INVALIDATIONS = new ConcurrentLinkedQueue<>();
    private static final Object DECODE_LOCK = new Object();
    private static long generation;
    private static final Queue<Decoded> READY_UPLOADS = new ArrayDeque<>();
    private static final Set<Path> IN_FLIGHT = new HashSet<>();
    private static final Set<Path> MISSING = new HashSet<>();
    // Render-thread-only bounded access-ordered LRU cache.
    private static final LinkedHashMap<Path, LoadedTexture> CACHE = new LinkedHashMap<>(32, 0.75f, true);
    private static volatile boolean hasCachedTextures;

    private MemoryThumbnails() {}

    /**
     * Queues a world-only frame capture for the next eligible render frame.
     * Safe to call from the client thread.
     */
    public static CaptureHandle requestCapture(boolean waitForWorld) {
        CaptureHandle handle = new CaptureHandle(waitForWorld);
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return handle;
        if (MixinHealth.failed("GuiRendererGlassMixin")) {
            // Fallback when the pre-GUI hook is unavailable: grab directly on the client thread.
            mc.execute(() -> {
                if (mc.level == null) {
                    MemoryRecorder.WORKER.execute(handle::discard);
                    return;
                }
                captureNow(mc, List.of(handle));
            });
            return handle;
        }
        synchronized (PENDING) {
            PENDING.add(handle);
            hasPending = true;
        }
        return handle;
    }

    /**
     * Runs queued thumbnail captures inside {@code GuiRendererGlassMixin} right
     * after the world renders and before the GUI/HUD is drawn. Fast-paths with
     * one volatile read when idle.
     */
    public static void runPendingCaptures() {
        if (!hasPending) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;

        List<CaptureHandle> ready = null;
        List<CaptureHandle> expired = null;
        long now = System.currentTimeMillis();
        boolean levelReady = mc.level != null && NativeUi.overlay(mc) == null;
        boolean worldSettled = levelReady && mc.player != null && NativeUi.screen(mc) == null;

        synchronized (PENDING) {
            for (Iterator<CaptureHandle> it = PENDING.iterator(); it.hasNext(); ) {
                CaptureHandle handle = it.next();
                if (now - handle.createdMs > CAPTURE_TIMEOUT_MS) {
                    it.remove();
                    if (expired == null) expired = new ArrayList<>(1);
                    expired.add(handle);
                    continue;
                }
                if (!levelReady) continue;
                if (handle.waitForWorld) {
                    if (!worldSettled) continue;
                    handle.worldFrames++;
                    boolean chunksReady = mc.levelRenderer != null && mc.levelRenderer.hasRenderedAllSections();
                    if (!chunksReady && handle.worldFrames < WORLD_WARMUP_FRAMES
                            && now - handle.createdMs < WORLD_READY_FALLBACK_MS) {
                        continue;
                    }
                }
                it.remove();
                if (ready == null) ready = new ArrayList<>(1);
                ready.add(handle);
            }
            hasPending = !PENDING.isEmpty();
        }

        if (expired != null) {
            List<CaptureHandle> toDrop = expired;
            MemoryRecorder.WORKER.execute(() -> {
                for (CaptureHandle h : toDrop) h.discard();
            });
        }
        if (ready != null && !ready.isEmpty()) {
            captureNow(mc, ready);
        }
    }

    private static void captureNow(Minecraft mc, List<CaptureHandle> handles) {
        RenderTarget target = NativeUi.mainTarget(mc);
        if (target == null || target.width <= 0 || target.height <= 0) {
            MemoryRecorder.WORKER.execute(() -> {
                for (CaptureHandle h : handles) h.discard();
            });
            return;
        }
        try {
            Screenshot.takeScreenshot(target, raw -> MemoryRecorder.WORKER.execute(() -> {
                try (NativeImage frame = raw) {
                    if (handles.size() == 1) {
                        handles.get(0).deliver(downscale(frame, MemoryLibrary.THUMBNAIL_TARGET_WIDTH));
                    } else {
                        for (CaptureHandle h : handles) {
                            h.deliver(downscale(frame, MemoryLibrary.THUMBNAIL_TARGET_WIDTH));
                        }
                    }
                } catch (Throwable t) {
                    AuroraClient.LOGGER.warn("Memory could not scale captured thumbnail", t);
                    for (CaptureHandle h : handles) h.discard();
                }
            }));
        } catch (RuntimeException e) {
            AuroraClient.LOGGER.warn("Memory could not read back a thumbnail frame", e);
            MemoryRecorder.WORKER.execute(() -> {
                for (CaptureHandle h : handles) h.discard();
            });
        }
    }

    private static void writeSidecar(Path clipFile, NativeImage image) throws IOException {
        Path thumb = MemoryLibrary.thumbnailPath(clipFile);
        Path dir = thumb.getParent();
        if (dir != null) Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, "memory-thumb-", ".png.tmp");
        try {
            image.writeToFile(tmp);
            Files.move(tmp, thumb, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Marks {@code clipFile} as freshly having a thumbnail so an open library screen picks it up. */
    public static void notifyWritten(Path clipFile) {
        if (clipFile == null) return;
        synchronized (DECODE_LOCK) {
            MISSING.remove(clipFile);
        }
        if (hasCachedTextures) PENDING_INVALIDATIONS.add(clipFile);
    }

    /** Invalidates any cached thumbnail for {@code clipFile} safely (GPU release deferred to next frame). */
    public static void invalidate(Path clipFile) {
        if (clipFile == null) return;
        synchronized (DECODE_LOCK) {
            MISSING.remove(clipFile);
        }
        if (hasCachedTextures) PENDING_INVALIDATIONS.add(clipFile);
    }

    /**
     * Returns the cached GPU texture for {@code clipFile} if loaded, or queues
     * an off-thread decode and returns null. Performs zero file IO on the render thread.
     */
    public static LoadedTexture request(Path clipFile) {
        if (clipFile == null) return null;
        drainInvalidations();
        LoadedTexture cached = CACHE.get(clipFile);
        if (cached != null) return cached;

        long reqGen;
        synchronized (DECODE_LOCK) {
            if (MISSING.contains(clipFile) || !IN_FLIGHT.add(clipFile)) return null;
            reqGen = generation;
        }

        Path thumbPath = MemoryLibrary.thumbnailPath(clipFile);
        DecodePool.EXECUTOR.execute(() -> {
            synchronized (DECODE_LOCK) {
                if (reqGen != generation) return;
            }
            NativeImage image = null;
            try {
                if (!Files.isRegularFile(thumbPath)) {
                    synchronized (DECODE_LOCK) {
                        if (reqGen == generation) {
                            IN_FLIGHT.remove(clipFile);
                            MISSING.add(clipFile);
                        }
                    }
                    return;
                }
                NativeImage raw;
                try (InputStream in = Files.newInputStream(thumbPath)) {
                    raw = NativeImage.read(in);
                }
                if (raw.getWidth() > MemoryLibrary.THUMBNAIL_TARGET_WIDTH) {
                    try (raw) {
                        image = downscale(raw, MemoryLibrary.THUMBNAIL_TARGET_WIDTH);
                    }
                } else {
                    // Already at thumbnail size: force opaque alpha in place without a second NativeImage allocation.
                    makeOpaqueInPlace(raw);
                    image = raw;
                }
                synchronized (DECODE_LOCK) {
                    if (reqGen != generation) return;
                    READY_UPLOADS.add(new Decoded(clipFile, image));
                    image = null; // ownership transferred to upload queue
                }
            } catch (Throwable t) {
                synchronized (DECODE_LOCK) {
                    if (reqGen == generation) {
                        IN_FLIGHT.remove(clipFile);
                        MISSING.add(clipFile);
                    }
                }
                AuroraClient.LOGGER.debug("Memory could not decode thumbnail {}", thumbPath, t);
            } finally {
                if (image != null) image.close();
            }
        });
        return null;
    }

    /** Uploads ready decoded thumbnails to GPU textures (call once per frame on render thread). */
    public static void pumpUploads() {
        drainInvalidations();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;
        int budget = UPLOADS_PER_FRAME;
        while (budget-- > 0) {
            Decoded ready;
            synchronized (DECODE_LOCK) {
                ready = READY_UPLOADS.poll();
                if (ready == null) break;
                IN_FLIGHT.remove(ready.clipFile());
            }
            NativeImage img = ready.image();
            long seq = SEQ.incrementAndGet();
            Identifier texId = Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "memory_thumb/" + seq);
            DynamicTexture tex = new DynamicTexture(() -> "aurora_memory_thumb_" + seq, img);
            mc.getTextureManager().register(texId, tex);
            LoadedTexture prev = CACHE.put(ready.clipFile(),
                    new LoadedTexture(texId, tex, img.getWidth(), img.getHeight()));
            hasCachedTextures = true;
            if (prev != null) RETIRED.add(new Retired(prev.id(), prev.texture()));
            evictIfOverCap();
        }
    }

    /** Retires all cached thumbnail textures safely (actual GPU free happens in {@link #drainRetired()}). */
    public static void retireAll() {
        drainInvalidations();
        for (LoadedTexture lt : CACHE.values()) {
            RETIRED.add(new Retired(lt.id(), lt.texture()));
        }
        CACHE.clear();
        hasCachedTextures = false;
        synchronized (DECODE_LOCK) {
            generation++;
            IN_FLIGHT.clear();
            MISSING.clear();
            Decoded pending;
            while ((pending = READY_UPLOADS.poll()) != null) {
                pending.image().close();
            }
        }
    }

    /** Frees retired textures at the start of the next frame (called from {@code UiLayerCache.beginFrame()}). */
    public static void drainRetired() {
        if (RETIRED.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;
        Retired r;
        while ((r = RETIRED.poll()) != null) {
            try {
                mc.getTextureManager().release(r.id());
            } catch (Throwable ignored) {}
            try {
                r.texture().close();
            } catch (Throwable ignored) {}
        }
    }

    private static void drainInvalidations() {
        Path p;
        while ((p = PENDING_INVALIDATIONS.poll()) != null) {
            LoadedTexture prev = CACHE.remove(p);
            if (prev != null) RETIRED.add(new Retired(prev.id(), prev.texture()));
        }
        if (CACHE.isEmpty()) hasCachedTextures = false;
    }

    private static void evictIfOverCap() {
        Iterator<Map.Entry<Path, LoadedTexture>> it = CACHE.entrySet().iterator();
        while (CACHE.size() > MAX_CACHED && it.hasNext()) {
            Map.Entry<Path, LoadedTexture> oldest = it.next();
            LoadedTexture lt = oldest.getValue();
            RETIRED.add(new Retired(lt.id(), lt.texture()));
            it.remove();
        }
    }

    /**
     * Box-average downscale to {@code targetWidth} wide, preserving aspect ratio
     * and forcing opaque alpha. Channel-order independent across ARGB/ABGR.
     */
    private static NativeImage downscale(NativeImage src, int targetWidth) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        MemoryLibrary.Size sz = MemoryLibrary.scaledSize(sw, sh, targetWidth);
        int dw = sz.width();
        int dh = sz.height();
        if (dw == sw && dh == sh) return copyOpaque(src);

        NativeImage dst = new NativeImage(NativeImage.Format.RGBA, dw, dh, false);
        try {
            for (int y = 0; y < dh; y++) {
                int y0 = y * sh / dh;
                int y1 = Math.max(y0 + 1, Math.min(sh, (y + 1) * sh / dh));
                int stepY = Math.max(1, (y1 - y0) / 4);
                for (int x = 0; x < dw; x++) {
                    int x0 = x * sw / dw;
                    int x1 = Math.max(x0 + 1, Math.min(sw, (x + 1) * sw / dw));
                    int stepX = Math.max(1, (x1 - x0) / 4);
                    int c0 = 0, c1 = 0, c2 = 0, n = 0;
                    for (int sy = y0; sy < y1; sy += stepY) {
                        for (int sx = x0; sx < x1; sx += stepX) {
                            int p = src.getPixel(sx, sy);
                            c0 += p & 0xFF;
                            c1 += (p >>> 8) & 0xFF;
                            c2 += (p >>> 16) & 0xFF;
                            n++;
                        }
                    }
                    int out = 0xFF000000 | ((c2 / n) << 16) | ((c1 / n) << 8) | (c0 / n);
                    dst.setPixel(x, y, out);
                }
            }
            return dst;
        } catch (Throwable t) {
            dst.close();
            throw t;
        }
    }

    private static void makeOpaqueInPlace(NativeImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = img.getPixel(x, y);
                if ((p & 0xFF000000) != 0xFF000000) img.setPixel(x, y, p | 0xFF000000);
            }
        }
    }

    private static NativeImage copyOpaque(NativeImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        NativeImage dst = new NativeImage(NativeImage.Format.RGBA, w, h, false);
        try {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    dst.setPixel(x, y, src.getPixel(x, y) | 0xFF000000);
                }
            }
            return dst;
        } catch (Throwable t) {
            dst.close();
            throw t;
        }
    }
}
