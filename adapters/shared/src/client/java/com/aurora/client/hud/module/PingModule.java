package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;

/**
 * Single-line "Ping: 42 ms" HUD module showing the local player's latency
 * to the current server. Latency comes from the server-supplied playerlist
 * entry; in singleplayer or when the value isn't available it shows "—".
 *
 * <p>Latency only updates every server tick; querying every frame is
 * wasteful, so we cache in primitive fields for 200ms with zero boxing.
 */
public class PingModule extends HudModule {
    public static final String ID = "ping";

    private static final long REFRESH_MS = 200L;
    private long nextRefreshMs = Long.MIN_VALUE;
    private int cachedMs = -1;

    public PingModule() {
        super(ID);
        this.anchor = com.aurora.client.hud.HudAnchor.TOP_LEFT;
        this.offsetX = 4;
        this.offsetY = 80;
    }

    private int latencyMs() {
        long now = System.currentTimeMillis();
        if (now >= nextRefreshMs) {
            nextRefreshMs = now + REFRESH_MS;
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.player == null || mc.getConnection() == null) {
                cachedMs = -1;
            } else {
                PlayerInfo entry = mc.getConnection().getPlayerInfo(mc.player.getUUID());
                cachedMs = entry == null ? -1 : entry.getLatency();
            }
        }
        return cachedMs;
    }

    /** The last label and the latency it shows: width and draw both ask every frame. */
    private int textMs = Integer.MIN_VALUE;
    private String text;
    private final StringBuilder sb = new StringBuilder(16);
    private String widthText;
    private Font widthFont;
    private long widthStyleKey = Long.MIN_VALUE;
    private int cachedWidth = 60;

    private String buildText() {
        int ms = latencyMs();
        if (ms != textMs || text == null) {
            textMs = ms;
            if (ms < 0) {
                text = "Ping: —";
            } else {
                sb.setLength(0);
                sb.append("Ping: ").append(ms).append(" ms");
                text = sb.toString();
            }
        }
        return text;
    }

    @Override public boolean isConfigEnabled() { return AuroraConfig.get().pingHudEnabled; }

    @Override
    public int getWidth() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 60;
        Font tr = client.font;
        String t = buildText();
        long sk = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (t == widthText && tr == widthFont && sk == widthStyleKey) return cachedWidth;
        widthText = t;
        widthFont = tr;
        widthStyleKey = sk;
        return cachedWidth = tr.width(t);
    }

    @Override
    public int getHeight() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 10;
        return client.font.lineHeight;
    }

    @Override protected AuroraConfig.HudBackground backgroundMode() { return AuroraConfig.get().pingHudBgMode; }
    @Override protected int backgroundColor() { return AuroraConfig.get().pingHudBgColor; }

    @Override
    protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
        if (!AuroraConfig.get().pingHudEnabled) return;
        Font tr = client.font;
        if (tr == null) return;
        int ms = latencyMs();
        int color = ms < 0
                ? com.aurora.client.theme.HudText.color(AuroraConfig.get().hudColor)
                : pingColor(ms);
        if (AuroraConfig.get().pingHudTextColor != null) color = AuroraConfig.get().pingHudTextColor;
        com.aurora.client.hud.HudTextPainter.draw(ctx,tr, buildText(), x, y, color);
    }

    /**
     * Same color algorithm as the tab-list ping — green→yellow→red. Values
     * live in {@link com.aurora.client.theme.HudStatus} (the HUD layer's
     * shared status palette); kept as a static here because the nametag and
     * tab-list mixins call it too.
     */
    public static int pingColor(int ms) {
        return com.aurora.client.theme.HudStatus.latencyColor(ms);
    }
    @Override public String featureRegistryId() { return "ping"; }
}
