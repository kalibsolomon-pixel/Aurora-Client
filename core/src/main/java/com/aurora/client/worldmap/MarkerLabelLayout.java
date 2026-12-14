package com.aurora.client.worldmap;

import java.util.Arrays;

/** Reused bounded HUD-label layout. Selected/nearest labels are offered first. */
public final class MarkerLabelLayout {
    // Expand obstacles once when they enter the layout. A candidate can try several positions.
    private static final int GAP = 3;
    // Placed labels fit inside a 64-bit mask per row band when the exclusion set is large.
    private static final int LABELS = 64;
    // One exclusion per marker plus the player and four compass points.
    private static final int EXCLUSIONS = WaypointQuery.MAX_MARKERS + 5;
    private static final int BANDS = 32, INDEX_THRESHOLD = 80;
    private static final double MIN_BAND_HEIGHT = 10.0;
    private final float[] left = new float[LABELS], top = new float[LABELS],
            right = new float[LABELS], bottom = new float[LABELS];
    private final float[] reservedLeft = new float[EXCLUSIONS], reservedTop = new float[EXCLUSIONS],
            reservedRight = new float[EXCLUSIONS], reservedBottom = new float[EXCLUSIONS];
    private int count, reserved;
    private float centerX, bottomY;
    private BandIndex index;

    public void reset() {
        count = 0;
        reserved = 0;
        if (index != null) index.clear();
    }
    public float centerX() { return centerX; }
    public float bottomY() { return bottomY; }

    /** Protect the reticle and vanilla hotbar before trying the projected labels. */
    public void resetHud(int sw, int sh) {
        reset();
        reserve(sw * .5f - 12, sh * .5f - 12, 24, 24);
        reserve(sw * .5f - 92, sh - 24, 184, 24);
    }

    public boolean placeHud(float x, float y, float w, float h, int sw, int sh, boolean selected) {
        if (place(x, y, w, h, sw, sh)) return true;
        // Shift a centered label just clear of the reticle. Keep its bearing.
        if (Math.abs(x - sw * .5f) < w / 2 + 15 && Math.abs(y - sh * .5f) < h + 15
                && place(x, sh * .5f - 16, w, h, sw, sh)) return true;
        if (place(x, y - h - 4, w, h, sw, sh) || place(x, y + h + 4, w, h, sw, sh)) return true;
        return selected && place(sw * .5f, h + 6, w, h, sw, sh);
    }
    /** Fixed chrome exclusion, without relocating it or changing the last placed label. */
    public void reserve(float x, float y, float width, float height) {
        if (reserved >= reservedLeft.length || !Float.isFinite(x) || !Float.isFinite(y)
                || !Float.isFinite(width) || !Float.isFinite(height) || width <= 0 || height <= 0) return;
        reservedLeft[reserved] = x - GAP; reservedTop[reserved] = y - GAP;
        reservedRight[reserved] = x + width + GAP; reservedBottom[reserved++] = y + height + GAP;
    }
    public boolean place(float x, float y, float width, float height, int screenWidth, int screenHeight) {
        if (count >= left.length || width > screenWidth - 8 || height > screenHeight - 12
                || !Float.isFinite(x) || !Float.isFinite(y)) return false;
        centerX = (float) MapTransform.bounded(x, 4 + width / 2, screenWidth - 4 - width / 2);
        bottomY = (float) MapTransform.bounded(y, height + 4, screenHeight - 8);
        float l = centerX - width / 2, t = bottomY - height, r = centerX + width / 2;
        if (reserved >= INDEX_THRESHOLD) {
            if (blockedIndexed(l, t, r, bottomY, screenHeight)) return false;
        } else {
            // Text plates tend to be wider than they are tall. Reject disjoint rows first.
            for (int i = 0; i < reserved; i++)
                if (t < reservedBottom[i] && bottomY > reservedTop[i] && l < reservedRight[i] && r > reservedLeft[i]) return false;
            for (int i = 0; i < count; i++)
                if (t < bottom[i] && bottomY > top[i] && l < right[i] && r > left[i]) return false;
        }
        left[count] = l - GAP; top[count] = t - GAP; right[count] = r + GAP; bottom[count++] = bottomY + GAP;
        return true;
    }

    private boolean blockedIndexed(float l, float t, float r, float by, int screenHeight) {
        BandIndex bands = index;
        if (bands == null) index = bands = new BandIndex();
        return bands.blocked(l, t, r, by, screenHeight);
    }

