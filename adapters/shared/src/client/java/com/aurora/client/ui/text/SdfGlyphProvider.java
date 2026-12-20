package com.aurora.client.ui.text;

import com.aurora.client.ui.util.SdfTextMath;
import com.mojang.blaze3d.font.GlyphBitmap;
import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.font.GlyphProvider;
import com.mojang.blaze3d.font.UnbakedGlyph;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.client.gui.font.CodepointMap;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.EmptyGlyph;
import net.minecraft.network.chat.Style;

import java.io.IOException;

final class SdfGlyphProvider implements GlyphProvider {
    private final GlyphProvider raster;
    private final SdfFace face;
    // Cap additional grayscale cells per provider, including all distances and unusual Unicode names.
    private int nameCells;
    private static final int MAX_NAME_CELLS = 512;
    // Direct mapped, scoped to this provider's lifetime. Deferred frames may still hold an
    // instance after replacement, so only reuse immutable, exactly matching draws.
    private final SdfInstance[] recent = new SdfInstance[512];
    private final CodepointMap<UnbakedGlyph> glyphs = new CodepointMap<>(UnbakedGlyph[]::new, UnbakedGlyph[][]::new);

    SdfGlyphProvider(GlyphProvider raster, SdfFace face) {
        this.raster = raster;
        this.face = face;
    }

    @Override public IntSet getSupportedGlyphs() { return raster.getSupportedGlyphs(); }

    @Override public UnbakedGlyph getGlyph(int codePoint) {
        UnbakedGlyph glyph = glyphs.get(codePoint);
        if (glyph != null) return glyph;
        UnbakedGlyph original = raster.getGlyph(codePoint);
        if (original == null || original instanceof EmptyGlyph) return original;
        glyph = new Glyph(original, codePoint);
        glyphs.put(codePoint, glyph);
        return glyph;
    }

    record Bounds(float left, float top, float right, float bottom) {
        static Bounds of(GlyphBitmap bitmap) {
            return new Bounds(bitmap.getLeft(), bitmap.getTop(), bitmap.getRight(), bitmap.getBottom());
        }

        Bounds padded(SdfAtlas.Cell cell) {
            int pad = SdfTextMath.SPREAD + SdfTextMath.PADDING;
            // Cell UVs are inset by 0.5 texels on every side (SdfTextMath.insetUv), so the UV span
            // covers (cell.width() - 1) texels rather than cell.width(). Offsetting the quad by
            // (pad - 0.5) matches that half-texel inset so the ink edge lands exactly at left/top/right/bottom.
            float edgePad = pad - 0.5f;
            float dx = edgePad * ((right - left) / (cell.width() - 2 * pad));
            float dy = edgePad * ((bottom - top) / (cell.height() - 2 * pad));
            return new Bounds(left - dx, top - dy, right + dx, bottom + dy);
        }
    }

    private final class Glyph implements UnbakedGlyph {
        private final UnbakedGlyph original;
        private final int codePoint;

        private Glyph(UnbakedGlyph original, int codePoint) {
            this.original = original;
            this.codePoint = codePoint;
        }

        @Override public GlyphInfo info() { return original.info(); }

        @Override public BakedGlyph bake(Stitcher stitcher) {
            return original.bake(new Stitcher() {
                @Override public BakedGlyph stitch(GlyphInfo info, GlyphBitmap bitmap) {
                    // Defer stitching into the raster atlas until the fallback path is actually needed:
                    // SDF draws never read the raster texture, avoiding 2x FreeType work and unused atlas pages.
                    return new Pair(info, stitcher, bitmap, Bounds.of(bitmap), codePoint);
                }

                @Override public BakedGlyph getMissing() { return stitcher.getMissing(); }
            });
        }
    }

    private final class Pair implements BakedGlyph {
        private final GlyphInfo info;
        private final UnbakedGlyph.Stitcher stitcher;
        private GlyphBitmap pendingBitmap;
        private BakedGlyph raster;
        private BakedGlyph[] nameGlyphs;
        private final Bounds bounds;
        private final int codePoint;
        private boolean attempted;
        private SdfAtlas.Cell cell;
        private Bounds quad;

