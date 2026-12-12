package com.aurora.client.worldmap;

/** Reused bounded HUD-label layout. Selected/nearest labels are offered first. */
public final class MarkerLabelLayout {
    private final float[] left = new float[64], top = new float[64], right = new float[64], bottom = new float[64];
    // One exclusion per marker plus the player and four compass points.
    private static final int EXCLUSIONS = WaypointQuery.MAX_MARKERS + 5;
    private final float[] reservedLeft = new float[EXCLUSIONS], reservedTop = new float[EXCLUSIONS],
            reservedRight = new float[EXCLUSIONS], reservedBottom = new float[EXCLUSIONS];
    private int count, reserved;
    private float centerX, bottomY;
    public void reset() { count = 0; reserved = 0; }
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
        reservedLeft[reserved] = x; reservedTop[reserved] = y;
        reservedRight[reserved] = x + width; reservedBottom[reserved++] = y + height;
    }
    public boolean place(float x, float y, float width, float height, int screenWidth, int screenHeight) {
        if (count >= left.length || width > screenWidth - 8 || height > screenHeight - 12
                || !Float.isFinite(x) || !Float.isFinite(y)) return false;
        centerX = (float) MapTransform.bounded(x, 4 + width / 2, screenWidth - 4 - width / 2);
        bottomY = (float) MapTransform.bounded(y, height + 4, screenHeight - 8);
        float l = centerX - width / 2, t = bottomY - height, r = centerX + width / 2;
        for (int i = 0; i < reserved; i++)
            if (l < reservedRight[i] + 3 && r > reservedLeft[i] - 3 && t < reservedBottom[i] + 3 && bottomY > reservedTop[i] - 3) return false;
        for (int i = 0; i < count; i++)
            if (l < right[i] + 3 && r > left[i] - 3 && t < bottom[i] + 3 && bottomY > top[i] - 3) return false;
        left[count] = l; top[count] = t; right[count] = r; bottom[count++] = bottomY;
        return true;
    }
}
