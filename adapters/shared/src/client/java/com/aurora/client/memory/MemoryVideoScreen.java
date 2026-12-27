package com.aurora.client.memory;

import com.aurora.client.adapter.DynamicTexture;
import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativePipelines;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.TooltipPresenter;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiLayerCache;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.file.Path;

/** One texture per open player. Seeking swaps the decoder without invalidating queued blits. */
public final class MemoryVideoScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int PAD = 10, BUTTON = 20;
    private static int sequence;
    private static MemoryVideo active;
    private final Screen parent;
    private final Path executable, file;
    private MemoryVideo video;
    private DynamicTexture texture;
    private Identifier id;
    private ByteBuffer pixels;
    private int x, y, w, h, bar;
    private boolean shown;
    private long duration, lastSecond = -1, lastDuration = -1;
    private String time, name;
    private int stampWidth;
    private long nextSkip;
    private ButtonWidget play, mute;

    MemoryVideoScreen(Screen parent, Path executable, Path file) {
        super(Component.literal("Memory video"));
        this.parent = parent;
        this.executable = executable;
        this.file = file;
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override protected void init() {
        w = Math.min(width - 2 * PAD - 8, (height - 2 * PAD - 76) * 16 / 9);
        h = w * 9 / 16;
        x = (width - w) / 2;
        y = (height - h - 68) / 2 + 22;
        bar = y + h + 9;
        int by = bar + 10;
        lastSecond = -1;
        name = AuroraFontRenderer.ellipsize(font, AuroraConfig.get().streamerModeEnabled
                ? "Memory video" : file.getFileName().toString(), w - 60, 1);
        if (video == null) seek(0);
        play = button(x, by, 56, "Pause", "Play or pause (Space).", this::toggle);
        mute = button(x + 61, by, 60, "Mute", "Mute or unmute this video (M).", () -> video.mute(!video.muted()));
        button(x + w - 52, y - 23, 52, "Done", "Return to videos.", this::onClose);
        updateLabels();
    }

    private ButtonWidget button(int left, int top, int width, String text, String tip, Runnable action) {
        return addRenderableWidget(ButtonWidget.semantic(left, top, width, BUTTON, Component.literal(text), tip, action));
    }

    private void toggle() {
        if (video.ended()) seek(0);
        else video.togglePause();
        updateLabels();
    }

    private void seek(long ms) {
        boolean paused = video != null && video.paused() && !video.ended();
        boolean muted = video != null && video.muted();
        if (video != null) video.close();
        long target = Math.clamp(ms, 0, duration > 0 ? Math.max(0, duration - 50) : Long.MAX_VALUE);
        active = video = new MemoryVideo(executable, file, target, paused, muted);
        shown = false;
    }

    private void updateLabels() {
        String action = video.failed() ? "Retry" : video.ended() ? "Replay" : video.paused() ? "Play" : "Pause";
        if (!action.equals(play.getMessage().getString())) play.setMessage(Component.literal(action));
        String sound = video.muted() ? "Unmute" : "Mute";
        if (!sound.equals(mute.getMessage().getString())) mute.setMessage(Component.literal(sound));
        mute.active = video.hasAudio();
        if (video.durationMs() > 0) duration = video.durationMs();
        long second = video.ended() && !video.failed() && duration > 0
                ? Math.round(duration / 1000.0) : video.positionMs() / 1000;
        if (second != lastSecond || duration != lastDuration) {
            lastSecond = second;
            lastDuration = duration;
            String elapsed = MemoryNotices.elapsed(second * 1000) + (duration > 0 ? " / " + MemoryNotices.duration(duration) : "");
            time = AuroraFontRenderer.ellipsize(font, elapsed, Math.max(1, w - 126), 1);
            stampWidth = font.width(time);
        }
    }

    @Override public void tick() {
        super.tick();
        updateLabels();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, x - PAD, y - 24 - PAD, w + 2 * PAD, h + 64 + 2 * PAD,
                radius, MaterialSurface.frameInset(radius), width, height);
        int ink = MaterialSurface.color(ThemeToken.ON_SURFACE);
        g.text(font, name, x, AuroraFontRenderer.textY(font, y - 23, BUTTON), ink, false);
        if (texture == null) {
            id = Identifier.fromNamespaceAndPath("aurora", "memory/video_" + ++sequence);
            texture = new DynamicTexture(() -> "Memory video", MemoryVideo.WIDTH, MemoryVideo.HEIGHT, true);
            texture.register(minecraft.getTextureManager(), id);
            pixels = MemoryUtil.memByteBuffer(texture.getPixels().getPointer(), MemoryVideo.WIDTH * MemoryVideo.HEIGHT * 4);
        }
        if (video.copyFrame(pixels)) {
            texture.upload();
            shown = true;
        }
        if (shown && !video.failed()) {
            g.blit(NativePipelines.GUI_TEXTURED, id, x, y, 0f, 0f, w, h, MemoryVideo.WIDTH, MemoryVideo.HEIGHT,
                    MemoryVideo.WIDTH, MemoryVideo.HEIGHT, -1);
        } else {
            g.fill(x, y, x + w, y + h, 0xff000000);
            String status = video.failed() ? "Can't play this video" : "Loading...";
            g.text(font, status, x + (w - font.width(status)) / 2, y + h / 2 - 4, ink, false);
        }
        g.fill(x, bar - 2, x + w, bar + 2, MaterialSurface.color(ThemeToken.SURFACE_VARIANT));
        if (duration > 0) {
            int end = x + (video.ended() && !video.failed() ? w : (int) Math.min(w, video.positionMs() * w / duration));
            g.fill(x, bar - 2, end, bar + 2, MaterialSurface.color(ThemeToken.ACCENT));
            g.fill(end - 2, bar - 4, end + 2, bar + 4, ink);
        }
        g.text(font, time, x + w - stampWidth, AuroraFontRenderer.textY(font, bar + 10, BUTTON), ink, false);
        super.extractRenderState(g, mx, my, delta);
        TooltipPresenter.draw(g, 0, 0, width, height);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (event.button() == 0 && duration > 0 && Math.abs(event.y() - bar) <= 6
                && event.x() >= x && event.x() <= x + w) {
            seek(Math.round((event.x() - x) / w * duration));
            return true;
        }
        return super.mouseClicked(event, twice);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        switch (event.key()) {
            case InputConstants.KEY_SPACE -> toggle();
            case InputConstants.KEY_LEFT, InputConstants.KEY_RIGHT -> {
                // Holding an arrow should not launch decoders at the OS key repeat rate.
                long now = System.nanoTime();
                if (now >= nextSkip) {
                    nextSkip = now + 250_000_000L;
                    seek(video.positionMs() + (event.key() == InputConstants.KEY_LEFT ? -5000 : 5000));
                }
            }
            case InputConstants.KEY_M -> video.mute(!video.muted());
            default -> { return super.keyPressed(event); }
        }
        return true;
    }

    @Override public void removed() {
        super.removed();
        if (active == video) active = null;
        if (video != null) video.close();
        video = null;
        if (texture != null) UiLayerCache.retireTexture(id, texture, texture.getPixels());
        texture = null;
        pixels = null;
    }

    public static void shutdown() {
        if (active != null) active.close();
        active = null;
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }
}
