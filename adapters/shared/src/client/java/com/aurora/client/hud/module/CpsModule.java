package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.ClickTrackerFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * "L: 5 CPS   R: 2 CPS" single-line display.
 *
 * <p>Polled at most every 100 ms and only rebuilt when left or right CPS
 * actually changes, so steady-state ticks and frames allocate nothing.
 */
public class CpsModule extends HudModule {
    public static final String ID = "cps";

    private static final long REFRESH_MS = 100L;
    private long nextRefreshMs = Long.MIN_VALUE;
    private int lastLeft = Integer.MIN_VALUE;
    private int lastRight = Integer.MIN_VALUE;
    private String cachedText = "L: 0 CPS   R: 0 CPS";
    private final StringBuilder sb = new StringBuilder(24);
    private String widthText;
    private Font widthFont;
    private long widthStyleKey = Long.MIN_VALUE;
    private int cachedWidth = 120;

    public CpsModule() {
        super(ID);
        this.anchor = com.aurora.client.hud.HudAnchor.TOP_LEFT;
        this.offsetX = 4;
        this.offsetY = 60;
    }

    private String currentText() {
        long now = System.currentTimeMillis();
        if (now >= nextRefreshMs) {
            nextRefreshMs = now + REFRESH_MS;
            int left = ClickTrackerFeature.LEFT.get();
            int right = ClickTrackerFeature.RIGHT.get();
            if (left != lastLeft || right != lastRight) {
                lastLeft = left;
                lastRight = right;
                sb.setLength(0);
                sb.append("L: ").append(left).append(" CPS   R: ").append(right).append(" CPS");
                cachedText = sb.toString();
            }
        }
        return cachedText;
    }

    @Override protected AuroraConfig.HudBackground backgroundMode() { return AuroraConfig.get().cpsBgMode; }
    @Override protected int backgroundColor() { return AuroraConfig.get().cpsBgColor; }

    @Override
    public int getWidth() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 120;
        Font tr = client.font;
        String text = currentText();
        long sk = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (text == widthText && tr == widthFont && sk == widthStyleKey) return cachedWidth;
        widthText = text;
        widthFont = tr;
        widthStyleKey = sk;
        return cachedWidth = tr.width(text);
    }
    @Override
    public boolean isConfigEnabled() {
        return AuroraConfig.get().cpsEnabled;
    }
    @Override
    public int getHeight() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 10;
        return client.font.lineHeight;
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
        if (!AuroraConfig.get().cpsEnabled) return;
        Font tr = client.font;
        if (tr == null) return;
        com.aurora.client.hud.HudTextPainter.draw(ctx,tr, currentText(), x, y,
                com.aurora.client.theme.HudText.color(AuroraConfig.get().cpsTextColor, AuroraConfig.get().hudColor));
    }
}
