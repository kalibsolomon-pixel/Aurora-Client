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

/** The recording indicator in the top-right corner: a red dot and the recorded time, or Paused. */
public final class MemoryRecordingHud {
    private static final int PAD = 4;
    private static final int DOT = 5;

    private static boolean lastPaused, lastPreparing, lastWaiting;
    private static int lastPercent = -1;
    private static long lastSecond = -1;
    private static String cachedText = "";

    private MemoryRecordingHud() {}

    public static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "memory_recording"),
                Timed.hud((g, tickCounter) -> {
                    if (!MemoryRecording.active() || !AuroraConfig.get().memoryRecordingIndicator) return;
                    Minecraft mc = Minecraft.getInstance();
                    boolean paused = MemoryRecording.paused();
                    boolean preparing = MemoryRecording.preparing();
                    long elapsedMs = MemoryRecording.elapsedMs();
                    long sec = Math.max(0L, (elapsedMs + 500L) / 1000L);
                    int percent = preparing ? MemoryCapture.preparationPercent() : -1;
                    boolean waiting = preparing && MemoryCapture.waitingForFrame();
                    if (sec != lastSecond || paused != lastPaused || preparing != lastPreparing
                            || percent != lastPercent || waiting != lastWaiting) {
                        lastWaiting = waiting;
                        lastPercent = percent;
                        lastPreparing = preparing;
                        lastSecond = sec;
                        lastPaused = paused;
                        cachedText = preparing ? (waiting ? "Finishing previous frame " : "Preparing ") + percent + "%"
                                : (paused ? "Paused " : "Rec ") + MemoryNotices.duration(elapsedMs);
                    }
                    String text = cachedText;
                    AuroraFontRenderer.setDrawingHud(true);
                    try {
                        int w = PAD + DOT + PAD + mc.font.width(text) + PAD;
                        int h = 9 + 2 * PAD;
                        int x = mc.getWindow().getGuiScaledWidth() - w - PAD;
                        int y = PAD;
                        RenderUtil.drawRoundedRectAA(g, x, y, w, h, AuroraTheme.RADIUS_SMALL, 0x90000000);
                        // The dot blinks once a second while recording and stays dim while paused.
                        boolean lit = !paused && !AuroraConfig.get().reducedMotion && (System.currentTimeMillis() / 500) % 2 == 0;
                        int dot = preparing ? ThemeManager.color(ThemeToken.SEMANTIC_WARNING)
                                : paused ? ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED)
                                : lit || AuroraConfig.get().reducedMotion ? ThemeManager.color(ThemeToken.SEMANTIC_ERROR)
                                : ThemeManager.withAlpha(ThemeManager.color(ThemeToken.SEMANTIC_ERROR), 0x66);
                        RenderUtil.drawRoundedRectAA(g, x + PAD, y + (h - DOT) / 2f, DOT, DOT, AuroraTheme.RADIUS, dot);
                        g.text(mc.font, text, x + PAD + DOT + PAD, y + PAD + 1, ThemeManager.color(ThemeToken.ON_SURFACE), false);
                    } finally {
                        AuroraFontRenderer.setDrawingHud(false);
                    }
                }));
    }
}
