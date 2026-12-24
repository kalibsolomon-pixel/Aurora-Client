package com.aurora.client.media;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.HudTextPainter;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MenuScaleContext;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** A single clipped, repeating line. Each surface owns its playback clock and width cache. */
public final class TrackTitle {
    private String title, artist, album, shortened;
    private Font font;
    private long last, elapsed, metrics;
    private int width, stride, room, em;
    private boolean playing;

    public void draw(GuiGraphicsExtractor g, Font face, MediaTrackState track, String text,
                     int x, int y, int available, int color, boolean hud) {
        if (available <= 0) return;
        long now = System.nanoTime();
        long key = AuroraFontRenderer.metricsKey();
        if (font != face || metrics != key || room != available || !text.equals(title)
                || !track.artist().equals(artist) || !track.album().equals(album)) {
            font = face;
            title = text;
            artist = track.artist();
            album = track.album();
            room = available;
            metrics = key;
            width = face.width(text);
            em = AuroraFontRenderer.bodyLineHeight(face);
            stride = width + Math.round(2.5f * em);
            shortened = width > room ? AuroraFontRenderer.ellipsize(face, text, room, 0) : text;
            elapsed = 0;
            playing = false;
        }
        if (playing && track.playing() && now - last < 1_000_000_000L) elapsed += now - last;
        last = now;
        playing = track.playing();
        if (width <= room || AuroraConfig.get().reducedMotion || !track.active()) {
            elapsed = 0;
            paint(g, shortened, x, y, color, hud);
            return;
        }
        float offset = MediaMotion.offset(elapsed, stride, em);
        MenuScaleContext.enableScissor(g, x, y - 2, x + room, y + em + 3);
        g.pose().pushMatrix();
        try {
            g.pose().translate(-offset, 0f);
            paint(g, title, x, y, color, hud);
            if (stride - offset < room) paint(g, title, x + stride, y, color, hud);
        } finally {
            g.pose().popMatrix();
            g.disableScissor();
        }
    }

    private void paint(GuiGraphicsExtractor g, String text, int x, int y, int color, boolean hud) {
        if (hud) HudTextPainter.draw(g, font, text, x, y, color);
        else g.text(font, text, x, y, color, false);
    }
}