    /** Lazy vertical-band index, allocated only for crowded maps with many reserved icons. */
    private final class BandIndex {
        private final int[] start = new int[BANDS], end = new int[BANDS];
        private final float[] maxBottom = new float[BANDS];
        private final byte[] reservedBand = new byte[EXCLUSIONS];
        private final float[] sortedLeft = new float[EXCLUSIONS], sortedTop = new float[EXCLUSIONS],
                sortedRight = new float[EXCLUSIONS], sortedBottom = new float[EXCLUSIONS];
        private final long[] placedMask = new long[BANDS];
        private int indexedReserved, indexedPlaced = -1, indexedHeight = -1;
        private double invBand, maxReservedSpan;

        void clear() {
            indexedReserved = 0;
            indexedPlaced = -1;
        }

        private int band(double y) {
            double scaled = y * invBand;
            if (!(scaled > 0)) return 0;
            if (scaled >= BANDS - 1) return BANDS - 1;
            return (int) scaled;
        }

        private void ensureReserved(int screenHeight) {
            if (indexedHeight != screenHeight) {
                indexedHeight = screenHeight;
                invBand = screenHeight > 0 ? 1.0 / Math.max(MIN_BAND_HEIGHT, screenHeight / (double) BANDS) : 0.0;
                indexedReserved = 0;
                indexedPlaced = -1;
            }
            if (indexedReserved == reserved) return;
            Arrays.fill(start, 0);
            double maxSpan = 0.0;
            for (int i = 0; i < reserved; i++) {
                double rt = reservedTop[i], rb = reservedBottom[i];
                double span = rb - rt;
                if (span > maxSpan) maxSpan = span;
                int b = band(rt);
                reservedBand[i] = (byte) b;
                start[b]++;
            }
            maxReservedSpan = Double.isFinite(maxSpan) ? maxSpan * (1.0 + 1e-12) + 1e-6 : Double.POSITIVE_INFINITY;
            int sum = 0;
            for (int b = 0; b < BANDS; b++) {
                int c = start[b];
                start[b] = sum;
                end[b] = sum;
                maxBottom[b] = Float.NEGATIVE_INFINITY;
                sum += c;
            }
            for (int i = 0; i < reserved; i++) {
                int b = reservedBand[i];
                int at = end[b]++;
                float rb = reservedBottom[i];
                sortedLeft[at] = reservedLeft[i];
                sortedTop[at] = reservedTop[i];
                sortedRight[at] = reservedRight[i];
                sortedBottom[at] = rb;
                if (rb > maxBottom[b]) maxBottom[b] = rb;
            }
            indexedReserved = reserved;
        }

        private boolean hitReservedBand(int b, float l, float t, float r, float by) {
            if (maxBottom[b] <= t) return false;
            int limit = end[b];
            for (int i = start[b]; i < limit; i++)
                if (l < sortedRight[i] && r > sortedLeft[i] && t < sortedBottom[i] && by > sortedTop[i]) return true;
            return false;
        }

        boolean blocked(float l, float t, float r, float by, int screenHeight) {
            if (indexedReserved != reserved || indexedHeight != screenHeight) ensureReserved(screenHeight);
            if (count > 0) {
                if (count < 8) {
                    for (int i = 0; i < count; i++)
                        if (t < bottom[i] && by > top[i] && l < right[i] && r > left[i]) return true;
                } else {
                    if (indexedPlaced < 0) {
                        Arrays.fill(placedMask, 0L);
                        indexedPlaced = 0;
                    }
                    while (indexedPlaced < count) {
                        int i = indexedPlaced++;
                        int lo = band(Math.min(top[i], bottom[i])), hi = band(Math.max(top[i], bottom[i]));
                        long bit = 1L << i;
                        for (int b = lo; b <= hi; b++) placedMask[b] |= bit;
                    }
                    int pLo = band(Math.min(t, by)), pHi = band(Math.max(t, by));
                    long mask = placedMask[pLo];
                    for (int b = pLo + 1; b <= pHi; b++) mask |= placedMask[b];
                    while (mask != 0L) {
                        int i = Long.numberOfTrailingZeros(mask);
                        mask &= mask - 1;
                        if (l < right[i] && r > left[i] && t < bottom[i] && by > top[i]) return true;
                    }
                }
            }
            int hi = band(by);
            int lo = Double.isFinite(maxReservedSpan) ? band((double) t - maxReservedSpan) : 0;
            if (lo > hi) lo = 0;
            int mid = Math.max(lo, Math.min(hi, band(t)));
            for (int b = mid; b >= lo; b--) if (hitReservedBand(b, l, t, r, by)) return true;
            for (int b = mid + 1; b <= hi; b++) if (hitReservedBand(b, l, t, r, by)) return true;
            return false;
        }
    }
}
