package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.TotemPopFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Multi-line totem-pop readout. Top line is always the local player's
 * count. When {@link AuroraConfig#totemShowOthers} is on, up to
 * {@link AuroraConfig#totemTopOthers} additional lines list the highest
 * pop counts among nearby players, sorted descending.
 */
public class TotemPopModule extends HudModule {
    public static final String ID = "totem_pop";

    private static final long REFRESH_MS = 150L;
    private static final List<String> DEFAULT_LINES = List.of("Pops: 0");
    private static final Comparator<Map.Entry<UUID, Integer>> BY_POPS_DESC =
            (a, b) -> Integer.compare(b.getValue(), a.getValue());

    private long nextRefreshMs = Long.MIN_VALUE;
    private final ArrayList<String> linesBuf = new ArrayList<>(6);
    private final ArrayList<Map.Entry<UUID, Integer>> sortedScratch = new ArrayList<>(8);
    private final StringBuilder sb = new StringBuilder(32);
    private int lastSelfPops = Integer.MIN_VALUE;
    private String cachedSelfLine;
    private boolean lastOthersEmpty;
    private boolean lastShowOthers;
    private int linesVersion;

    private int cachedWidthVersion = -1;
    private Font cachedWidthFont;
    private long cachedWidthStyleKey = Long.MIN_VALUE;
    private int cachedWidthValue = 60;

    public TotemPopModule() {
        super(ID);
        this.anchor = com.aurora.client.hud.HudAnchor.TOP_LEFT;
        this.offsetX = 4;
        this.offsetY = 112;
    }

    @Override public boolean isConfigEnabled() { return AuroraConfig.get().totemPopEnabled; }
    @Override protected AuroraConfig.HudBackground backgroundMode() { return AuroraConfig.get().totemPopBgMode; }
    @Override protected int backgroundColor() { return AuroraConfig.get().totemPopBgColor; }

    private List<String> currentLines() {
        long now = System.currentTimeMillis();
        if (now < nextRefreshMs) return linesBuf.isEmpty() ? DEFAULT_LINES : linesBuf;
        nextRefreshMs = now + REFRESH_MS;

        AuroraConfig cfg = AuroraConfig.get();
        TotemPopFeature feat = TotemPopFeature.get();
        if (feat == null) {
            if (!linesBuf.isEmpty()) {
                linesBuf.clear();
                linesVersion++;
            }
            return DEFAULT_LINES;
        }

        int selfPops = feat.selfPops();
        boolean showOthers = cfg.totemShowOthers;
        Map<UUID, Integer> others = showOthers ? feat.otherPops() : null;
        boolean othersEmpty = !showOthers || others.isEmpty();

        // Steady-state fast path: unchanged self count and no other players -> 0 allocations.
        if (cachedSelfLine != null && selfPops == lastSelfPops && othersEmpty && lastOthersEmpty
                && showOthers == lastShowOthers && linesBuf.size() == 1) {
            return linesBuf;
        }

        if (cachedSelfLine == null || selfPops != lastSelfPops) {
            lastSelfPops = selfPops;
            sb.setLength(0);
            sb.append("Pops: ").append(selfPops);
            cachedSelfLine = sb.toString();
        }

        linesBuf.clear();
        linesBuf.add(cachedSelfLine);
        lastOthersEmpty = othersEmpty;
        lastShowOthers = showOthers;

        if (!othersEmpty) {
            sortedScratch.clear();
            sortedScratch.addAll(others.entrySet());
            sortedScratch.sort(BY_POPS_DESC);
            int limit = Math.min(cfg.totemTopOthers, sortedScratch.size());
            for (int i = 0; i < limit; i++) {
                Map.Entry<UUID, Integer> e = sortedScratch.get(i);
                sb.setLength(0);
                sb.append(feat.nameOf(e.getKey())).append(": ").append(e.getValue().intValue());
                linesBuf.add(sb.toString());
            }
            sortedScratch.clear();
        }
        linesVersion++;
        return linesBuf;
    }

    @Override
    public int getWidth() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 60;
        Font tr = client.font;
        List<String> lines = currentLines();
        long sk = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (linesVersion == cachedWidthVersion && tr == cachedWidthFont && sk == cachedWidthStyleKey) {
            return cachedWidthValue;
        }
        int max = 0;
        for (int i = 0; i < lines.size(); i++) {
            int w = tr.width(lines.get(i));
            if (w > max) max = w;
        }
        cachedWidthVersion = linesVersion;
        cachedWidthFont = tr;
        cachedWidthStyleKey = sk;
        cachedWidthValue = Math.max(max, 40);
        return cachedWidthValue;
    }

    @Override
    public int getHeight() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 10;
        int n = currentLines().size();
        return Math.max(1, n) * (client.font.lineHeight + 1);
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
        if (!AuroraConfig.get().totemPopEnabled) return;
        Font tr = client.font;
        if (tr == null) return;
        int color = com.aurora.client.theme.HudText.color(AuroraConfig.get().totemPopTextColor, AuroraConfig.get().hudColor);
        int lh = tr.lineHeight + 1;
        List<String> lines = currentLines();
        for (int i = 0; i < lines.size(); i++) {
            com.aurora.client.hud.HudTextPainter.draw(ctx,tr, lines.get(i), x, y + i * lh, color);
        }
    }

    @Override public String featureRegistryId() { return "totem_pop"; }
}
