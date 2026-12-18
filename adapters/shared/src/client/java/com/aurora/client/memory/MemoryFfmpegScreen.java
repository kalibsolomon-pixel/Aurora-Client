package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Asks before Aurora downloads FFmpeg for video exports (ADR 0012): a small
 * dialog sized to what it says, in plain words. It names the size, where the
 * build comes from, where it is kept and its licence before any network
 * request starts, then shows the download's progress in place. On macOS,
 * where BtbN publishes no build, it gives the Homebrew command instead and
 * downloads nothing.
 */
public final class MemoryFfmpegScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int MAX_WIDTH = 340;
    private static final int LINE = 11;
    private static final int ROW = 13;
    private static final int LABEL_W = 56;
    private static final int GAP = 8;
    private static final int BAR_H = 4;
    private static final String SOURCE = "BtbN FFmpeg-Builds on GitHub";
    private static final String SAVED_TO = "aurora/ffmpeg in your game folder";
    private static final String LICENCE = "FFmpeg is free software under the LGPL. Aurora downloads it at your request; it is not part of Aurora.";

    private final Screen parent;
    private final Runnable onReady;
    private final MemoryFfmpegPlan.Platform platform;
    private final MemoryFfmpegPlan.Found existingInstall;

    private int x, y, w, h;
    private List<String> intro = List.of();
    private List<String> footnote = List.of();
    private boolean lastDownloading;

    public MemoryFfmpegScreen(Screen parent, Runnable onReady) {
        super(Component.literal("FFmpeg"));
        this.parent = parent;
        this.onReady = onReady;
        this.platform = MemoryFfmpeg.platform();
        this.existingInstall = MemoryFfmpeg.find();
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override public boolean isPauseScreen() { return false; }

    /** Accepts and starts the download off the client thread (the Download button and the acceptance probe). */
    public boolean acceptDownload() {
        if (!platform.supportsDownload() || MemoryFfmpegDownload.isActive()) return false;
        boolean started = MemoryFfmpegDownload.start(minecraft, () -> {
            if (minecraft != null && NativeUi.screen(minecraft) == this) NativeUi.setScreen(minecraft, parent);
            if (onReady != null) onReady.run();
        });
        if (started) {
            lastDownloading = true;
            rebuildWidgets();
        }
        return started;
    }

    private String heading() {
        if (MemoryFfmpegDownload.isActive()) return "Downloading FFmpeg";
        return platform.supportsDownload() ? "Download FFmpeg?" : "FFmpeg needed";
    }

    private String introText() {
        if (MemoryFfmpegDownload.isActive()) {
            return "Aurora is getting FFmpeg ready for video exports. You can hide this window and keep playing; "
                    + "a message says when it is done.";
        }
        if (platform.isMacOs()) {
            return "Video exports (MP4, WebM, GIF) need FFmpeg, a free video encoder. Install it with Homebrew in Terminal, "
                    + "then export again; Aurora finds it on its own. PNG frames work without it.";
        }
        if (!platform.supportsDownload()) {
            return "Video exports (MP4, WebM, GIF) need FFmpeg, a free video encoder. Install it with your system's package "
                    + "manager, then export again; Aurora finds it on its own. PNG frames work without it.";
        }
        if (existingInstall != null && existingInstall.source() != MemoryFfmpegPlan.Source.MANAGED) {
            return "FFmpeg is already installed (" + existingInstall.source().label + "). You can also download "
                    + "Aurora's own copy, which stays in your game folder.";
        }
        return "Video exports (MP4, WebM, GIF) need FFmpeg, a free video encoder. Aurora can download it for you. "
                + "PNG frames work without it.";
    }

    @Override
    protected void init() {
        boolean downloading = MemoryFfmpegDownload.isActive();
        lastDownloading = downloading;
        int edge = UiDensity.TITLE_X;
        w = Math.min(MAX_WIDTH, width - 2 * UiDensity.WINDOW_MARGIN);
        int inner = Math.max(1, w - 2 * edge);
        intro = wrap(introText(), inner, false);
        footnote = platform.supportsDownload() ? wrap(LICENCE, inner, true) : List.of();
        int captionStep = AuroraFontRenderer.captionPitch(font);

        int body = intro.size() * LINE + GAP;
        if (platform.isMacOs()) body += 22 + GAP;
        if (platform.supportsDownload()) {
            body += downloading ? LINE + 4 + BAR_H + GAP : 3 * ROW + GAP;
            if (!downloading && lastFailure() != null) body += LINE;
            body += footnote.size() * captionStep + GAP;
        }
        h = Math.min(height - 2 * UiDensity.FRAME_GAP,
                UiDensity.HEADER + UiDensity.HEADER_BODY_GAP + body + UiDensity.HEADER_BUTTON_H + UiDensity.FRAME_EDGE);
        x = (width - w) / 2;
        y = (height - h) / 2;

        int bh = UiDensity.HEADER_BUTTON_H;
        int bottom = y + h - UiDensity.FRAME_EDGE - bh;
        int right = x + w - UiDensity.FRAME_EDGE;
        if (downloading) {
            int cancelW = font.width("Cancel Download") + 24;
            int hideW = Math.max(56, font.width("Hide") + 24);
            addRenderableWidget(ButtonWidget.semantic(right - cancelW, bottom, cancelW, bh, Component.literal("Cancel Download"),
                    "Stops the download and deletes what was downloaded so far.", () -> {
                        MemoryFfmpegDownload.cancel();
                        rebuildWidgets();
                    }));
            addRenderableWidget(ButtonWidget.semantic(right - cancelW - 6 - hideW, bottom, hideW, bh, Component.literal("Hide"),
                    "Closes this window; the download carries on and a message says when it is done.", this::onClose));
        } else if (platform.supportsDownload()) {
            int downloadW = Math.max(84, font.width("Download") + 24);
            int cancelW = Math.max(64, font.width("Not Now") + 24);
            addRenderableWidget(ButtonWidget.semantic(right - downloadW, bottom, downloadW, bh, Component.literal("Download"),
                    "Downloads FFmpeg into aurora/ffmpeg in your game folder, checks it against its published checksum, and continues the export.",
                    this::acceptDownload).glassStyle(Button.GlassStyle.STAINED).primary(true));
            addRenderableWidget(ButtonWidget.semantic(right - downloadW - 6 - cancelW, bottom, cancelW, bh, Component.literal("Not Now"),
                    "Closes without downloading anything.", this::onClose));
        } else {
            int closeW = Math.max(64, font.width("Close") + 24);
            addRenderableWidget(ButtonWidget.semantic(right - closeW, bottom, closeW, bh, Component.literal("Close"),
                    "Closes this window.", this::onClose).glassStyle(Button.GlassStyle.STAINED).primary(true));
        }
    }

    @Override
    public void tick() {
        super.tick();
        // The download starting or ending changes the text and buttons: lay the dialog out again.
        if (MemoryFfmpegDownload.isActive() != lastDownloading) rebuildWidgets();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        int edge = UiDensity.TITLE_X;
        int left = x + edge;
        int inner = Math.max(1, w - 2 * edge);
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);
        g.text(font, AuroraFontRenderer.role(heading(), AuroraFontRenderer.Role.TITLE), left,
                AuroraFontRenderer.roleTextY(font, y + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                ThemeManager.color(ThemeToken.ON_SURFACE), false);

        int primary = ThemeManager.color(ThemeToken.ON_SURFACE);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        int muted = ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED);
        int lineY = y + UiDensity.HEADER + UiDensity.HEADER_BODY_GAP;
        for (String line : intro) {
            g.text(font, line, left, lineY, secondary, false);
            lineY += LINE;
        }
        lineY += GAP;

        if (platform.isMacOs()) {
            int boxR = Math.round(AuroraTheme.RADIUS_SMALL);
            RenderUtil.drawRoundedRectAA(g, left, lineY, inner, 22, boxR, ThemeManager.color(ThemeToken.SURFACE_INSET));
            g.text(font, MemoryFfmpegPlan.MACOS_INSTALL_COMMAND, left + 8, lineY + 7, primary, false);
        }
        if (!platform.supportsDownload()) {
            super.extractRenderState(g, mx, my, delta);
            return;
        }

        MemoryFfmpegDownload.Progress dl = MemoryFfmpegDownload.progress();
        if (MemoryFfmpegDownload.isActive()) {
            String status = dl.detail() == null || dl.detail().isEmpty() ? "Starting…" : dl.detail();
            g.text(font, AuroraFontRenderer.ellipsize(font, status, inner, 1), left, lineY, primary, false);
            int barY = lineY + LINE + 4;
            int barR = Math.round(AuroraTheme.RADIUS_SMALL);
            RenderUtil.drawRoundedRectAA(g, left, barY, inner, BAR_H, barR, ThemeManager.color(ThemeToken.SURFACE_INSET));
            int pct = dl.percent();
            if (pct > 0) {
                int fill = Math.max(BAR_H, Math.min(inner, Math.round(inner * pct / 100f)));
                RenderUtil.drawRoundedRectAA(g, left, barY, fill, BAR_H, barR, ThemeManager.color(ThemeToken.ACCENT));
            }
            lineY = barY + BAR_H + GAP;
        } else {
            lineY = row(g, "Size", platform.approxSizeLabel, left, lineY, inner, muted, primary);
            lineY = row(g, "From", SOURCE, left, lineY, inner, muted, primary);
            lineY = row(g, "Saved to", SAVED_TO, left, lineY, inner, muted, primary);
            String failure = lastFailure();
            if (failure != null) {
                g.text(font, AuroraFontRenderer.ellipsize(font, failure, inner, 1), left, lineY,
                        ThemeManager.color(ThemeToken.SEMANTIC_ERROR), false);
                lineY += LINE;
            }
            lineY += GAP;
        }
        int captionStep = AuroraFontRenderer.captionPitch(font);
        int footY = AuroraFontRenderer.captionY(font, lineY, -1);
        for (String line : footnote) {
            g.text(font, AuroraFontRenderer.caption(line), left, footY, muted, false);
            footY += captionStep;
        }
        super.extractRenderState(g, mx, my, delta);
    }

    /**
     * Whole words per line, measured with the font that draws them (vanilla's
     * splitter measures its own glyphs and wraps Aurora's text early).
     */
    private List<String> wrap(String text, int width, boolean caption) {
        List<String> lines = new java.util.ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            int nextW = caption ? AuroraFontRenderer.captionWidth(font, next) : font.width(next);
            if (!line.isEmpty() && nextW > width) {
                lines.add(line.toString());
                line.setLength(0);
                line.append(word);
            } else {
                line.setLength(0);
                line.append(next);
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }

    /** Why the last download failed, shown until the next attempt; null when it did not. */
    private static String lastFailure() {
        MemoryFfmpegDownload.Progress dl = MemoryFfmpegDownload.progress();
        return dl.phase() == MemoryFfmpegDownload.Phase.FAILED && dl.error() != null && !dl.error().isEmpty() ? dl.error() : null;
    }

    private int row(GuiGraphicsExtractor g, String label, String value, int left, int top, int inner, int labelColor, int valueColor) {
        g.text(font, label, left, top, labelColor, false);
        g.text(font, AuroraFontRenderer.ellipsize(font, value, Math.max(1, inner - LABEL_W), 1), left + LABEL_W, top, valueColor, false);
        return top + ROW;
    }

    @Override
    public void onClose() {
        NativeUi.setScreen(minecraft, parent);
    }
}
