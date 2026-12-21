package com.aurora.client.screenshot;

import com.aurora.client.AuroraClient;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import com.aurora.client.adapter.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Asynchronous PNG thumbnail/preview decoding, deferred GPU texture disposal
 * (obeying rendering rule 10: textures are retired and freed at the start of
 * the next frame inside {@code beginFrame()}), non-destructive cropping and redaction, and
 * OS image clipboard copy.
 */
public final class ScreenshotIO {
    private static final Logger LOGGER = LoggerFactory.getLogger("Aurora");
    private static final int MAX_CACHED_THUMBS = 36;
    private static final int THUMB_MAX_W = 280;
    private static final int THUMB_MAX_H = 160;
    private static final int PREVIEW_MAX_W = 960;
    private static final int PREVIEW_MAX_H = 540;

    private static final AtomicLong SEQ = new AtomicLong();
    private static final ExecutorService PREVIEWS = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Aurora-Preview").factory());
    private static final ExecutorService CLIPBOARD = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Aurora-Clipboard").factory());
    private static final ExecutorService IO_POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "Aurora-ScreenshotIO");
        t.setDaemon(true);
        return t;
    });

    public record LoadedTexture(Identifier id, DynamicTexture texture, int width, int height, int sourceWidth, int sourceHeight) {}

    private record DecodedResult(String key, NativeImage image, int sourceW, int sourceH) {}

    private static final Queue<LoadedTexture> RETIRED = new ConcurrentLinkedQueue<>();
    private static final Object DECODE_LOCK = new Object();
    private static long generation;
    // A slot belongs to a decode until its image is uploaded or closed. Reserve
    // one for a detail preview even when a full grid is scrolling.
    private static final int THUMB_SLOTS = 6;
    private static final ArrayDeque<DecodedResult> READY_UPLOADS = new ArrayDeque<>();
    private static Set<String> requested = new HashSet<>(), previous = new HashSet<>();
    private static final Set<String> IN_FLIGHT = new HashSet<>();
    private static final Set<String> FAILED = new HashSet<>();

    // Render-thread-only bounded LRU cache (access-ordered)
    private static final LinkedHashMap<String, LoadedTexture> CACHE = new LinkedHashMap<>(32, 0.75f, true);

    private ScreenshotIO() {}

    /**
     * Frees textures retired during previous frames. Invoked once per frame
     * from {@code UiLayerCache.beginFrame()} before any new blits are queued.
     */
    public static void drainRetired() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;
        LoadedTexture retired;
        while ((retired = RETIRED.poll()) != null) {
            try {
                mc.getTextureManager().release(retired.id());
            } catch (Throwable ignored) {}
            retired.texture().close();
        }
    }

    /** Uploads any decoded images ready from the worker pool (call on render thread). */
    public static void pumpUploads() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;
        synchronized (DECODE_LOCK) {
            var reusable = previous;
            previous = requested;
            requested = reusable;
            requested.clear();
            for (var iterator = READY_UPLOADS.iterator(); iterator.hasNext();) {
                var result = iterator.next();
                if (previous.contains(result.key())) continue;
                iterator.remove();
                IN_FLIGHT.remove(result.key());
                result.image().close();
            }
        }
        int budget = 3; // cap per-frame uploads so scrolling stays smooth
        while (budget-- > 0) {
            DecodedResult ready;
            synchronized (DECODE_LOCK) {
                ready = READY_UPLOADS.poll();
                if (ready == null) break;
                IN_FLIGHT.remove(ready.key());
            }
            NativeImage img = ready.image();
            long seq = SEQ.incrementAndGet();
            Identifier texId = Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "screenshots/" + seq);
            DynamicTexture tex = new DynamicTexture(() -> "aurora_screenshot_" + seq, img);
            tex.register(mc.getTextureManager(), texId);
            LoadedTexture prev = CACHE.put(ready.key(),
                    new LoadedTexture(texId, tex, img.getWidth(), img.getHeight(), ready.sourceW(), ready.sourceH()));
            if (prev != null) RETIRED.add(prev);
            evictIfOverCap();
        }
    }

    /** Requests a thumbnail texture for {@code entry}; returns null while decoding asynchronously. */
    public static LoadedTexture thumbnail(ScreenshotIndex.Entry entry) {
        return request(entry, false);
    }

    /** Requests a higher-resolution preview texture for {@code entry}; returns null while decoding. */
    public static LoadedTexture preview(ScreenshotIndex.Entry entry) {
        return request(entry, true);
    }

    public static boolean previewFailed(ScreenshotIndex.Entry entry) {
        synchronized (DECODE_LOCK) {
            return FAILED.contains(textureKey(entry, true));
        }
    }

    private static String textureKey(ScreenshotIndex.Entry entry, boolean large) {
        return (large ? "L:" : "T:") + entry.path() + ":" + entry.modifiedMs();
    }

    private static LoadedTexture request(ScreenshotIndex.Entry entry, boolean large) {
        if (entry == null) return null;
        String key = textureKey(entry, large);
        LoadedTexture cached = CACHE.get(key);
        if (cached != null) return cached;
        long requestGeneration;
        synchronized (DECODE_LOCK) {
            if (FAILED.contains(key)) return null;
            if (IN_FLIGHT.contains(key)) {
                requested.add(key);
                return null;
            }
            if (IN_FLIGHT.size() >= THUMB_SLOTS + (large ? 1 : 0)) return null;
            IN_FLIGHT.add(key);
            requested.add(key);
            requestGeneration = generation;
        }

        int maxW = large ? PREVIEW_MAX_W : THUMB_MAX_W;
        int maxH = large ? PREVIEW_MAX_H : THUMB_MAX_H;
        Path path = entry.path();
        (large ? PREVIEWS : IO_POOL).execute(() -> {
            synchronized (DECODE_LOCK) {
                if (requestGeneration != generation) return;
                if (!requested.contains(key) && !previous.contains(key)) {
                    IN_FLIGHT.remove(key);
                    return;
                }
            }
            NativeImage scaled = null;
            try {
                int srcW, srcH;
                try (InputStream in = Files.newInputStream(path);
                     NativeImage raw = NativeImage.read(in)) {
                    srcW = raw.getWidth();
                    srcH = raw.getHeight();
                    scaled = downscale(raw, maxW, maxH);
                }
                synchronized (DECODE_LOCK) {
                    if (requestGeneration != generation) return;
                    if (!requested.contains(key) && !previous.contains(key)) {
                        IN_FLIGHT.remove(key);
                        return;
                    }
                    var result = new DecodedResult(key, scaled, srcW, srcH);
                    if (large) READY_UPLOADS.addFirst(result);
                    else READY_UPLOADS.addLast(result);
                    scaled = null; // ownership transferred to the upload queue
                }
            } catch (Throwable t) {
                synchronized (DECODE_LOCK) {
                    if (requestGeneration != generation) return;
                    IN_FLIGHT.remove(key);
                    FAILED.add(key);
                }
                LOGGER.warn("[Screenshots] failed to decode {}: {}", path.getFileName(), t.getMessage());
            } finally {
                if (scaled != null) scaled.close();
            }
        });
        return null;
    }

    /** Retires all cached screenshot textures safely (actual GPU release happens next frame). */
    public static void retireAll() {
        for (LoadedTexture lt : CACHE.values()) {
            RETIRED.add(lt);
        }
        CACHE.clear();
        synchronized (DECODE_LOCK) {
            FAILED.clear();
            invalidateDecodes();
        }
    }

    public static void invalidateDecodes() {
        synchronized (DECODE_LOCK) {
            generation++;
            IN_FLIGHT.clear();
            requested.clear();
            previous.clear();
            DecodedResult pending;
            while ((pending = READY_UPLOADS.poll()) != null) {
                pending.image().close();
            }
        }
    }

    private static void evictIfOverCap() {
        Iterator<Map.Entry<String, LoadedTexture>> it = CACHE.entrySet().iterator();
        while (CACHE.size() > MAX_CACHED_THUMBS && it.hasNext()) {
            Map.Entry<String, LoadedTexture> oldest = it.next();
            RETIRED.add(oldest.getValue());
            it.remove();
        }
    }

    /** Downscales {@code src} into a fresh {@link NativeImage} preserving aspect ratio. */
    private static NativeImage downscale(NativeImage src, int maxW, int maxH) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        double scale = Math.min(1.0, Math.min((double) maxW / sw, (double) maxH / sh));
        int dw = Math.max(1, (int) Math.round(sw * scale));
        int dh = Math.max(1, (int) Math.round(sh * scale));
        NativeImage dst = new NativeImage(NativeImage.Format.RGBA, dw, dh, false);
        try {
            for (int y = 0; y < dh; y++) {
                int sy = Math.min(sh - 1, (int) ((y + 0.5) * sh / dh));
                for (int x = 0; x < dw; x++) {
                    int sx = Math.min(sw - 1, (int) ((x + 0.5) * sw / dw));
                    dst.setPixel(x, y, src.getPixel(sx, sy));
                }
            }
            return dst;
        } catch (Throwable t) {
            dst.close();
            throw t;
        }
    }

    /** Crops {@code source} off-thread into a new sibling PNG and returns the output path. */
    public static CompletableFuture<Path> cropAsync(Path source, float nx0, float ny0, float nx1, float ny1) {
        return CompletableFuture.supplyAsync(() -> {
            try (InputStream in = Files.newInputStream(source);
                 NativeImage raw = NativeImage.read(in)) {
                ScreenshotIndex.CropRect rect = ScreenshotIndex.computeCropRect(
                        raw.getWidth(), raw.getHeight(), nx0, ny0, nx1, ny1);
                if (rect.width() < 4 || rect.height() < 4) {
                    throw new IllegalArgumentException("Crop selection is too small");
                }
                try (NativeImage cropped = new NativeImage(NativeImage.Format.RGBA, rect.width(), rect.height(), false)) {
                    for (int y = 0; y < rect.height(); y++) {
                        for (int x = 0; x < rect.width(); x++) {
                            cropped.setPixel(x, y, raw.getPixel(rect.x() + x, rect.y() + y));
                        }
                    }
                    return ScreenshotIndex.writeCroppedAtomically(source, cropped::writeToFile);
                }
            } catch (Exception e) {
                throw new RuntimeException(e.getMessage(), e);
            }
        }, IO_POOL);
    }

    /** Applies the preview's masks to the full-resolution PNG and exports a new sibling. */
    public static CompletableFuture<Path> redactAsync(ScreenshotIndex.Entry source, int width, int height,
                                                       List<ScreenshotRedaction.Rect> masks) {
        var savedMasks = masks.stream().map(mask -> mask.clamp(width, height))
                .filter(mask -> !mask.empty()).toList();
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (savedMasks.isEmpty()) throw new IOException("Add a redaction mask first");
                checkRedactionSource(source);
                try (InputStream in = Files.newInputStream(source.path());
                     NativeImage raw = NativeImage.read(in)) {
                    checkRedactionSource(source);
                    if (raw.getWidth() != width || raw.getHeight() != height) {
                        throw new IOException("Screenshot dimensions changed. Reopen it to refresh the preview");
                    }
                    ScreenshotRedaction.apply(width, height, savedMasks, raw::setPixel);
                    return ScreenshotIndex.writeRedactedCopy(source.path(), raw::writeToFile);
                }
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, IO_POOL);
    }

    private static void checkRedactionSource(ScreenshotIndex.Entry source) throws IOException {
        var attrs = Files.readAttributes(source.path(), BasicFileAttributes.class);
        if (attrs.size() != source.sizeBytes() || attrs.lastModifiedTime().toMillis() != source.modifiedMs()) {
            throw new IOException("Screenshot changed. Reopen it to refresh the preview");
        }
    }

    /**
     * Copies a PNG screenshot to the OS clipboard off-thread. Falls back to
     * copying the file path to Minecraft's clipboard if OS image clipboard
     * transfer is unavailable.
     */
    public static CompletableFuture<String> copyImageToClipboardAsync(Path imagePath) {
        return CompletableFuture.supplyAsync(() -> {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            Path abs = imagePath.toAbsolutePath().normalize();
            try {
                if (os.contains("win")) {
                    String escaped = abs.toString().replace("'", "''");
                    String ps = "Add-Type -AssemblyName System.Windows.Forms; "
                            + "$img = [System.Drawing.Image]::FromFile('" + escaped + "'); "
                            + "try { [System.Windows.Forms.Clipboard]::SetImage($img) } finally { $img.Dispose() }";
                    if (transfer(new ProcessBuilder("powershell", "-NoProfile", "-STA", "-Command", ps))) return "Copied image to clipboard";
                } else if (os.contains("mac")) {
                    String escaped = abs.toString().replace("\\", "\\\\").replace("\"", "\\\"");
                    if (transfer(new ProcessBuilder("osascript", "-e",
                            "set the clipboard to (read (POSIX file \"" + escaped + "\") as «class PNGf»)"))) return "Copied image to clipboard";
                } else {
                    if (transfer(new ProcessBuilder("sh", "-c",
                            "(command -v wl-copy >/dev/null && wl-copy -t image/png < \"$1\") || "
                                    + "(command -v xclip >/dev/null && xclip -selection clipboard -t image/png -i \"$1\")",
                            "sh", abs.toString()))) return "Copied image to clipboard";
                }
            } catch (Throwable t) {
                LOGGER.warn("[Screenshots] OS image clipboard transfer failed: {}", t.getMessage());
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.execute(() -> mc.keyboardHandler.setClipboard(abs.toString()));
            }
            return "Copied screenshot path";
        }, CLIPBOARD);
    }

    private static boolean transfer(ProcessBuilder command) throws IOException {
        Process p = command.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            return p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (p.isAlive()) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
        }
    }
}
