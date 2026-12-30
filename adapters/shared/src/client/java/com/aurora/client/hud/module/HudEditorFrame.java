package com.aurora.client.hud.module;

/** Screen-owned geometry shared by the editor's painter and pointer dispatch. */
public final class HudEditorFrame {
    public static final int BADGE = 9;
    private static final int GRIP = 6;
    private final HudModule module;
    private int intrinsicWidth, intrinsicHeight;
    private int x, y, width, height, badgeX, badgeY;
    private boolean measured, badgeVisible;

    public HudEditorFrame(HudModule module) {
        this.module = module;
    }

    public int x() { return x; }
    public int y() { return y; }
    public int width() { return width; }
    public int height() { return height; }
    public int badgeX() { return badgeX; }
    public int badgeY() { return badgeY; }
    public boolean measured() { return measured; }
    public boolean badgeVisible() { return badgeVisible; }
    public void setBadgeVisible(boolean visible) { badgeVisible = visible; }

    public void invalidate() {
        measured = badgeVisible = false;
    }

    /** Test the previous paint before sampling live text. Even the first frame of hover can change size. */
    public void refresh(int screenW, int screenH, int mx, int my, boolean dragging) {
        if (measured && (dragging || hitPriority(mx, my, true) > 0)) return;
        intrinsicWidth = module.getWidth();
        intrinsicHeight = module.getHeight();
        place(screenW, screenH);
    }

    /** During a gesture only the user's placement and scale can change the frame. */
    public void place(int screenW, int screenH) {
        width = scaledWidth(module.scale);
        height = scaledHeight(module.scale);
        x = module.screenX(screenW, width);
        y = module.screenY(screenH, height);
        badgeX = Math.clamp(x + width - BADGE - 2, 0, Math.max(0, screenW - BADGE));
        badgeY = Math.clamp(y + 2, 0, Math.max(0, screenH - BADGE));
        measured = true;
    }

    public int scaledWidth(float scale) { return Math.round(intrinsicWidth * scale); }
    public int scaledHeight(float scale) { return Math.round(intrinsicHeight * scale); }

    public boolean onBadge(int mx, int my) {
        return badgeVisible && module.enabled && mx >= badgeX && mx < badgeX + BADGE
                && my >= badgeY && my < badgeY + BADGE;
    }

    /** A visible X beats a body, a body beats a neighbour's invisible margin. Paint order breaks ties. */
    public int hitPriority(int mx, int my, boolean badges) {
        if (!measured) return 0;
        if (badges && onBadge(mx, my)) return 3;
        if (mx >= x && mx < x + width && my >= y && my < y + height) return 2;
        if (mx >= x - GRIP && mx < x + width + GRIP && my >= y - GRIP && my < y + height + GRIP) return 1;
        return 0;
    }

    /** Hidden and locked modules have no resize handles. */
    public boolean onCorner(int mx, int my) {
        return module.enabled && !module.locked
                && Math.min(Math.abs(mx - x), Math.abs(mx - x - width)) <= GRIP
                && Math.min(Math.abs(my - y), Math.abs(my - y - height)) <= GRIP;
    }

    /** Project the pointer delta onto the original diagonal. Crossing the pivot cannot reverse the resize. */
    public static float resizeScale(float initial, int dx, int dy, int diagonalX, int diagonalY) {
        double lengthSquared = (double) diagonalX * diagonalX + (double) diagonalY * diagonalY;
        if (lengthSquared == 0) return initial;
        double delta = ((double) dx * diagonalX + (double) dy * diagonalY) / lengthSquared;
        return Math.clamp((float) (initial * (1 + delta)), HudModule.MIN_SCALE, HudModule.MAX_SCALE);
    }
}
