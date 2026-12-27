package com.aurora.client.ui.util;

import com.aurora.client.AuroraClient;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.providers.FreeTypeUtil;
import com.aurora.client.adapter.NativePipelines;
import com.aurora.client.adapter.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.freetype.FT_Bitmap;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FreeType;
import org.slf4j.Logger;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Native-resolution rendering for Material Symbols icon glyphs (the
 * module-tile icons, dropdown chevrons, …).
 *
 * <p><b>Why this exists.</b> Minecraft bakes every TTF glyph exactly once —
 * at {@code size × oversample} pixels per em ({@code TrueTypeGlyphProvider}
 * calls {@code FT_Set_Pixel_Sizes(size*oversample)}) — into a shared 256×256
 * font atlas whose sampler is hardwired to {@code FilterMode.NEAREST} (see
 * {@code FontTexture}'s constructor). Vanilla text looks crisp because
 * bitmap-font glyphs are drawn at a whole-number multiple of their baked
 * texel size, where point sampling is lossless. Aurora's icons break that
 * assumption: the material-symbols font is baked at 11×8 = 88 px/em and then
 * scaled per site (grid tiles ≈ 2–3×, list rows and chevrons ≈ 0.4–1×) and
 * across GUI scales 1–4+, so the atlas texel grid never lines up with the
 * screen pixel grid. NEAREST point sampling at that mismatch produces
 * exactly the reported artifacts: ragged, inconsistently weighted strokes
 * plus thin features (sun rays, palette dots, chevron strokes) that wash out
 * or drop out entirely as individual texels are skipped or doubled.
 *
 * <p><b>What this does.</b> Bypasses the shared atlas: each needed codepoint
 * is rasterized directly with FreeType — the same rasterizer and TTF
 * Minecraft's own pipeline uses ({@link FreeTypeUtil#getLibrary()}) — at the
 * <b>exact device-pixel size</b> the icon will occupy on screen
 * ({@code emGui × guiScale}), and blitted 1:1 through the standard
 * {@code GUI_TEXTURED} pipeline. No resampling ever happens: anti-aliasing
 * is resolved by the rasterizer on the final pixel grid, so edges stay
 * smooth and thin strokes survive at every GUI scale and icon size.
 *
 * <p>Sizing keeps visual parity with the old glyph path: callers pass the
 * em size in GUI units the icon used to occupy (e.g. the fit-box the old
 * pose-scaling math produced), the rasterizer works at
 * {@code round(emGui × guiScale)} pixels, and the ink is drawn at its
 * natural proportion centered on the requested point.
 *
 * <p>Rasters are cached per (codepoint, em-px); a GUI-scale change clears
 * the cache. At GUI scale 4 the whole cache is a few MB of RGBA textures —
 * rasterization itself runs only on first use or scale change. Any
 * FreeType failure permanently flips this class into a pass-through that
 * draws the old way via the font atlas, so rendering can never break.
 */
public final class MaterialIconRenderer {

    private static final Logger LOG = LogUtils.getLogger();

    /** Nominal size of the {@code aurora:material_symbols} font provider (font JSON), in GUI units. */
    public static final float NATURAL_EM_GUI = 11.0f;

    private static final String FONT_RESOURCE = "font/material_symbols_rounded.ttf";

    private static final Style SYMBOL_STYLE = Style.EMPTY.withFont(
            new net.minecraft.network.chat.FontDescription.Resource(
                    Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "material_symbols")));

    private static final AtomicLong SEQ = new AtomicLong();

    /** Guards face + raster cache; draw calls are render-thread, but sync keeps vanilla's LIBRARY_LOCK discipline. */
    private static final Object LOCK = new Object();

    /**
     * Raster cache size. Least-recently-drawn rasters are evicted past it
     * (the icon browser draws dozens of distinct glyphs; a full clear used
     * to thrash every UI icon with them).
     */
    private static final int MAX_RASTERS = 512;
    /** New glyphs a budgeted caller may rasterize per frame ({@link #drawIconBudgeted}). */
    private static final int FRAME_BUDGET = 12;
    /** Upper bound for a raster's em size in device pixels (48 GUI × scale 4 = 192; headroom for odd setups). */
    private static final int MAX_EM_PX = 512;
    /** Shared shelf-packed RGBA atlas pages batch all icons on a screen into a single GUI draw call. */
    private static final int ATLAS_SIZE = 512;
    private static final int ATLAS_GUTTER = 1;
    private static final int MAX_ATLAS_GLYPH = 256;
    private static final int MAX_ATLAS_PAGES = 6;

    private static final class AtlasPage {
        final Identifier id;
        final DynamicTexture texture;
        final NativeImage image;
        int cursorX;
        int cursorY;
        int shelfH;
        int liveCount;
        boolean dirty;

        AtlasPage() {
            long seq = SEQ.incrementAndGet();
            this.id = Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "icon_atlas/" + seq);
            this.image = new NativeImage(NativeImage.Format.RGBA, ATLAS_SIZE, ATLAS_SIZE, true);
            this.texture = new DynamicTexture(() -> "aurora_icon_atlas_" + seq, this.image);
            this.texture.register(Minecraft.getInstance().getTextureManager(), this.id);
        }

        int[] allocate(int w, int h) {
            if (cursorX + w + ATLAS_GUTTER > ATLAS_SIZE) {
                cursorX = 0;
                cursorY += shelfH + ATLAS_GUTTER;
                shelfH = 0;
            }
            if (cursorY + h + ATLAS_GUTTER > ATLAS_SIZE) return null;
            int u = cursorX;
            int v = cursorY;
            cursorX += w + ATLAS_GUTTER;
            if (h > shelfH) shelfH = h;
            return new int[] { u, v };
        }
    }

    private static FT_Face face;
    /** Backing bytes for {@link #face}; FreeType reads them lazily, so this reference must outlive the face. */
    private static ByteBuffer fontBytes;
    private static volatile ByteBuffer preloadedFontBytes;
    private static volatile boolean preloadStarted;
    private static volatile boolean anyDirtyPage;
    private static boolean initFailed;
    /** Access-ordered: iteration starts at the least recently drawn raster. */
    private static final java.util.LinkedHashMap<Long, Raster> RASTERS = new java.util.LinkedHashMap<>(64, 0.75f, true);
    private static final java.util.ArrayList<AtlasPage> ATLAS_PAGES = new java.util.ArrayList<>();
    private static AtlasPage activePage;
    /**
     * Evicted rasters awaiting release. GUI blits are deferred and Vulkan keeps up
     * to 3 frames in flight, so evicted textures step through a 3-frame ring at frame
     * boundaries before {@code TextureManager.release} (glass rule 10).
     */
    private static final java.util.ArrayList<Raster> PENDING_RELEASE = new java.util.ArrayList<>();
    private static final java.util.ArrayList<Raster> RELEASE_WAIT_1 = new java.util.ArrayList<>();
    private static final java.util.ArrayList<Raster> RELEASE_WAIT_2 = new java.util.ArrayList<>();
    private static int rasterizedThisFrame;
    private static long lastFrameNs;
    /** True while rasterizations or deferred texture releases need frame-boundary housekeeping. */
    private static volatile boolean pendingWork;

    /** One rasterized icon: either a shelf-packed region in a shared atlas or a standalone texture. */
    private record Raster(Identifier id, int u, int v, int width, int height, int texW, int texH, AtlasPage page, DynamicTexture standalone) {}

    private MaterialIconRenderer() {}

    /**
     * Draws {@code icon} centered at ({@code cx}, {@code cy}) as if the
     * material-symbols font were rendered at {@code emGui} GUI units — but
     * rasterized at the device's true pixel grid instead of the shared
     * point-sampled atlas.
     *
     * <p>Falls back to the old atlas path (styled glyph via
     * {@code drawString} with pose scaling) whenever the crisp path is
     * unavailable, so call sites need no fallback logic of their own.
     */
    public static void drawIcon(GuiGraphicsExtractor g, Font font, String icon, float cx, float cy, float emGui, int argb) {
        draw(g, font, icon, cx, cy, emGui, argb, false);
    }

    /** Native glyph ink centred on the same box axis as AuroraFontRenderer.textY. */
    public static void drawInBox(GuiGraphicsExtractor g, Font font, String icon,
                                 float x, float y, float width, float height, float emGui, int argb) {
        drawIcon(g, font, icon, x + width / 2, TextAlignment.iconCenter(y, height), emGui, argb);
    }

    /**
     * {@link #drawIcon}, but rasterizing at most {@value #FRAME_BUDGET} new
     * glyphs per frame across all budgeted callers. Returns false, drawing
     * nothing, when the glyph is not cached yet and this frame's budget is
     * spent — the caller shows a placeholder and the grid fills in over a
     * few frames instead of hitching on one.
     */
    public static boolean drawIconBudgeted(GuiGraphicsExtractor g, Font font, String icon, float cx, float cy,
                                           float emGui, int argb) {
        return draw(g, font, icon, cx, cy, emGui, argb, true);
    }

    /**
     * Frame boundary, from {@code GlassSurface.beginFrame()}: releases the
     * rasters evicted during the previous frame and resets the budget.
     */
    public static void beginFrame() {
        if (!pendingWork) return;
        synchronized (LOCK) {
            releasePendingLocked();
            rasterizedThisFrame = 0;
            lastFrameNs = System.nanoTime();
            pendingWork = !PENDING_RELEASE.isEmpty() || !RELEASE_WAIT_1.isEmpty() || !RELEASE_WAIT_2.isEmpty();
        }
    }

    private static boolean draw(GuiGraphicsExtractor g, Font font, String icon, float cx, float cy, float emGui,
                                int argb, boolean budgeted) {
        if (icon == null || icon.isEmpty()) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) return false;
        float scale = MenuScaleContext.activeScale();
        if (scale <= 0f) return false;
        int cachedGuiScale = Math.max(1, Math.round(scale));
        int emPx = Math.max(1, Math.min(MAX_EM_PX, Math.round(emGui * scale)));

        Raster r;
        synchronized (LOCK) {
            // Without the frame hook (its mixin failed), fall back to a
            // clock: a frame cannot be older than this, and a long queue is
            // drained here rather than growing without bound.
            if (pendingWork && System.nanoTime() - lastFrameNs > 250_000_000L) {
                rasterizedThisFrame = 0;
                lastFrameNs = System.nanoTime();
                if (PENDING_RELEASE.size() > MAX_RASTERS) releasePendingLocked();
                pendingWork = !PENDING_RELEASE.isEmpty() || !RELEASE_WAIT_1.isEmpty() || !RELEASE_WAIT_2.isEmpty();
            }
            if (initFailed) {
                drawVanillaScaled(g, font, icon, cx, cy, emGui, argb);
                return true;
            }
            long key = key(icon.codePointAt(0), emPx, cachedGuiScale);
            r = RASTERS.get(key);
            if (r == null) {
                if (budgeted && rasterizedThisFrame >= FRAME_BUDGET) return false;
                if (!ensureFaceLocked()) {
                    drawVanillaScaled(g, font, icon, cx, cy, emGui, argb);
                    return true;
                }
                if (rasterizedThisFrame == 0 && !pendingWork) lastFrameNs = System.nanoTime();
                r = rasterizeLocked(icon.codePointAt(0), emPx, cachedGuiScale);
                rasterizedThisFrame++;
                pendingWork = true;
                if (r == null) {
                    drawVanillaScaled(g, font, icon, cx, cy, emGui, argb);
                    return true;
                }
                if (RASTERS.size() >= MAX_RASTERS) {
                    var eldest = RASTERS.entrySet().iterator();
                    PENDING_RELEASE.add(eldest.next().getValue());
                    eldest.remove();
                }
                RASTERS.put(key, r);
            }
        }

        int devX = Math.round(cx * scale - r.width() / 2f);
        int devY = Math.round(cy * scale - r.height() / 2f);
        g.pose().pushMatrix();
        g.pose().scale(1f / scale, 1f / scale);
        g.blit(NativePipelines.GUI_TEXTURED, r.id(), devX, devY, (float) r.u(), (float) r.v(),
                r.width(), r.height(),
                r.width(), r.height(), r.texW(), r.texH(), argb);
        g.pose().popMatrix();
        return true;
    }

    // ========================================================================
    //  Rasterization
    // ========================================================================

    private static long key(int codepoint, int emPx, int cachedGuiScale) {
        return ((long) codepoint << 18) | ((long) emPx << 8) | Math.min(255, Math.max(1, cachedGuiScale));
    }

    private static Raster rasterizeLocked(int codepoint, int emPx, int cachedGuiScale) {
        try {
            int canvasW, canvasH, w, h, offsetX, offsetY;
            byte[] alphaCopy;
            synchronized (FreeTypeUtil.LIBRARY_LOCK) {
                long glyphIndex = FreeType.FT_Get_Char_Index(face, codepoint);
                if (glyphIndex == 0L) return null; // codepoint not in the subset — fall back
                // FreeTypeUtil.checkError returns TRUE when the code is an ERROR
                // (vanilla's name means "did an error occur"), so the branches
                // below deliberately throw/return on `checkError(...)` being true.
                if (FreeTypeUtil.checkError(FreeType.FT_Set_Pixel_Sizes(face, 0, emPx),
                        "setting material-symbols pixel size " + emPx)) return null;
                if (FreeTypeUtil.checkError(FreeType.FT_Load_Glyph(face, (int) glyphIndex,
                        FreeType.FT_LOAD_RENDER | FreeType.FT_LOAD_NO_HINTING),
                        "loading material-symbols glyph U+" + Integer.toHexString(codepoint))) return null;

                FT_Bitmap bitmap = face.glyph().bitmap();
                w = bitmap.width();
                h = bitmap.rows();
                if (w <= 0 || h <= 0) return null;
                int pitch = bitmap.pitch();
                if (pitch <= 0) return null; // negative pitch would need bottom-up reads; FreeType never emits it here
                ByteBuffer src = bitmap.buffer(pitch * h);

                // Alpha-only gray raster → white RGBA (ABGR in NativeImage memory).
                // Pad, never scale, the native ink to an even GUI-unit canvas while keying by
                // (codepoint, emPx, cachedGuiScale) so HUD and menu scales coexist without wipes.
                canvasW = NativeIconGeometry.canvasSize(w, cachedGuiScale);
                canvasH = NativeIconGeometry.canvasSize(h, cachedGuiScale);
                offsetX = (canvasW - w) / 2;
                offsetY = (canvasH - h) / 2;
                alphaCopy = new byte[w * h];
                for (int y = 0; y < h; y++) {
                    int srcRow = y * pitch;
                    int dstRow = y * w;
                    for (int x = 0; x < w; x++) {
                        alphaCopy[dstRow + x] = src.get(srcRow + x);
                    }
                }
            }

            // Pack standard icons into shared 512x512 RGBA atlas pages so all icons on a screen
            // batch into a single GUI draw call instead of binding one texture per glyph.
            if (canvasW <= MAX_ATLAS_GLYPH && canvasH <= MAX_ATLAS_GLYPH) {
                AtlasPage page = activePage;
                int[] pos = page != null ? page.allocate(canvasW, canvasH) : null;
                if (pos == null && ATLAS_PAGES.size() < MAX_ATLAS_PAGES) {
                    page = new AtlasPage();
                    ATLAS_PAGES.add(page);
                    activePage = page;
                    pos = page.allocate(canvasW, canvasH);
                }
                if (pos != null) {
                    int u = pos[0], v = pos[1];
                    var dst = MemoryUtil.memIntBuffer(page.image.getPointer(), ATLAS_SIZE * ATLAS_SIZE);
                    for (int y = 0; y < h; y++) {
                        int srcRow = y * w;
                        int dstRow = (v + y + offsetY) * ATLAS_SIZE + u + offsetX;
                        for (int x = 0; x < w; x++) {
                            int a = alphaCopy[srcRow + x] & 0xFF;
                            if (a != 0) dst.put(dstRow + x, (a << 24) | 0x00FFFFFF);
                        }
                    }
                    if (com.aurora.client.health.MixinHealth.failed("GuiRendererGlassMixin")) {
                        page.texture.upload();
                    } else {
                        page.dirty = true;
                        anyDirtyPage = true;
                    }
                    page.liveCount++;
                    return new Raster(page.id, u, v, canvasW, canvasH, ATLAS_SIZE, ATLAS_SIZE, page, null);
                }
            }

            NativeImage img = new NativeImage(NativeImage.Format.RGBA, canvasW, canvasH, true);
            var dst = MemoryUtil.memIntBuffer(img.getPointer(), canvasW * canvasH);
            for (int y = 0; y < h; y++) {
                int srcRow = y * w;
                int dstRow = (y + offsetY) * canvasW + offsetX;
                for (int x = 0; x < w; x++) {
                    int a = alphaCopy[srcRow + x] & 0xFF;
                    if (a != 0) dst.put(dstRow + x, (a << 24) | 0x00FFFFFF);
                }
            }
            long seq = SEQ.incrementAndGet();
            Identifier id = Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "icon_glyph/" + seq);
            DynamicTexture tex = new DynamicTexture(() -> "aurora_icon_glyph_" + seq, img);
            tex.register(Minecraft.getInstance().getTextureManager(), id);
            return new Raster(id, 0, 0, canvasW, canvasH, canvasW, canvasH, null, tex);
        } catch (Throwable t) {
            LOG.warn("[Aurora] Material icon rasterization failed for U+{}; falling back to glyph atlas",
                    Integer.toHexString(codepoint), t);
            return null;
        }
    }

    /** Flushes any atlas pages modified during GUI extraction once before {@code GuiRenderer.prepare()}. */
    public static void flushPendingUploads() {
        if (!anyDirtyPage || initFailed) {
            anyDirtyPage = false;
            return;
        }
        synchronized (LOCK) {
            if (!anyDirtyPage || initFailed) {
                anyDirtyPage = false;
                return;
            }
            for (int i = 0, n = ATLAS_PAGES.size(); i < n; i++) {
                AtlasPage page = ATLAS_PAGES.get(i);
                if (page.dirty) {
                    try {
                        page.texture.upload();
                        page.dirty = false;
                    } catch (Throwable t) {
                        initFailed = true;
                        anyDirtyPage = false;
                        LOG.warn("[Aurora] Material icon atlas upload failed; falling back to glyph atlas", t);
                        return;
                    }
                }
            }
            anyDirtyPage = false;
        }
    }

    /** Reads {@code material_symbols_rounded.ttf} off the render thread so first icon open skips I/O. */
    public static void preloadFontAsync() {
        if (face != null || initFailed || preloadStarted) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getResourceManager() == null) return;
        preloadStarted = true;
        var resources = mc.getResourceManager();
        Thread.ofVirtual().name("Aurora-IconFont").start(() -> {
            try {
                if (face != null || initFailed) return;
                var opt = resources.getResource(Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, FONT_RESOURCE));
                if (opt.isEmpty()) return;
                byte[] bytes;
                try (InputStream in = opt.get().open()) {
                    bytes = in.readAllBytes();
                }
                ByteBuffer buf = ByteBuffer.allocateDirect(bytes.length).order(ByteOrder.nativeOrder());
                buf.put(bytes);
                buf.flip();
                synchronized (LOCK) {
                    if (face == null && !initFailed) {
                        preloadedFontBytes = buf;
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    /** Pre-rasterizes one icon into the shared atlas during idle warmup (no draw submitted). */
    public static boolean warmIcon(String icon, float emGui) {
        return warmIcon(icon, emGui, MenuScaleContext.splitMenuSpace().menuScale());
    }

    /** Pre-rasterizes one icon at an explicit device scale during idle warmup (no draw submitted). */
    public static boolean warmIcon(String icon, float emGui, float scale) {
        if (icon == null || icon.isEmpty() || initFailed || scale <= 0f) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) return false;
        int cachedGuiScale = Math.max(1, Math.round(scale));
        int emPx = Math.max(1, Math.min(MAX_EM_PX, Math.round(emGui * scale)));
        synchronized (LOCK) {
            if (initFailed || !ensureFaceLocked()) return false;
            long key = key(icon.codePointAt(0), emPx, cachedGuiScale);
            if (RASTERS.containsKey(key)) return false;
            Raster r = rasterizeLocked(icon.codePointAt(0), emPx, cachedGuiScale);
            if (r == null) return false;
            if (RASTERS.size() >= MAX_RASTERS) {
                var eldest = RASTERS.entrySet().iterator();
                PENDING_RELEASE.add(eldest.next().getValue());
                eldest.remove();
            }
            RASTERS.put(key, r);
            pendingWork = true;
            return true;
        }
    }

    /** Opens the FreeType icon face early during idle warmup so Frame 1 pays 0 ms. */
    public static void warmFace() {
        if (face != null || initFailed) return;
        synchronized (LOCK) {
            if (face == null && !initFailed) ensureFaceLocked();
        }
    }

    private static boolean ensureFaceLocked() {
        if (face != null) return true;
        try {
            ByteBuffer preloaded = preloadedFontBytes;
            if (preloaded != null) {
                fontBytes = preloaded;
                preloadedFontBytes = null;
            } else {
                Minecraft mc = Minecraft.getInstance();
                var resource = mc.getResourceManager()
                        .getResource(Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, FONT_RESOURCE))
                        .orElseThrow(() -> new IllegalStateException("material-symbols TTF not found"));
                byte[] bytes;
                try (InputStream in = resource.open()) {
                    bytes = in.readAllBytes();
                }
                fontBytes = ByteBuffer.allocateDirect(bytes.length).order(ByteOrder.nativeOrder());
                fontBytes.put(bytes);
                fontBytes.flip();
            }

            synchronized (FreeTypeUtil.LIBRARY_LOCK) {
                long library = FreeTypeUtil.getLibrary();
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    PointerBuffer handle = stack.mallocPointer(1);
                    // checkError returns true on error (see note in rasterizeLocked).
                    if (FreeTypeUtil.checkError(FreeType.FT_New_Memory_Face(library, fontBytes, 0, handle),
                            "opening material-symbols face")) {
                        throw new IllegalStateException("FT_New_Memory_Face failed");
                    }
                    face = FT_Face.create(handle.get(0));
                }
                if (FreeTypeUtil.checkError(FreeType.FT_Select_Charmap(face, FreeType.FT_ENCODING_UNICODE),
                        "selecting material-symbols unicode charmap")) {
                    throw new IllegalStateException("FT_Select_Charmap failed");
                }
            }
            LOG.info("[Aurora] MaterialIconRenderer active: icons render at native device resolution via FreeType");
            return true;
        } catch (Throwable t) {
            initFailed = true;
            LOG.warn("[Aurora] Material-symbols icon face unavailable; icons use the glyph atlas path", t);
            return false;
        }
    }

    /** Destroys rasters retired 3 frames ago (Vulkan 3-frames-in-flight safe, glass rule 10). */
    private static void releasePendingLocked() {
        if (!RELEASE_WAIT_2.isEmpty()) {
            Minecraft mc = Minecraft.getInstance();
            var tm = mc != null ? mc.getTextureManager() : null;
            for (Raster r : RELEASE_WAIT_2) {
                AtlasPage page = r.page();
                if (page != null) {
                    page.liveCount--;
                    if (page.liveCount <= 0 && page != activePage) {
                        ATLAS_PAGES.remove(page);
                        if (tm != null) {
                            try { tm.release(page.id); } catch (Throwable ignored) {}
                        }
                        page.texture.close();
                    }
                } else {
                    if (tm != null) {
                        try { tm.release(r.id()); } catch (Throwable ignored) {}
                    }
                    r.standalone().close();
                }
            }
            RELEASE_WAIT_2.clear();
        }
        if (!RELEASE_WAIT_1.isEmpty()) {
            RELEASE_WAIT_2.addAll(RELEASE_WAIT_1);
            RELEASE_WAIT_1.clear();
        }
        if (!PENDING_RELEASE.isEmpty()) {
            RELEASE_WAIT_1.addAll(PENDING_RELEASE);
            PENDING_RELEASE.clear();
        }
    }

    // ========================================================================
    //  Fallback — the pre-fix atlas path (soft at any texel/pixel mismatch)
    // ========================================================================

    /**
     * Old rendering: the size-11 atlas glyph pose-scaled so its advance ×
     * line-height box fits {@code emGui}. Kept pixel-compatible with the
     * previous call-site math so the fallback is visually what shipped
     * before this renderer existed.
     */
    private static void drawVanillaScaled(GuiGraphicsExtractor g, Font font, String icon, float cx, float cy, float emGui, int argb) {
        Component comp = Component.literal(icon).withStyle(SYMBOL_STYLE);
        int gw = Math.max(1, font.width(comp));
        int gh = Math.max(1, font.lineHeight);
        float scale = Math.min(8f, Math.min(emGui / gw, emGui / gh));
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().scale(scale, scale);
        g.text(font, comp.getVisualOrderText(), -gw / 2, -gh / 2, argb, false);
        g.pose().popMatrix();
    }
}
