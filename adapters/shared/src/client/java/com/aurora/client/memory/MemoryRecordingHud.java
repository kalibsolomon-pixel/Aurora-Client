package com.aurora.client.memory;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;

/**
 * The recording indicator distinguishes preparation, playable footage and a
 * paused recording. While the microphone is open it shows that too, also when
 * only the clip buffer runs, so an open microphone is never a surprise.
 */
public final class MemoryRecordingHud {
    private static final int PAD = 4;
    private static final int DOT = 6;
    private static final int MIC = 9;

    private static boolean lastPaused, lastPreparing, lastWaiting;
    private static int lastPercent = -1;
    private static long lastSecond = -1;
    private static String label = "", value = "";
    private static net.minecraft.client.gui.Font measuredFont;
    private static long measuredStyleKey = Long.MIN_VALUE;
    private static String measuredLabel, measuredValue;
    private static boolean measuredPreparing;
    private static int cachedLabelW, cachedValueW, cachedSlotW;

    private MemoryRecordingHud() {}

    public static void renderHud(net.minecraft.client.gui.GuiGraphicsExtractor g) {
        boolean showRecording = AuroraConfig.get().memoryRecordingIndicator && MemoryRecording.active();
        boolean microphone = MemoryMicrophone.open() || MemoryMicrophone.problem() != null;
        if (AuroraConfig.get().memoryRecordingIndicator && MemoryObs.online()) {
            var video = MemoryObs.connection.client().recording();
            if (video.active()) video(g, video, showRecording || microphone);
        }
        if (!showRecording && !microphone) return;
        Minecraft mc = Minecraft.getInstance();
        if (!showRecording) {
            int size = MIC + 2 * PAD, x = mc.getWindow().getGuiScaledWidth() - size - PAD;
            RenderUtil.drawRoundedRectAA(g, x, PAD, size, size, AuroraTheme.RADIUS_SMALL, 0xB0000000);
            microphone(g, mc, x + size / 2f, PAD + size / 2f);
            return;
        }
        boolean paused = MemoryRecording.paused();
        boolean preparing = MemoryRecording.preparing();
        long elapsedMs = MemoryRecording.elapsedMs();
        long sec = elapsedMs / 1000;
        int percent = preparing ? MemoryCapture.preparationPercent() : -1;
        boolean waiting = preparing && MemoryCapture.waitingForFrame();
        if (sec != lastSecond || paused != lastPaused || preparing != lastPreparing
                || percent != lastPercent || waiting != lastWaiting) {
            lastWaiting = waiting;
            lastPercent = percent;
            lastPreparing = preparing;
            lastSecond = sec;
            lastPaused = paused;
            label = preparing ? (waiting ? "Finishing previous frame" : "Preparing")
                    : paused ? "Paused" : "REC";
            value = preparing ? percent + "%" : MemoryNotices.elapsed(elapsedMs);
        }
        boolean wasDrawingHud = AuroraFontRenderer.isDrawingHud();
        AuroraFontRenderer.setDrawingHud(true);
        try {
            long sk = AuroraFontRenderer.metricsKey();
            if (mc.font != measuredFont || sk != measuredStyleKey
                    || label != measuredLabel || value != measuredValue || preparing != measuredPreparing) {
                measuredFont = mc.font;
                measuredStyleKey = sk;
                measuredLabel = label;
                measuredValue = value;
                measuredPreparing = preparing;
                cachedLabelW = mc.font.width(label);
                cachedValueW = mc.font.width(value);
                cachedSlotW = Math.max(cachedValueW, mc.font.width(preparing ? "99%" : "0:00"));
            }
            int valueWidth = cachedValueW;
            int slot = cachedSlotW;
            int w = PAD * 4 + DOT + cachedLabelW + slot + (microphone ? MIC + PAD : 0);
            int h = 9 + 2 * PAD + (preparing ? 5 : 0);
            int x = mc.getWindow().getGuiScaledWidth() - w - PAD;
            int y = PAD;
            int left = x + PAD, top = y + PAD, right = x + w - PAD - (microphone ? MIC + PAD : 0);
            RenderUtil.drawRoundedRectAA(g, x, y, w, h, AuroraTheme.RADIUS_SMALL, 0xB0000000);
            int text = ThemeManager.color(ThemeToken.ON_SURFACE);
            int highlight = preparing ? ThemeManager.color(ThemeToken.SEMANTIC_WARNING)
                    : paused ? ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY)
                    : ThemeManager.color(ThemeToken.SEMANTIC_ERROR);
            if (preparing) {
                int track = top + 12;
                int fill = Math.round((right - left) * percent / 100f);
                RenderUtil.fillLogical(g, left, track, right, track + 2, ThemeManager.withAlpha(text, 0x44));
                if (fill > 0) RenderUtil.fillLogical(g, left, track, left + fill, track + 2, highlight);
            }
            if (paused) {
                RenderUtil.fillLogical(g, left, top + 1, left + 2, top + 8, highlight);
                RenderUtil.fillLogical(g, left + 4, top + 1, left + 6, top + 8, highlight);
            } else {
                boolean dim = !preparing && !AuroraConfig.get().reducedMotion
                        && (System.currentTimeMillis() / 500) % 2 != 0;
                RenderUtil.drawRoundedRectAA(g, left, top + 1.5f, DOT, DOT, DOT / 2f,
                        dim ? ThemeManager.withAlpha(highlight, 0x88) : highlight);
            }
            if (microphone) microphone(g, mc, right + PAD + MIC / 2f, top + MIC / 2f);
            g.text(mc.font, label, left + DOT + PAD, top + 1, text, false);
            g.text(mc.font, value, right - valueWidth, top + 1, preparing ? highlight : text, false);
        } finally {
            AuroraFontRenderer.setDrawingHud(wasDrawingHud);
        }
    }

    private static String videoLabel;
    private static long videoSecond = -1;
    private static boolean videoPaused, videoStopping;
    private static long videoStyle;
    private static int videoWidth;

    private static void video(net.minecraft.client.gui.GuiGraphicsExtractor g, ObsClient.Recording video, boolean stacked) {
        long second = video.elapsedMs() / 1000;
        var mc = Minecraft.getInstance();
        long style = AuroraFontRenderer.metricsKey();
        if (second != videoSecond || videoPaused != video.paused()
                || videoStopping != MemoryObs.connection.client().stopping() || videoStyle != style) {
            videoStyle = style;
            videoStopping = MemoryObs.connection.client().stopping();
            videoSecond = second;
            videoPaused = video.paused();
            videoLabel = videoStopping ? "OBS saving..." : (videoPaused ? "OBS paused " : "OBS REC ")
                    + MemoryNotices.elapsed(second * 1000);
            videoWidth = mc.font.width(videoLabel) + PAD * 2;
        }
        int w = videoWidth;
        int x = mc.getWindow().getGuiScaledWidth() - w - PAD;
        int y = stacked ? 30 : PAD;
        RenderUtil.drawRoundedRectAA(g, x, y, w, 9 + 2 * PAD, AuroraTheme.RADIUS_SMALL, 0xB0000000);
        g.text(mc.font, videoLabel, x + PAD, y + PAD, ThemeManager.color(ThemeToken.ON_SURFACE), false);
    }

    /** Bright while speech is loud enough to be recorded, struck through when the microphone can't be opened. */
    private static void microphone(net.minecraft.client.gui.GuiGraphicsExtractor g, Minecraft mc, float x, float y) {
        boolean failed = MemoryMicrophone.problem() != null;
        com.aurora.client.ui.util.MaterialIconRenderer.drawIcon(g, mc.font,
                com.aurora.client.screen.IconCatalog.glyph(failed ? "mic_off" : "mic"), x, y, MIC,
                ThemeManager.color(failed ? ThemeToken.SEMANTIC_WARNING : MemoryMicrophone.heard() ? ThemeToken.ON_SURFACE
                        : ThemeToken.ON_BACKGROUND_SECONDARY));
    }
}
