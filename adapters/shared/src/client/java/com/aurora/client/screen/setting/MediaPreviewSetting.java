package com.aurora.client.screen.setting;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.media.*;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The preview and the HUD share a single spectrum while either is visible. */
public final class MediaPreviewSetting extends FeatureSetting {
    private final TrackTitle marquee = new TrackTitle();
    private final SpectrumBars bars = new SpectrumBars();
    private long second = -1, duration = -1;
    private String clock = "", artist, subtitle = "Now Playing";
    private boolean playing;
    public MediaPreviewSetting() { super("Now Playing"); }
    @Override public int baseHeight() { return 44; }
    @Override public boolean mouseClicked(double x, double y, int button, int left, int top, int width) { return false; }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int width, int mx, int my) {
        var font = Minecraft.getInstance().font;
        var state = MediaPlayback.current();
        var cfg = AuroraConfig.get();
        int room = Math.max(0, width - 16);
        int primary = ThemeManager.color(ThemeToken.ON_BACKGROUND);
        int muted = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        long pos = state.effectivePositionMs(System.currentTimeMillis()) / 1000;
        if (second != pos || duration != state.durationMs()) {
            second = pos;
            duration = state.durationMs();
            clock = MediaTrackState.formatTime(pos * 1000) + " / " + MediaTrackState.formatTime(duration);
        }
        String time = state.active() && duration > 0 ? AuroraFontRenderer.ellipsize(font, clock, room / 2, 0) : "";
        int timeWidth = font.width(time);
        String title = state.active() ? state.title() : MediaPlayback.status();
        marquee.draw(g, font, state, title, x + 8, y + 4, room, primary, false);
        if (state.playing() != playing || !state.artist().equals(artist)) {
            artist = state.artist();
            playing = state.playing();
            subtitle = (playing ? "Playing" : "Paused") + (artist.isBlank() ? "" : "  /  " + artist);
        }
        String detail = state.active() ? subtitle : "Now Playing";
        if (state.active() && MediaPlayback.desktopUnavailable()) detail = MediaPlayback.status();
        g.text(font, AuroraFontRenderer.ellipsize(font, detail, Math.max(0, room - timeWidth - 6), 0),
                x + 8, y + 18, muted, false);
        g.text(font, time, x + 8 + room - timeWidth, y + 18, muted, false);
        if (cfg.mediaHudSpectrum && cfg.mediaNowPlayingHudEnabled && (cfg.mediaLocalMusic || MediaPlayback.wantsDesktop(cfg)))
            bars.draw(g, x + 8, y + 31, room, 10, ThemeManager.color(ThemeToken.ACCENT));
    }
}
