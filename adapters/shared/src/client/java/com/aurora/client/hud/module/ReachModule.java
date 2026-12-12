package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.ReachTrackerFeature;
import com.aurora.client.hud.ReachReading;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Reach Display fades the distance and its optional background together. */
public class ReachModule extends HudModule {
    public static final String ID = "reach";
    private ReachReading formatted;
    private String label = "Reach: 0.00b";
    private float opacity;

    public ReachModule() {
        super(ID);
        this.anchor = com.aurora.client.hud.HudAnchor.TOP_LEFT;
        this.offsetX = 4;
        this.offsetY = 96; // its own row below Ping (both used to share y=80)
    }

    private String label() {
        var reading = ReachTrackerFeature.reading();
        if (reading != null && reading != formatted) {
            formatted = reading;
            label = String.format("Reach: %.2fb", reading.distance());
        }
        return label;
    }

    @Override public boolean showsNothing() { return ReachTrackerFeature.reading() == null; }

    @Override public void render(GuiGraphicsExtractor ctx, Minecraft client, int screenW, int screenH) {
        var reading = ReachTrackerFeature.reading();
        if (reading == null) return;
        opacity = reading.opacity(System.nanoTime());
        if (opacity > 0f) super.render(ctx, client, screenW, screenH);
    }

    @Override protected float backgroundAlpha() { return opacity; }
    @Override protected AuroraConfig.HudBackground backgroundMode() { return AuroraConfig.get().reachBgMode; }
    @Override protected int backgroundColor() { return AuroraConfig.get().reachBgColor; }

    @Override
    public int getWidth() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 80;
        return client.font.width(label());
    }

    @Override
    public int getHeight() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 10;
        return client.font.lineHeight;
    }

    @Override
    public boolean isConfigEnabled() {
        return AuroraConfig.get().reachEnabled;
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
        Font font = client.font;
        if (font == null) return;
        AuroraConfig cfg = AuroraConfig.get();
        int base = com.aurora.client.theme.HudText.color(cfg.reachDisplayTextColor, cfg.hudColor);
        int alpha = Math.round((base >>> 24) * opacity);
        if (alpha < 4) return;
        int color = (alpha << 24) | (base & 0x00FFFFFF);
        com.aurora.client.hud.HudTextPainter.draw(ctx, font, label(), x, y, color);
    }

    @Override public String featureRegistryId() { return "reach_display"; }
}
