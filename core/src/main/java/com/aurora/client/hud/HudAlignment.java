package com.aurora.client.hud;

/** One reusable axis of a move gesture. Compare absolute cursor positions, never the previous snap. */
public final class HudAlignment {
    private static final int RANGE = 3;
    private int start, size, extent, delta, line;

    public void reset(int position, int length, int screen) {
        start = position;
        size = length;
        extent = screen;
        line = -1;
        delta = 0;
        consider(0, 0);
        consider((screen - length) / 2, screen / 2);
        consider(screen - length, screen);
    }

    public void include(int position, int length) {
        if (length <= 0) return;
        consider(position, position);
        consider(position + length - size, position + length);
        consider(position + length / 2 - size / 2, position + length / 2);
        consider(position - size, position);
        consider(position + length, position + length);
    }

    private void consider(int candidate, int guide) {
        int distance = Math.abs(candidate - start);
        if (candidate < 0 || candidate + size > extent || distance > RANGE
                || line >= 0 && distance >= Math.abs(delta)) return;
        delta = candidate - start;
        line = Math.min(extent - 1, guide);
    }

    public int line() { return line; }
    public int snapped() { return start + delta; }
}