        private Pair(GlyphInfo info, UnbakedGlyph.Stitcher stitcher, GlyphBitmap bitmap, Bounds bounds, int codePoint) {
            this.info = info;
            this.stitcher = stitcher;
            this.pendingBitmap = bitmap;
            this.bounds = bounds;
            this.codePoint = codePoint;
        }

        @Override public GlyphInfo info() { return info; }

        @Override public TextRenderable.Styled createGlyph(float penX, float penY, int color, int shadowColor,
                                                           Style style, float boldOffset, float shadowOffset) {
            int tier = PlayerNameText.worldTier();
            if (tier >= 0 && SdfTextSupport.enabled()) {
                return nameGlyph(tier).createGlyph(penX, penY, color, shadowColor, style, boldOffset, shadowOffset);
            }
            if (SdfTextSupport.drawing() && NativeSdfText.pipelineAvailable()) {
                if (!attempted) prepareCell();
                if (quad != null) {
                    int hash = 31 * (31 * codePoint + Float.floatToIntBits(penX)) + Float.floatToIntBits(penY);
                    int slot = (hash * 0x9e3779b9) >>> 23;
                    SdfInstance cached = recent[slot];
                    if (cached != null && cached.matches(bounds, penX, penY, color, shadowColor, style, boldOffset, shadowOffset))
                        return cached;
                    var glyph = NativeSdfText.glyph(cell, penX, penY, color, shadowColor, style, info.getAdvance(style.isBold()),
                            boldOffset, shadowOffset, bounds, quad);
                    if (glyph instanceof SdfInstance instance && style.getHoverEvent() == null && style.getClickEvent() == null)
                        recent[slot] = instance;
                    return glyph;
                }
            }
            return rasterGlyph().createGlyph(penX, penY, color, shadowColor, style, boldOffset, shadowOffset);
        }

        // World text must keep vanilla's light, depth, shadow and see-through passes. Convert
        // the distance field to ordinary grayscale coverage once, then reuse the stitched glyph.
        private BakedGlyph nameGlyph(int tier) {
            if (nameGlyphs != null && nameGlyphs[tier] != null) return nameGlyphs[tier];
            if (nameCells >= MAX_NAME_CELLS || !SdfTextSupport.canWarmGlyph()) return rasterGlyph();
            long start = System.nanoTime();
            try {
                if (nameGlyphs == null) nameGlyphs = new BakedGlyph[4];
                SdfStrike.Bitmap bitmap = face.render(codePoint);
                if (bitmap == null) return nameGlyphs[tier] = rasterGlyph();
                BakedGlyph glyph = stitcher.stitch(info, new NameGlyphBitmap(bitmap, bounds, tier));
                nameCells++;
                return nameGlyphs[tier] = glyph;
            } catch (IOException | RuntimeException | LinkageError failure) {
                return nameGlyphs[tier] = rasterGlyph();
            } finally {
                SdfTextSupport.recordWarmup(start);
            }
        }

        private BakedGlyph rasterGlyph() {
            if (raster == null) {
                GlyphBitmap bitmap = pendingBitmap;
                pendingBitmap = null;
                raster = bitmap != null ? stitcher.stitch(info, bitmap) : stitcher.getMissing();
            }
            return raster;
        }

        private void prepareCell() {
            boolean warm = !face.cached(codePoint);
            if (warm && !SdfTextSupport.canWarmGlyph()) return;
            attempted = true;
            long start = warm ? System.nanoTime() : 0;
            try {
                cell = face.cell(codePoint);
                if (cell != null) quad = bounds.padded(cell);
            } catch (IOException | RuntimeException | LinkageError failure) {
                SdfTextSupport.fail("glyph rasterization or atlas upload", failure);
            } finally {
                if (warm) SdfTextSupport.recordWarmup(start);
            }
        }
    }
}
