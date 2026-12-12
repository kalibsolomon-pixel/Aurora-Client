package com.aurora.client.chat;

/** GUI-space bounds of the visible message rows. Reused on the render thread. */
public final class ChatViewport {
    private float right, top, bottom, scale;
    private int rows, baseline, lineHeight;

    public void update(int screenHeight, int width, float scale, int lineHeight, int visibleRows) {
        rows = scale > 0 && lineHeight > 0 ? Math.max(0, visibleRows) : 0;
        if (rows == 0) return;
        // Vanilla rounds in unscaled space, then applies the chat pose. The background
        // includes four units of left padding and eight units after the text.
        right = ((int) Math.ceil(width / scale) + 12) * scale;
        this.scale = scale;
        this.lineHeight = lineHeight;
        baseline = (int) Math.floor((screenHeight - 40) / scale);
        bottom = baseline * scale;
        top = (baseline - rows * lineHeight) * scale;
    }

    public boolean intersects(int x, int y, int width, int height) {
        return rows > 0 && width > 0 && height > 0
                && x < right && x + width > 0 && y < bottom && y + height > top;
    }

    /** Row zero is the newest visible message. Each row includes its top edge only. */
    public int rowAt(double x, double y) {
        if (rows == 0 || x < 0 || x >= right || y < top || y >= bottom) return -1;
        // Only on a copy click. Scale each edge just like the renderer to avoid rounding
        // to the neighboring line at fractional scales. Never walk the retained history.
        for (int i = 0; i < rows; i++) {
            if (y >= (baseline - (i + 1) * lineHeight) * scale) return i;
        }
        return -1;
    }
}
