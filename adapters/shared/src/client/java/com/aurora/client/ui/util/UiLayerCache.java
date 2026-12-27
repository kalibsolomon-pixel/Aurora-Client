package com.aurora.client.ui.util;

import com.aurora.client.AuroraClient;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import com.aurora.client.adapter.NativePipelines;
import com.aurora.client.adapter.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.concurrent.atomic.AtomicLong;
import java.nio.IntBuffer;
import java.util.Arrays;
import org.lwjgl.system.MemoryUtil;

/**
 * Off-screen static-layer cache for pixel-heavy Aurora screens. Mirrors the
 * "resolve once, cache, blit" discipline already used by the World Map
 * ({@code RegionCache}) and minimap: a screen's <em>unchanging</em> chrome
 * (window glow, panel fills, static swatches/tracks/cards) is rasterized
 * into a {@link NativeImage} <b>once</b> via the exact same
 * {@link RenderUtil} AA math (through {@link RenderUtil#beginCapture}), then
 * uploaded as a {@link DynamicTexture} and drawn each frame as a single
 * textured blit. Only genuinely-dirty frames re-rasterize.
 *
 * <p>The capture sink runs the physical-pixel row/coverage math and source-over
 * compositing used by the CPU live path; the final blit is 1:1 at native
 * resolution. Live shader shapes use different edge coverage.
 *
 * <p><b>Lifecycle:</b> screens queue {@link #retire()} on close so deferred
 * blits finish before disposal. Region bounds track position and raster size;
 * {@link #ensureSize} is the local-coordinate form used by row templates.
 */
public final class UiLayerCache implements RenderUtil.RectSink {

    private static final AtomicLong SEQ = new AtomicLong();
    private static final java.util.List<UiLayerCache> RETIRED = new java.util.ArrayList<>();
    private static final java.util.List<RetiredTexture> RETIRED_TEXTURES = new java.util.ArrayList<>();
    private static final java.util.List<AutoCloseable> RETIRED_RESOURCES = new java.util.ArrayList<>();

