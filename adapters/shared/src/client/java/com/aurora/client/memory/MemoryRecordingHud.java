package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.diagnostics.Timed;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/** The recording indicator distinguishes preparation, playable footage and a paused recording. */
public final class MemoryRecordingHud {
    private static final int PAD = 4;
    private static final int DOT = 6;

    private static boolean lastPaused, lastPreparing, lastWaiting;
    private static int lastPercent = -1;
    private static long lastSecond = -1;
    private static String label = "", value = "";
    private static net.minecraft.client.gui.Font measuredFont;
    private static int measuredStyleKey = Integer.MIN_VALUE;
    private static String measuredLabel, measuredValue;
    private static boolean measuredPreparing;
    private static int cachedLabelW, cachedValueW, cachedSlotW;

    private MemoryRecordingHud() {}

    public static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "memory_recording"),
                Timed.hud((g, tickCounter) -> {
                    if (!MemoryRecording.active() || !AuroraConfig.get().memoryRecordingIndicator) return;
                    Minecraft mc = Minecraft.getInstance();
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
                    AuroraFontRenderer.setDrawingHud(true);
                    try {
                        int sk = AuroraFontRenderer.styleKey();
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
                        int w = PAD * 4 + DOT + cachedLabelW + slot;
                        int h = 9 + 2 * PAD + (preparing ? 5 : 0);
                        int x = mc.getWindow().getGuiScaledWidth() - w - PAD;
                        int y = PAD;
                        int left = x + PAD, top = y + PAD, right = x + w - PAD;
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
                        g.text(mc.font, label, left + DOT + PAD, top + 1, text, false);
                        g.text(mc.font, value, right - valueWidth, top + 1, preparing ? highlight : text, false);
                    } finally {
                        AuroraFontRenderer.setDrawingHud(false);
                    }
                }));
    }
}
