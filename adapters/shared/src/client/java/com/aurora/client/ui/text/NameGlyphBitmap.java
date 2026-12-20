package com.aurora.client.ui.text;

import com.aurora.client.ui.util.SdfTextMath;

/** A private strike bitmap, consumed synchronously by the vanilla font stitcher. */
final class NameGlyphBitmap extends NativeSdfText.Upload {
    private final SdfGlyphProvider.Bounds bounds;
    private final float padX, padY;

    NameGlyphBitmap(SdfStrike.Bitmap bitmap, SdfGlyphProvider.Bounds bounds, int tier) {
        super(coverage(bitmap, tier));
        this.bounds = bounds;
        int pad = SdfTextMath.SPREAD + SdfTextMath.PADDING;
        // Vanilla sheet UVs span the full cell. Keep the ink aligned to the measured raster.
        padX = pad * (bounds.right() - bounds.left()) / (bitmap.width() - 2 * pad);
        padY = pad * (bounds.bottom() - bounds.top()) / (bitmap.height() - 2 * pad);
    }

    static SdfStrike.Bitmap coverage(SdfStrike.Bitmap source, int tier) {
        // The world atlas is nearest sampled. For large labels double the sampling
        // density *before* thresholding, so even sub-texel curves survive magnification.
        boolean doubleSize = tier >= 2 && Math.max(source.width(), source.height()) <= SdfAtlas.MAX_CELL / 2;
        int scale = doubleSize ? 2 : 1;
        int w = source.width() * scale, h = source.height() * scale;
        float footprint = 1.2f * SdfTextMath.STRIKE_SIZE / (12 << tier);
        byte[] pixels = doubleSize ? new byte[w * h] : source.pixels();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int pos = y * w + x;
                float encoded = doubleSize ? sample(source, x, y) : pixels[pos] & 255;
                float distance = (encoded - SdfTextMath.EDGE_BYTE) * (SdfTextMath.SPREAD / (float) SdfTextMath.EDGE_BYTE);
                // A small bias keeps the weight close to the unfiltered world glyph.
                float alpha = Math.clamp(0.5f + (distance - 0.10f) / footprint, 0f, 1f);
                pixels[pos] = (byte) Math.round(255 * alpha);
            }
        }
        return doubleSize ? new SdfStrike.Bitmap(w, h, pixels) : source;
    }

    private static float sample(SdfStrike.Bitmap source, int x, int y) {
        int w = source.width(), i = (y >> 1) * w + (x >> 1);
        int dx = (x & 1) == 0 ? -1 : 1, dy = (y & 1) == 0 ? -w : w;
        // Each destination center lies a quarter texel from the nearest source center.
        byte[] data = source.pixels();
        if (x == 0 || y == 0 || x == 2 * w - 1 || y == 2 * source.height() - 1) return 0;
        return (9 * (data[i] & 255) + 3 * (data[i + dx] & 255)
                + 3 * (data[i + dy] & 255) + (data[i + dx + dy] & 255)) / 16f;
    }

    @Override public float getLeft() { return bounds.left() - padX; }
    @Override public float getRight() { return bounds.right() + padX; }
    @Override public float getTop() { return bounds.top() - padY; }
    @Override public float getBottom() { return bounds.bottom() + padY; }
}