    private record RetiredTexture(Identifier id, DynamicTexture tex, NativeImage image) {
        void release() {
            if (tex != null) {
                try {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.getTextureManager() != null && id != null) {
                        mc.getTextureManager().release(id);
                    }
                } catch (Throwable ignored) {
                }
                try { tex.close(); } catch (Throwable ignored) {}
            }
            if (image != null) {
                try { image.close(); } catch (Throwable ignored) {}
            }
        }
    }

    /** Keep deferred GUI blits alive until the next extraction frame starts. */
    public void retire() { RETIRED.add(this); }

    /**
     * Detaches this cache's current GPU/CPU backing for frame-boundary disposal and resets this
     * instance immediately so reusable singleton owners (e.g. ColorSetting) can safely allocate
     * a new surface without racing against {@link #beginFrame()}.
     */
    public void retireCurrent() {
        if (tex != null) {
            RETIRED_TEXTURES.add(new RetiredTexture(texId, tex, image));
            tex = null;
            texId = null;
            image = null;
            rectPixels = null;
            outline = null;
        } else if (image != null) {
            image.close();
            image = null;
            rectPixels = null;
            outline = null;
        }
        w = -1;
        h = -1;
        captureX = captureY = 0;
        version = Long.MIN_VALUE;
        scaledRow = null; edgeRow = null; shadowQx = null; gridColumns = null; maskRuns = null;
    }

    /** Defers release of a standalone {@link DynamicTexture}/{@link NativeImage} until next frame start. */
    public static void retireTexture(Identifier id, DynamicTexture tex, NativeImage image) {
        if (tex != null || image != null) RETIRED_TEXTURES.add(new RetiredTexture(id, tex, image));
    }

    /** Defers release of an arbitrary GPU resource until next frame start. */
    public static void retireResource(AutoCloseable resource) {
        if (resource != null) RETIRED_RESOURCES.add(resource);
    }

    public static void beginFrame() {
        if (!RETIRED.isEmpty()) {
            for (var cache : RETIRED) cache.dispose();
            RETIRED.clear();
        }
        if (!RETIRED_TEXTURES.isEmpty()) {
            for (var rt : RETIRED_TEXTURES) rt.release();
            RETIRED_TEXTURES.clear();
        }
        if (!RETIRED_RESOURCES.isEmpty()) {
            for (var res : RETIRED_RESOURCES) {
                try { res.close(); } catch (Throwable ignored) {}
            }
            RETIRED_RESOURCES.clear();
        }
        com.aurora.client.screenshot.ScreenshotIO.drainRetired();
        com.aurora.client.resourcepack.PackIconLoader.drainRetired();
        com.aurora.client.memory.MemoryThumbnails.drainRetired();
    }

    private NativeImage image;
    // Lazily wrap only images used for rectangle capture. Absolute bulk operations leave
    // this view's position unchanged. Its lifetime must never exceed the image's.
    private IntBuffer rectPixels;
    private DynamicTexture tex;
    private Identifier texId;
    private int w = -1;
    private int h = -1;
    private int captureX, captureY;
    private long version = Long.MIN_VALUE;
    private int[] scaledRow;
    private int[] edgeRow;
    private boolean[] sideDynamic;
    private int[] sideConst;
    private double[] sideInside;
    private double[] sideInk;
    private double[] sideRim;
    private float[] sideShadow;
    private double[] shadowQx;
    private int[] gridColumns;
    private int[] maskRuns;
    private int maskW, maskH;
    private float maskRadius;
    private boolean maskCircle;

    /** {@code true} when a texture for the current version exists and is current. */
    public boolean isCurrent(long v) {
        return tex != null && version == v;
    }

    /** The sink to hand to {@link RenderUtil#beginCapture} for a capture pass. */
    public RenderUtil.RectSink sink() {
        return this;
    }

    /** Allocate a template whose draw coordinates are local to the image. */
    public void ensureSize(int w, int h) {
        ensureRegion(0, 0, w, h);
    }

    /**
     * Capture only this rectangle in physical pixels. Draw calls keep their
     * original screen coordinates; the sink translates and clips them into
     * the image. Call before isCurrent so moving or resizing invalidates the
     * old pixels. The final blit must use the corresponding logical bounds.
     */
    public void ensureRegion(int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) throw new IllegalArgumentException("Positive capture dimensions required");
        if (captureX != x || captureY != y) version = Long.MIN_VALUE;
        captureX = x;
        captureY = y;
        if (this.w != w || this.h != h || image == null) {
            if (tex != null) {
                // Keep any deferred GuiRenderState blit valid until the next frame boundary (glass rule 10).
                RETIRED_TEXTURES.add(new RetiredTexture(texId, tex, image));
                tex = null;
                texId = null;
                image = null;
                rectPixels = null;
                outline = null;
            } else {
                releaseTexture();
                if (image != null) image.close();
            }
            image = new NativeImage(NativeImage.Format.RGBA, w, h, false);
            this.w = w;
            this.h = h;
            version = Long.MIN_VALUE;
        }
    }

    /** Filter a source image down to the template's physical dimensions before upload. */
    void writeResized(NativeImage source) {
        source.resizeSubRectTo(0, 0, source.getWidth(), source.getHeight(), image);
    }

    /** Clear the buffer to transparent — call before a capture pass. */
    public void clear() {
        if (image != null) {
            MemoryUtil.memSet(image.getPointer(), 0, (long) w * h * 4L);
        }
    }

    /**
     * Direct per-device-pixel writer: fills the WHOLE buffer with ARGB colors
     * from {@code argbAt(x, y)} (device-pixel coordinates, top-left origin,
     * one invocation per pixel). Use {@link #writeArgbRows} when adjacent
     * pixels can share calculations.
     */
    public void writeArgb(java.util.function.IntBinaryOperator argbAt) {
        if (image == null) return;
        if (scaledRow == null || scaledRow.length != w) scaledRow = new int[w];
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                scaledRow[x] = argbToAbgr(argbAt.applyAsInt(x, y));
            }
            pixels.position(y * w);
            pixels.put(scaledRow);
        }
    }

    /** Fill one borrowed ARGB row at a time. The row length is the device width. */
    @FunctionalInterface
    public interface ArgbRow {
        void fill(int[] row, int y, int height);
    }

    public void writeArgbRows(ArgbRow writer) {
        if (image == null) return;
        if (scaledRow == null || scaledRow.length != w) scaledRow = new int[w];
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        for (int y = 0; y < h; y++) {
            writer.fill(scaledRow, y, h);
            for (int x = 0; x < w; x++) scaledRow[x] = argbToAbgr(scaledRow[x]);
            pixels.put(scaledRow);
        }
    }

    /** ARGB to the buffer's raw ABGR int layout. */
    private static int argbToAbgr(int c) {
        return ((c & 0xFF) << 16) | (c & 0xFF00) | ((c >>> 16) & 0xFF) | (c & 0xFF000000);
    }

    /** Compatibility shading for existing themed cards/popups only; depth recipes use HSL lightVertical. */
    public void shadeVertical(int x, int y, int width, int height, int amount) {
        if (image == null || height < 2 || amount <= 0) return;
        int left = Math.max(0, x), right = Math.min(w, x + width);
        int top = Math.max(0, y), bottom = Math.min(h, y + height);
        int span = right - left;
        if (span <= 0 || bottom <= top) return;
        if (scaledRow == null || scaledRow.length < span) scaledRow = new int[Math.max(w, span)];
        int[] row = scaledRow;
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        for (int py = top; py < bottom; py++) {
            int delta = Math.round(amount * (1f - 2f * (py - y) / (height - 1)));
            if (delta == 0) continue;
            int offset = py * w + left;
            pixels.get(offset, row, 0, span);
            boolean changed = false;
            for (int i = 0; i < span; i++) {
                int color = row[i];
                if ((color >>> 24) == 0) continue;
                int red = Math.clamp((color & 255) + delta, 0, 255);
                int green = Math.clamp(((color >>> 8) & 255) + delta, 0, 255);
                int blue = Math.clamp(((color >>> 16) & 255) + delta, 0, 255);
                int next = (color & 0xff000000) | (blue << 16) | (green << 8) | red;
                if (next != color) { row[i] = next; changed = true; }
            }
            if (changed) pixels.put(offset, row, 0, span);
        }
    }

    /** Light only captured face pixels; coordinates and deltas are device pixels / HSL points. */
    public void lightVertical(int x, int y, int width, int height, float top, float bottom) {
        if (image == null || height <= 0 || (top == 0 && bottom == 0)) return;
        int left = Math.max(0, x), right = Math.min(w, x + width);
        int topY = Math.max(0, y), bottomY = Math.min(h, y + height);
        int span = right - left;
        if (span <= 0 || bottomY <= topY) return;
        if (scaledRow == null || scaledRow.length < span) scaledRow = new int[Math.max(w, span)];
        int[] row = scaledRow;
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        var bake = new com.aurora.client.theme.MaterialLighting.FaceBake(width, height, 0, 1, top, bottom,
                com.aurora.client.theme.MaterialLighting.Profile.FLAT);
        for (int py = topY; py < bottomY; py++) {
            int offset = py * w + left;
            pixels.get(offset, row, 0, span);
            int localY = py - y;
            boolean changed = false;
            for (int i = 0; i < span; i++) {
                int raw = row[i];
                if ((raw >>> 24) == 0) continue;
                int shaded = argbToAbgr(bake.shade(argbToAbgr(raw), left + i - x, localY));
                if (shaded != raw) { row[i] = shaded; changed = true; }
            }
            if (changed) pixels.put(offset, row, 0, span);
        }
    }

    /** Per-pixel SDF height-field lighting, baked before selection ink/shadows. Coverage is immutable.
     * Geometry is the face's own device-space rectangle, including fractional knob sizes. */
    public void lightFace(int x, int y, float width, float height, float radius, float scale,
                          float top, float bottom, com.aurora.client.theme.MaterialLighting.Profile profile) {
        lightFace(x, y, width, height, radius, scale, top, bottom, profile,
                com.aurora.client.theme.MaterialLighting.Glaze.NONE);
    }

    /** As above, with the face's ceramic glaze tier baked in the same pass. */
    public void lightFace(int x, int y, float width, float height, float radius, float scale,
                          float top, float bottom, com.aurora.client.theme.MaterialLighting.Profile profile,
                          com.aurora.client.theme.MaterialLighting.Glaze glaze) {
        if (image == null || width <= 0 || height <= 0) return;
        int left = Math.max(0, x), right = Math.min(w, x + (int) Math.ceil(width));
        int topY = Math.max(0, y), bottomY = Math.min(h, y + (int) Math.ceil(height));
        int span = right - left;
        if (span <= 0 || bottomY <= topY) return;
        if (scaledRow == null || scaledRow.length < span) scaledRow = new int[Math.max(w, span)];
        int[] row = scaledRow;
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        var bake = new com.aurora.client.theme.MaterialLighting.FaceBake(width, height, radius, Math.max(1, Math.round(scale)), top, bottom, profile, glaze);
        boolean uniformPlateau = glaze.none();
        int plateauStartX = uniformPlateau ? Math.max(left, x + (int) Math.ceil(Math.max(Math.min(radius, Math.min(width, height) * .5f),
                com.aurora.client.theme.MaterialLighting.bevelWidth(Math.min(radius, Math.min(width, height) * .5f),
                        Math.max(1, Math.round(scale)), profile, Math.min(width, height))))) : right;
        int plateauEndX = uniformPlateau ? Math.min(right, x + (int) Math.floor(width) - (plateauStartX - x)) : left;
        for (int py = topY; py < bottomY; py++) {
            int offset = py * w + left;
            pixels.get(offset, row, 0, span);
            int localY = py - y;
            boolean changed = false;
            if (uniformPlateau && plateauEndX > plateauStartX) {
                int relStart = plateauStartX - left;
                int relEnd = plateauEndX - left;
                for (int i = 0; i < relStart; i++) {
                    int raw = row[i];
                    if ((raw >>> 24) == 0) continue;
                    int shaded = argbToAbgr(bake.shade(argbToAbgr(raw), left + i - x, localY));
                    if (shaded != raw) { row[i] = shaded; changed = true; }
                }
                int lastRaw = 0, lastShaded = 0;
                boolean hasLast = false;
                for (int i = relStart; i < relEnd; i++) {
                    int raw = row[i];
                    if ((raw >>> 24) == 0) continue;
                    int shaded;
                    if (hasLast && raw == lastRaw) {
                        shaded = lastShaded;
                    } else {
                        shaded = argbToAbgr(bake.shade(argbToAbgr(raw), left + i - x, localY));
                        lastRaw = raw;
                        lastShaded = shaded;
                        hasLast = true;
                    }
                    if (shaded != raw) { row[i] = shaded; changed = true; }
                }
                for (int i = relEnd; i < span; i++) {
                    int raw = row[i];
                    if ((raw >>> 24) == 0) continue;
                    int shaded = argbToAbgr(bake.shade(argbToAbgr(raw), left + i - x, localY));
                    if (shaded != raw) { row[i] = shaded; changed = true; }
                }
            } else {
                for (int i = 0; i < span; i++) {
                    int raw = row[i];
                    if ((raw >>> 24) == 0) continue;
                    int shaded = argbToAbgr(bake.shade(argbToAbgr(raw), left + i - x, localY));
                    if (shaded != raw) { row[i] = shaded; changed = true; }
                }
            }
            if (changed) pixels.put(offset, row, 0, span);
        }
    }

    /** Baked black shadow behind the lit face. Radius/offset/softness are device pixels.
     * Rounded SDF coverage keeps SQUARE square; no GUI fills or temporary image allocation. */
    public void softShadow(float x, float y, float width, float height, float radius,
                           float elevation, float softness, float alpha) {
        if (image == null) return;
        double offsetX = elevation * com.aurora.client.theme.MaterialLighting.SHADOW_X;
        double offsetY = elevation * com.aurora.client.theme.MaterialLighting.SHADOW_Y;
        double soft = Math.max(1, softness), r = Math.clamp(radius, 0, Math.min(width, height) * .5);
        int left = Math.max(0, (int) Math.floor(x + offsetX - soft * .5));
        int right = Math.min(w, (int) Math.ceil(x + offsetX + width + soft * .5));
        int top = Math.max(0, (int) Math.floor(y + offsetY - soft * .5));
        int bottom = Math.min(h, (int) Math.ceil(y + offsetY + height + soft * .5));
        // X terms are separable; reuse scratch buffer across bakes to avoid heap churn.
        int qxLen = Math.max(0, right - left);
        if (shadowQx == null || shadowQx.length < qxLen) shadowQx = new double[qxLen];
        double[] qx = shadowQx;
        for (int px = left; px < right; px++) qx[px - left] = Math.abs(px + .5 - x - offsetX - width * .5) - (width * .5 - r);
        if (scaledRow == null || scaledRow.length < w) scaledRow = new int[w];
        int[] row = scaledRow;
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        for (int py = 0; py < h; py++) {
            int rowStart = py * w;
            pixels.get(rowStart, row, 0, w);
            boolean changed = false;
            if (py < top || py >= bottom) {
                for (int px = 0; px < w; px++) {
                    int raw = row[px];
                    if ((raw >>> 24) == 0 && raw != 0) { row[px] = 0; changed = true; }
                }
            } else {
                for (int px = 0; px < left; px++) {
                    int raw = row[px];
                    if ((raw >>> 24) == 0 && raw != 0) { row[px] = 0; changed = true; }
                }
                double qy = Math.abs(py + .5 - y - offsetY - height * .5) - (height * .5 - r);
                double qyPos = Math.max(qy, 0);
                for (int px = left; px < right; px++) {
                    int raw = row[px];
                    if ((raw >>> 24) == 255) continue; // Black behind an opaque pixel cannot affect it.
                    double q = qx[px - left];
                    double qPos = q > 0 ? q : 0;
                    double len = qPos == 0 ? qyPos : qyPos == 0 ? qPos : Math.sqrt(qPos * qPos + qyPos * qyPos);
                    double distance = len + Math.min(Math.max(q, qy), 0) - r;
                    float coverage = (float) Math.max(0, Math.min(1, .5 - distance / soft));
                    if (coverage == 0f) {
                        if ((raw >>> 24) == 0 && raw != 0) { row[px] = 0; changed = true; }
                        continue;
                    }
                    int next = argbToAbgr(com.aurora.client.theme.MaterialLighting.shadowBehind(argbToAbgr(raw), alpha * coverage));
                    if (next != raw) { row[px] = next; changed = true; }
                }
                for (int px = right; px < w; px++) {
                    int raw = row[px];
                    if ((raw >>> 24) == 0 && raw != 0) { row[px] = 0; changed = true; }
                }
            }
            if (changed) pixels.put(rowStart, row, 0, w);
        }
    }

    private void ensureSideScratch(int count) {
        if (sideDynamic != null && sideDynamic.length >= count) return;
        sideDynamic = new boolean[count];
        sideConst = new int[count];
        sideInside = new double[count];
        sideInk = new double[count];
        sideRim = new double[count];
        sideShadow = new float[count];
    }

    public void windowFace(com.aurora.client.theme.WindowBevel.Raster raster, int fill, int pad, int logicalW, int logicalH) {
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        double stepX = (double) logicalW / w, stepY = (double) logicalH / h;
        if (scaledRow == null || scaledRow.length < w) scaledRow = new int[w];
        if (edgeRow == null || edgeRow.length < w) edgeRow = new int[w];
        int[] midBuf = scaledRow, edgeBuf = edgeRow;
        int middleColor = 0;
        boolean rowInitialized = false;
        double midSampleX = logicalW * .5 - pad;

        // Straight side band: left/right edge SDF, rim lighting (sqrt/pow), and shadow are y-invariant.
        double straightTop = raster.straightTop();
        double straightBottom = raster.straightBottom();
        boolean sideReady = false;
        int sideLeftEnd = 0, sideRightStart = 0, sideRightLen = 0;

        for (int row = 0; row < h; row++) {
            double sampleY = (row + .5) * stepY - pad;
            int leftEnd = Math.min((w + 1) / 2, (int) Math.ceil((raster.flatRowInset(sampleY) + pad) / stepX));
            int rightStart = Math.max(leftEnd, w - leftEnd);
            int start = row * w;
            if (leftEnd < rightStart) {
                int color = argbToAbgr(raster.pixel(midSampleX, sampleY, fill));
                if (!rowInitialized || middleColor != color) {
                    java.util.Arrays.fill(midBuf, 0, w, color);
                    middleColor = color;
                    rowInitialized = true;
                }
                int rightLen = w - rightStart;
                if (sampleY >= straightTop && sampleY <= straightBottom) {
                    if (!sideReady || sideLeftEnd != leftEnd || sideRightStart != rightStart) {
                        sideLeftEnd = leftEnd;
                        sideRightStart = rightStart;
                        sideRightLen = rightLen;
                        ensureSideScratch(leftEnd + rightLen);
                        for (int c = 0; c < leftEnd; c++) {
                            boolean dyn = raster.sampleSideColumn((c + .5) * stepX - pad, sampleY, fill, c,
                                    sideConst, sideInside, sideInk, sideRim, sideShadow);
                            sideDynamic[c] = dyn;
                            if (!dyn) sideConst[c] = argbToAbgr(sideConst[c]);
                        }
                        for (int c = 0; c < rightLen; c++) {
                            int idx = leftEnd + c;
                            boolean dyn = raster.sampleSideColumn((rightStart + c + .5) * stepX - pad, sampleY, fill, idx,
                                    sideConst, sideInside, sideInk, sideRim, sideShadow);
                            sideDynamic[idx] = dyn;
                            if (!dyn) sideConst[idx] = argbToAbgr(sideConst[idx]);
                        }
                        sideReady = true;
                    }
                    double ramp = raster.hasRamp() ? raster.rampAt(sampleY) : 0.0;
                    if (leftEnd > 0) {
                        for (int c = 0; c < leftEnd; c++) {
                            edgeBuf[c] = sideDynamic[c]
                                    ? argbToAbgr(raster.sidePixel(ramp, fill, sideInside[c], sideInk[c], sideRim[c], sideShadow[c]))
                                    : sideConst[c];
                        }
                        pixels.put(start, edgeBuf, 0, leftEnd);
                    }
                    pixels.put(start + leftEnd, midBuf, leftEnd, rightStart - leftEnd);
                    if (rightLen > 0) {
                        for (int c = 0; c < rightLen; c++) {
                            int idx = leftEnd + c;
                            edgeBuf[c] = sideDynamic[idx]
                                    ? argbToAbgr(raster.sidePixel(ramp, fill, sideInside[idx], sideInk[idx], sideRim[idx], sideShadow[idx]))
                                    : sideConst[idx];
                        }
                        pixels.put(start + rightStart, edgeBuf, 0, rightLen);
                    }
                } else {
                    for (int column = 0; column < leftEnd; column++)
                        edgeBuf[column] = argbToAbgr(raster.pixel((column + .5) * stepX - pad, sampleY, fill));
                    if (leftEnd > 0) pixels.put(start, edgeBuf, 0, leftEnd);
                    pixels.put(start + leftEnd, midBuf, leftEnd, rightStart - leftEnd);
                    if (rightLen > 0) {
                        for (int column = rightStart; column < w; column++)
                            edgeBuf[column - rightStart] = argbToAbgr(raster.pixel((column + .5) * stepX - pad, sampleY, fill));
                        pixels.put(start + rightStart, edgeBuf, 0, rightLen);
                    }
                }
            } else {
                for (int column = 0; column < w; column++)
                    edgeBuf[column] = argbToAbgr(raster.pixel((column + .5) * stepX - pad, sampleY, fill));
                pixels.put(start, edgeBuf, 0, w);
            }
        }
    }

    /**
     * Compact horizontal 3-slice raster of {@link #windowFace} for wide windows whose horizontal
     * interior is constant per row. Stores {@code leftCapPx} left columns, 4 identical middle
     * plateau columns (giving a 1-texel guard on both sides of the sampled 2 px middle strip),
     * and {@code rightCapPx} right columns, sampled with the exact same {@code raster} and
     * {@code stepX}/{@code stepY} as the full-width texture so every reconstructed pixel matches
     * bit-for-bit while cutting rasterization, upload, and VRAM ~12x.
     */
    public void windowFaceThreeSlice(com.aurora.client.theme.WindowBevel.Raster raster, int fill, int pad,
                                     int logicalW, int logicalH, int fullDevW, int leftCapPx, int rightCapPx) {
        int midCols = 4;
        if (image == null || w != leftCapPx + midCols + rightCapPx || fullDevW <= w) {
            windowFace(raster, fill, pad, logicalW, logicalH);
            return;
        }
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        double stepX = (double) logicalW / fullDevW, stepY = (double) logicalH / h;
        if (edgeRow == null || edgeRow.length < w) edgeRow = new int[w];
        int[] rowBuf = edgeRow;
        double midSampleX = logicalW * .5 - pad;
        int rightOrigin = fullDevW - rightCapPx;

        double straightTop = raster.straightTop();
        double straightBottom = raster.straightBottom();
        boolean sideReady = false;

        for (int row = 0; row < h; row++) {
            double sampleY = (row + .5) * stepY - pad;
            int midColor = argbToAbgr(raster.pixel(midSampleX, sampleY, fill));
            if (sampleY >= straightTop && sampleY <= straightBottom) {
                if (!sideReady) {
                    ensureSideScratch(leftCapPx + rightCapPx);
                    for (int c = 0; c < leftCapPx; c++) {
                        boolean dyn = raster.sampleSideColumn((c + .5) * stepX - pad, sampleY, fill, c,
                                sideConst, sideInside, sideInk, sideRim, sideShadow);
                        sideDynamic[c] = dyn;
                        if (!dyn) sideConst[c] = argbToAbgr(sideConst[c]);
                    }
                    for (int c = 0; c < rightCapPx; c++) {
                        int idx = leftCapPx + c;
                        boolean dyn = raster.sampleSideColumn((rightOrigin + c + .5) * stepX - pad, sampleY, fill, idx,
                                sideConst, sideInside, sideInk, sideRim, sideShadow);
                        sideDynamic[idx] = dyn;
                        if (!dyn) sideConst[idx] = argbToAbgr(sideConst[idx]);
                    }
                    sideReady = true;
                }
                double ramp = raster.hasRamp() ? raster.rampAt(sampleY) : 0.0;
                for (int c = 0; c < leftCapPx; c++) {
                    rowBuf[c] = sideDynamic[c]
                            ? argbToAbgr(raster.sidePixel(ramp, fill, sideInside[c], sideInk[c], sideRim[c], sideShadow[c]))
                            : sideConst[c];
                }
                rowBuf[leftCapPx] = midColor;
                rowBuf[leftCapPx + 1] = midColor;
                rowBuf[leftCapPx + 2] = midColor;
                rowBuf[leftCapPx + 3] = midColor;
                int dstRight = leftCapPx + midCols;
                for (int c = 0; c < rightCapPx; c++) {
                    int idx = leftCapPx + c;
                    rowBuf[dstRight + c] = sideDynamic[idx]
                            ? argbToAbgr(raster.sidePixel(ramp, fill, sideInside[idx], sideInk[idx], sideRim[idx], sideShadow[idx]))
                            : sideConst[idx];
                }
            } else {
                for (int c = 0; c < leftCapPx; c++) {
                    rowBuf[c] = argbToAbgr(raster.pixel((c + .5) * stepX - pad, sampleY, fill));
                }
                rowBuf[leftCapPx] = midColor;
                rowBuf[leftCapPx + 1] = midColor;
                rowBuf[leftCapPx + 2] = midColor;
                rowBuf[leftCapPx + 3] = midColor;
                int dstRight = leftCapPx + midCols;
                for (int c = 0; c < rightCapPx; c++) {
                    rowBuf[dstRight + c] = argbToAbgr(raster.pixel((rightOrigin + c + .5) * stepX - pad, sampleY, fill));
                }
            }
            pixels.put(row * w, rowBuf, 0, w);
        }
    }

    /**
     * The cache discipline for one editing surface: if the buffer is not
     * current for {@code version}, size it to {@code wLogical × hLogical}
     * (scaled to device pixels), clear it, run {@code raster} (draw at LOCAL
     * logical coordinates — the capture sink maps fills to the buffer's
     * physical pixels, and {@link #writeArgb} writes device pixels directly;
     * both compose in draw order) and commit; then one positional blit at
     * {@code (x, y)}. Shared by the color-picker surfaces.
     */
    public static void drawSurface(GuiGraphicsExtractor g, UiLayerCache cache, long version,
                                   int x, int y, int wLogical, int hLogical, Runnable raster) {
        drawSurface(g, cache, version, x, y, wLogical, hLogical, -1, raster);
    }

    public static void drawSurface(GuiGraphicsExtractor g, UiLayerCache cache, long version,
                                   int x, int y, int wLogical, int hLogical, int tint, Runnable raster) {
        if (!cache.isCurrent(version)) {
            float scale = MenuScaleContext.activeScale();
            cache.ensureSize(Math.max(1, Math.round(wLogical * scale)), Math.max(1, Math.round(hLogical * scale)));
            cache.clear();
            RenderUtil.RectSink prev = RenderUtil.beginCapture(cache.sink());
            try {
                raster.run();
            } finally {
                RenderUtil.endCapture(prev);
            }
            cache.commit(version);
        }
        cache.blitAt(g, x, y, wLogical, hLogical, tint);
    }

    /** Upscale cached data, without resampling world columns or allocating per update.
     * Expanded rows are copied in bulk; repeated source rows use native memcpy. */
    public void writeScaledAbgr(int[] source, int sourceW, int sourceH) {
        if (image == null || sourceW <= 0 || sourceH <= 0 || source.length != sourceW * sourceH)
            throw new IllegalArgumentException("Valid source and allocated destination required");
        if (scaledRow == null || scaledRow.length != w) scaledRow = new int[w];
        long pointer = image.getPointer();
        IntBuffer pixels = MemoryUtil.memIntBuffer(pointer, w * h);
        int previousY = -1;
        for (int y = 0; y < h; y++) {
            int sourceY = y * sourceH / h;
            if (sourceY == previousY) MemoryUtil.memCopy(pointer + (long) (y - 1) * w * 4, pointer + (long) y * w * 4, (long) w * 4);
            else {
                int row = sourceY * sourceW;
                for (int x = 0; x < w; x++) scaledRow[x] = source[row + x * sourceW / w];
                pixels.position(y * w); pixels.put(scaledRow);
                previousY = sourceY;
            }
        }
    }

    /**
     * Nearest-cell affine resample of an {@code n×n} ABGR grid: device pixel
     * {@code (x, y)} reads cell {@code (u0 + x·duX + y·duY, v0 + x·dvX + y·dvY)}.
     * Pixels landing outside the grid take {@code fallback}; every pixel gets
     * {@code alpha}. Two adds and two casts per pixel, no allocation.
     */
    public void writeAffineAbgr(int[] grid, int n, double u0, double v0, double duX, double dvX,
                                double duY, double dvY, int alpha, int fallback) {
        if (image == null || n <= 0 || grid.length < n * n)
            throw new IllegalArgumentException("Valid grid and allocated destination required");
        if (scaledRow == null || scaledRow.length != w) scaledRow = new int[w];
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        int a = alpha << 24, outside = a | (fallback & 0xFFFFFF);
        if (duY == 0 && dvX == 0) {
            // North-up: every device row uses the same columns, and consecutive
            // rows often sample the same terrain cells at device resolution.
            if (gridColumns == null || gridColumns.length != w) gridColumns = new int[w];
            double u = u0;
            for (int x = 0; x < w; x++, u += duX) {
                gridColumns[x] = u < 0 || (int) u >= n ? -1 : (int) u;
            }
            int previousRow = -2;
            for (int y = 0; y < h; y++) {
                double v = v0 + y * dvY;
                int row = v < 0 || (int) v >= n ? -1 : (int) v;
                if (row != previousRow) {
                    if (row < 0) {
                        Arrays.fill(scaledRow, outside);
                    } else {
                        int offset = row * n;
                        for (int x = 0; x < w; x++) {
                            int col = gridColumns[x];
                            scaledRow[x] = col < 0 ? outside : a | (grid[offset + col] & 0xFFFFFF);
                        }
                    }
                    previousRow = row;
                }
                pixels.put(scaledRow);
            }
            return;
        }
        // The minimap grid includes a margin for rotation. On rows wholly inside
        // it, check just the endpoints. Leave room for rounding in the repeated
        // additions so a row close to an edge always uses the checked path.
        double spanU = (w - 1) * duX, spanV = (w - 1) * dvX;
        double margin = Math.ulp((double) n) * (w + 4.0);
        double minU = margin - Math.min(0, spanU), maxU = n - margin - Math.max(0, spanU);
        double minV = margin - Math.min(0, spanV), maxV = n - margin - Math.max(0, spanV);
        for (int y = 0; y < h; y++) {
            double u = u0 + y * duY, v = v0 + y * dvY;
            if (u >= minU && u < maxU && v >= minV && v < maxV) {
                for (int x = 0; x < w; x++, u += duX, v += dvX) {
                    scaledRow[x] = a | (grid[(int) v * n + (int) u] & 0xFFFFFF);
                }
            } else {
                for (int x = 0; x < w; x++, u += duX, v += dvX) {
                    int i = (int) u, j = (int) v;
                    scaledRow[x] = u < 0 || v < 0 || i >= n || j >= n ? outside : a | (grid[j * n + i] & 0xFFFFFF);
                }
            }
            pixels.put(scaledRow);
        }
    }

    /** Clip cached data with RenderUtil's exact coverage, rasterized only on geometry changes.
     * Opaque interior spans need no work; transparent runs clear in bulk. */
    public void clipShape(GuiGraphicsExtractor g, boolean circle, float radiusPixels) {
        if (image == null) return;
        if (maskRuns == null || maskW != w || maskH != h || maskRadius != radiusPixels || maskCircle != circle) {
            byte[] coverage = new byte[w * h];
            RenderUtil.RectSink previous = RenderUtil.beginCapture((x1, y1, x2, y2, argb) -> {
                int left = Math.max(0, x1), right = Math.min(w, x2);
                if (right > left) for (int y = Math.max(0, y1); y < Math.min(h, y2); y++)
                    Arrays.fill(coverage, y * w + left, y * w + right, (byte) (argb >>> 24));
            });
            float scale = MenuScaleContext.activeScale();
            try {
                if (circle) RenderUtil.drawCircleAA(g, 0, 0, w / scale, h / scale, -1);
                else RenderUtil.drawRoundedRectAA(g, 0, 0, w / scale, h / scale, radiusPixels / scale, -1);
            } finally { RenderUtil.endCapture(previous); }
            var runs = new it.unimi.dsi.fastutil.ints.IntArrayList(h * 12);
            for (int start = 0; start < coverage.length;) {
                int alpha = coverage[start] & 255, end = start + 1;
                while (end < coverage.length && coverage[end] == coverage[start]) end++;
                if (alpha != 255) { runs.add(start); runs.add(end - start); runs.add(alpha); }
                start = end;
            }
            maskRuns = runs.toIntArray();
            maskW = w; maskH = h; maskRadius = radiusPixels; maskCircle = circle;
        }
        long pointer = image.getPointer();
        IntBuffer pixels = MemoryUtil.memIntBuffer(pointer, w * h);
        for (int i = 0; i < maskRuns.length; i += 3) {
            int start = maskRuns[i], length = maskRuns[i + 1], coverage = maskRuns[i + 2];
            if (coverage == 0) MemoryUtil.memSet(pointer + (long) start * 4, 0, (long) length * 4);
            else for (int p = start; p < start + length; p++) {
                int color = pixels.get(p);
                pixels.put(p, (Math.round((color >>> 24) * coverage / 255f) << 24) | (color & 0xffffff));
            }
        }
    }

    /** Limit pixel alpha to the coverage of the supplied rectangle in device pixels. */
    public void clipRounded(float x, float y, float width, float height, float radius) {
        if (image == null) return;
        // The square color picker pad and strips already cover the entire image.
        // Swatches can have a transparent inset even with square corners.
        if (radius == 0 && x == 0 && y == 0 && width == w && height == h) return;
        float r = Math.min(radius, Math.min(width, height) / 2f);
        double halfW = width * 0.5, halfH = height * 0.5;
        double cx = x + halfW, cy = y + halfH;
        double innerX = halfW - r, innerY = halfH - r;
        // Interior pixels where distance <= -0.5 have coverage == 255 and need no work.
        int skipLeft = Math.max(0, (int) Math.ceil(x + Math.max(r, 0.5)));
        int skipRight = Math.min(w, (int) Math.floor(x + width - Math.max(r, 0.5)));
        int skipTop = Math.max(0, (int) Math.ceil(y + Math.max(r, 0.5)));
        int skipBottom = Math.min(h, (int) Math.floor(y + height - Math.max(r, 0.5)));
        boolean hasInterior = skipRight > skipLeft && skipBottom > skipTop;
        IntBuffer pixels = MemoryUtil.memIntBuffer(image.getPointer(), w * h);
        for (int py = 0; py < h; py++) {
            double qy = Math.abs(py + 0.5 - cy) - innerY;
            double qyPos = Math.max(qy, 0.0);
            int rowStart = py * w;
            boolean middleRow = hasInterior && py >= skipTop && py < skipBottom;
            if (middleRow) {
                for (int px = 0; px < skipLeft; px++) clipRoundedPixel(pixels, rowStart + px, px, cx, innerX, qy, qyPos, r);
                for (int px = skipRight; px < w; px++) clipRoundedPixel(pixels, rowStart + px, px, cx, innerX, qy, qyPos, r);
            } else {
                for (int px = 0; px < w; px++) clipRoundedPixel(pixels, rowStart + px, px, cx, innerX, qy, qyPos, r);
            }
        }
    }

    private static void clipRoundedPixel(IntBuffer pixels, int index, int px, double cx, double innerX,
                                         double qy, double qyPos, float r) {
        double qx = Math.abs(px + 0.5 - cx) - innerX;
        double qxPos = Math.max(qx, 0.0);
        double distance = (qxPos == 0.0 ? qyPos : qyPos == 0.0 ? qxPos : Math.hypot(qxPos, qyPos))
                + Math.min(Math.max(qx, qy), 0.0) - r;
        int coverage = (int) Math.round(Math.max(0.0, Math.min(1.0, 0.5 - distance)) * 255.0);
        if (coverage >= 255) return;
        int color = pixels.get(index);
        int curAlpha = color >>> 24;
        if (coverage < curAlpha) {
            pixels.put(index, (coverage << 24) | (color & 0x00FFFFFF));
        }
    }

    /** Upload the captured pixels and stamp the version they represent. */
    public void commit(long v) {
        if (image == null) return;
        if (tex == null) {
            createTexture(); // The image constructor uploads the initial pixels.
            if (tex == null) return;
        } else {
            tex.upload();
        }
        version = v;
    }

    private void createTexture() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;
        long id = SEQ.incrementAndGet();
        texId = Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "ui_layer/" + id);
        tex = new DynamicTexture(() -> "ui_layer_" + id, image);
        tex.register(mc.getTextureManager(), texId);
    }

    /** One textured draw covering the logical screen at native resolution. */
    public void blit(GuiGraphicsExtractor g, int logicalW, int logicalH) {
        blitAt(g, 0, 0, logicalW, logicalH);
    }

    /** Draw the whole template at its physical resolution, with an already snapped origin. */
    public void blitPixels(GuiGraphicsExtractor g, int x, int y, int tint) {
        float inv = 1f / MenuScaleContext.activeScale();
        g.pose().pushMatrix();
        try {
            g.pose().scale(inv, inv);
            g.pose().translate(x, y);
            blitSlice(g, 0, w, tint);
        } finally {
            g.pose().popMatrix();
        }
    }

    /**
     * Draw a width-invariant horizontal 3-slice template at snapped device pixels.
     * The source texture must have {@code w >= leftCap + rightCap + 4}, with the middle plateau
     * spanning {@code [leftCap, w - rightCap)}; the center quad samples {@code [leftCap + 1, leftCap + 3)}
     * so at least 1 guard texel separates it from both bevel caps under any filtering or transform.
     */
    public void blitThreeSlicePixels(GuiGraphicsExtractor g, int x, int y, int targetW, int leftCap, int rightCap, int tint) {
        if (tex == null || h <= 0 || targetW <= 0) return;
        float inv = 1f / MenuScaleContext.activeScale();
        int midSpan = targetW - leftCap - rightCap;
        g.pose().pushMatrix();
        try {
            g.pose().scale(inv, inv);
            g.pose().translate(x, y);
            if (midSpan <= 0 || w < leftCap + rightCap + 4) {
                g.blit(NativePipelines.GUI_TEXTURED, texId, 0, 0, 0f, 0f, targetW, h, w, h, w, h, tint);
            } else {
                g.blit(NativePipelines.GUI_TEXTURED, texId, 0, 0, 0f, 0f, leftCap, h, leftCap, h, w, h, tint);
                g.blit(NativePipelines.GUI_TEXTURED, texId, leftCap, 0, (float) (leftCap + 1), 0f, midSpan, h, 2, h, w, h, tint);
                g.blit(NativePipelines.GUI_TEXTURED, texId, leftCap + midSpan, 0, (float) (w - rightCap), 0f, rightCap, h, rightCap, h, w, h, tint);
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    /**
     * Draw a horizontal 3-slice window frame mapped onto logical bounds {@code (x, y, logicalW, logicalH)}.
     * Matches {@link #blitAt}'s device-pixel snapping at fractional menu scales when not budget-downscaled,
     * preventing dropped texel rows/columns or half-pixel drift relative to content.
     */
    public void blitWindowThreeSlice(GuiGraphicsExtractor g, int x, int y, int logicalW, int logicalH,
                                     int fullDevW, int leftCap, int rightCap, int tint) {
        if (tex == null || h <= 0 || fullDevW <= 0) return;
        float s = MenuScaleContext.activeScale();
        boolean exactDevice = Math.abs(fullDevW - logicalW * s) <= 1.01f && Math.abs(h - logicalH * s) <= 1.01f;
        if (exactDevice && s != Math.round(s)) {
            blitThreeSlicePixels(g, Math.round(x * s), Math.round(y * s), fullDevW, leftCap, rightCap, tint);
            return;
        }
        int midSpan = fullDevW - leftCap - rightCap;
        g.pose().pushMatrix();
        try {
            g.pose().translate(x, y);
            g.pose().scale((float) logicalW / fullDevW, (float) logicalH / h);
            if (midSpan <= 0 || w < leftCap + rightCap + 4) {
                g.blit(NativePipelines.GUI_TEXTURED, texId, 0, 0, 0f, 0f, fullDevW, h, w, h, w, h, tint);
            } else {
                g.blit(NativePipelines.GUI_TEXTURED, texId, 0, 0, 0f, 0f, leftCap, h, leftCap, h, w, h, tint);
                g.blit(NativePipelines.GUI_TEXTURED, texId, leftCap, 0, (float) (leftCap + 1), 0f, midSpan, h, 2, h, w, h, tint);
                g.blit(NativePipelines.GUI_TEXTURED, texId, leftCap + midSpan, 0, (float) (w - rightCap), 0f, rightCap, h, rightCap, h, w, h, tint);
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    /** Draw columns [start, end) at the same offset in a device-pixel pose. */
    public void blitSlice(GuiGraphicsExtractor g, int start, int end, int tint) {
        if (tex == null || start >= end || h <= 0) return;
        int width = end - start;
        g.blit(NativePipelines.GUI_TEXTURED, texId, start, 0, (float) start, 0f, width, h, width, h, w, h, tint);
    }

    /**
     * Positional variant of {@link #blit}: one textured draw of the captured
     * buffer's full content at {@code (x, y)}, sized {@code logicalW × logicalH}
     * (the buffer's device resolution divided by the GUI scale). Used by the
     * row/card <em>template</em> pattern — a small buffer rasterized once at
     * template-local coordinates, blitted per row at each row's position, so
     * scrolling never re-rasterizes.
     */
    public void blitAt(GuiGraphicsExtractor g, int x, int y, int logicalW, int logicalH) {
        blitAt(g,x,y,logicalW,logicalH,-1);
    }

    /** Direct 1:1 blit when the caller already set a 1/gui device-pixel pose. */
    public void blitDevice(GuiGraphicsExtractor g, int x, int y, int width, int height, int tint) {
        if (tex == null || w <= 0 || h <= 0) return;
        g.blit(NativePipelines.GUI_TEXTURED, texId, x, y, 0f, 0f, width, height, w, h, w, h, tint);
    }

    /** Alpha-modulated reuse of a stable template (floating material fades). */
    public void blitAt(GuiGraphicsExtractor g, int x, int y, int logicalW, int logicalH, int tint) {
        blitAt(g, (float) x, (float) y, logicalW, logicalH, tint);
    }

    /**
     * Float-positioned template blit snapped to whole device pixels so animated controls
     * (switches, slider knobs, sliding pills, morphing cards) glide at 1 physical pixel
     * rather than stepping by a full GUI unit (3-4 physical px at high GUI scales).
     */
    public void blitAt(GuiGraphicsExtractor g, float x, float y, int logicalW, int logicalH, int tint) {
        if (tex == null || w <= 0 || h <= 0) return;
        float s = MenuScaleContext.activeScale();
        boolean fractionalPos = x != (int) x || y != (int) y;
        boolean exactDevice = Math.abs(w - logicalW * s) <= 1.01f && Math.abs(h - logicalH * s) <= 1.01f;
        // At a fractional Menu size (1.5, 2.75) or fractional animated position, snap to whole
        // device pixels and draw 1:1 at the template's texel dimensions so point sampling never
        // drops 1-pixel borders or steps animated motion by whole GUI units.
        if (exactDevice && (fractionalPos || s != Math.round(s))) {
            blitPixels(g, Math.round(x * s), Math.round(y * s), tint);
            return;
        }
        if (fractionalPos) {
            int ix = Math.round(x), iy = Math.round(y);
            float fx = Math.round((x - ix) * s) / s;
            float fy = Math.round((y - iy) * s) / s;
            if (fx != 0f || fy != 0f) {
                g.pose().pushMatrix();
                g.pose().translate(fx, fy);
                g.blit(NativePipelines.GUI_TEXTURED, texId, ix, iy, 0f, 0f, logicalW, logicalH, w, h, w, h, tint);
                g.pose().popMatrix();
                return;
            }
            g.blit(NativePipelines.GUI_TEXTURED, texId, ix, iy, 0f, 0f, logicalW, logicalH, w, h, w, h, tint);
            return;
        }
        g.blit(NativePipelines.GUI_TEXTURED, texId,
                (int) x, (int) y, 0f, 0f, logicalW, logicalH, w, h, w, h, tint);
    }

    /**
     * Rasterizer sink: source-over blend of an integer-pixel rect (physical
     * space) into the buffer. Matches the GPU's sequential source-over on an
     * opaque backdrop (premultiplied math) so the blit is visually identical
     * to drawing the same rects live.
     */
    @Override
    public void rect(int x1, int y1, int x2, int y2, int argb) {
        if (image == null) return;
        int x0 = Math.max(0, x1 - captureX);
        int y0 = Math.max(0, y1 - captureY);
        int x3 = Math.min(w, x2 - captureX);
        int y3 = Math.min(h, y2 - captureY);
        if (x3 <= x0 || y3 <= y0) return;

        int srcA = (argb >>> 24) & 0xFF;
        if (srcA == 0) return;
        int srcAbgr = argbToAbgr(argb);
        IntBuffer pixels = capturePixels();
        int span = x3 - x0;

        if (srcA == 255) {
            // Opaque source-over overwrites destination identically: fill in bulk rows.
            if (scaledRow == null || scaledRow.length < span) scaledRow = new int[Math.max(w, span)];
            Arrays.fill(scaledRow, 0, span, srcAbgr);
            for (int y = y0; y < y3; y++) {
                pixels.put(y * w + x0, scaledRow, 0, span);
            }
            return;
        }

        int srcR = (argb >>> 16) & 0xFF;
        int srcG = (argb >>> 8) & 0xFF;
        int srcB = argb & 0xFF;
        int invA = 255 - srcA;
        int srcPr = srcR * srcA;
        int srcPg = srcG * srcA;
        int srcPb = srcB * srcA;

        if (scaledRow == null || scaledRow.length < span) scaledRow = new int[Math.max(w, span)];
        int[] row = scaledRow;
        for (int y = y0; y < y3; y++) {
            int offset = y * w + x0;
            pixels.get(offset, row, 0, span);
            for (int i = 0; i < span; i++) {
                int d = row[i]; // ABGR
                row[i] = over(d, srcAbgr, srcA, invA, srcPr, srcPg, srcPb);
            }
            pixels.put(offset, row, 0, span);
        }
    }

    private IntBuffer capturePixels() {
        // A texture released by Minecraft can also close its backing image.
        long pointer = image.getPointer();
        if (pointer == 0) throw new IllegalStateException("Closed capture image");
        if (rectPixels == null) rectPixels = MemoryUtil.memIntBuffer(pointer, w * h);
        return rectPixels;
    }

    static int over(int d, int srcAbgr, int srcA, int invA, int srcPr, int srcPg, int srcPb) {
        int dstA = (d >>> 24) & 0xFF;
        if (dstA == 0) return srcAbgr;
        int dstR = d & 0xFF;
        int dstG = (d >>> 8) & 0xFF;
        int dstB = (d >>> 16) & 0xFF;

        if (dstA == 255) {
            // Opaque backing keeps full alpha and cancels the inner division by 255.
            int r = (srcPr + dstR * invA + 127) / 255;
            int g = (srcPg + dstG * invA + 127) / 255;
            int b = (srcPb + dstB * invA + 127) / 255;
            return 0xff000000 | (b << 16) | (g << 8) | r;
        }
        // Preserve both rounding steps of straight-alpha source-over. All terms are
        // nonnegative, at most 255 cubed, and the nonzero source guarantees outA > 0.
        int weight = dstA * invA;
        int outA = srcA + (weight + 127) / 255;
        int half = outA / 2;
        int r = Math.min(255, (srcPr + (dstR * weight + 127) / 255 + half) / outA);
        int g = Math.min(255, (srcPg + (dstG * weight + 127) / 255 + half) / outA);
        int b = Math.min(255, (srcPb + (dstB * weight + 127) / 255 + half) / outA);
        return (outA << 24) | (b << 16) | (g << 8) | r;
    }

    private LayerOutline outline;

    /** Repaint the same border over fresh layer pixels, as on a rotating minimap. */
    public void drawOutline(float scale, float side, float radius, float thickness, int color) {
        if (image == null) return;
        if (radius <= 0) {
            outline = null;
            ShapeRasterizer.drawRoundedOutlineAA(this, scale, 0, 0, side, side, radius, thickness, color);
            return;
        }
        if (outline == null) outline = new LayerOutline(w, h);
        outline.draw(capturePixels(), scale, side, radius, thickness, color);
    }

    /** Release GPU + CPU resources. Idempotent. */
    public void dispose() {
        releaseTexture();
        if (image != null) {
            image.close();
            image = null;
        }
        w = -1;
        h = -1;
        captureX = captureY = 0;
        version = Long.MIN_VALUE;
        scaledRow = null; edgeRow = null; shadowQx = null; gridColumns = null; maskRuns = null;
    }

    private void releaseTexture() {
        rectPixels = null;
        outline = null;
        if (tex != null) {
            try {
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.getTextureManager() != null && texId != null) {
                    mc.getTextureManager().release(texId);
                }
            } catch (Throwable ignored) {
            }
            tex.close();
            tex = null;
            texId = null;
        }
    }
}
