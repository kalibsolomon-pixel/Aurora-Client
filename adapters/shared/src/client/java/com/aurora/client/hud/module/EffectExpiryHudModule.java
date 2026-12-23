package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.AlertHudState;
import com.aurora.client.AuroraClient;
import com.aurora.client.alerts.EffectAlertLayout;
import com.aurora.client.hud.HudAnchor;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import com.aurora.client.adapter.NativePipelines;

import java.util.List;

/**
 * The effect-expiry alert as a movable, resizable HUD module (replaces the
 * shared popup card for that source). One row per latched expiring effect,
 * fed each tick by {@code StatusAlertFeature} through
 * {@link AlertHudState}: the vanilla status-effect sprite, the localized
 * name and a live seconds-left readout. A row stays up while its effect
 * remains at or below the threshold and goes when the effect is
 * re-applied, milked or expires; the panel fades out once the list
 * empties. Standard module rules apply: background mode/color, text
 * color, theme corners, layout, scale, profile snapshot, per-prefix
 * reset.
 */
public class EffectExpiryHudModule extends HudModule {
    public static final String ID = "potion_alert";

    private static final int ICON_GAP = 5;
    private static final EffectAlertLayout EMPTY = EffectAlertLayout.fit(1, 50, 120, 22);
    private EffectAlertLayout layout = EMPTY;
    private int measuredWidth, measuredHeight;
    private long measuredStyle = Long.MIN_VALUE;
    private final HudTextCache textCache = new HudTextCache(8);
    private List<AlertHudState.EffectRow> lastRows = List.of();
    private String[] labels = new String[0];

    /** Post-expiry fade, same contract as {@link PotionModule}. */
    private static final long FADE_MS = 300L;
    private long lastRowsPresentMs = 0L;
    private long cachedFadeTMs = Long.MIN_VALUE;
    private float cachedFadeT;

    public EffectExpiryHudModule() {
        super(ID);
        // Middle left: the right edge belongs to the scoreboard sidebar, vanilla or Aurora.
        this.anchor = com.aurora.client.hud.HudAnchor.MIDDLE_LEFT;
        this.offsetX = 4;
        this.offsetY = 40;
    }

    @Override
    public boolean isConfigEnabled() {
        AuroraConfig cfg = AuroraConfig.get();
        return cfg.effectExpiryHudEnabled && cfg.effectExpiryAlertEnabled;
    }

    @Override protected AuroraConfig.HudBackground backgroundMode() { return AuroraConfig.get().effectExpiryBgMode; }
    @Override protected int backgroundColor() { return AuroraConfig.get().effectExpiryBgColor; }

    // Leave room for the standard upper-corner HUDs when growing up the same edge.
    private int topInset() {
        var manager = AuroraClient.modules();
        if (manager == null) return 0;
        boolean left = anchor == HudAnchor.MIDDLE_LEFT || anchor == HudAnchor.BOTTOM_LEFT;
        if (!left && anchor != HudAnchor.MIDDLE_RIGHT && anchor != HudAnchor.BOTTOM_RIGHT) return 0;
        var above = manager.get(left ? KeystrokesModule.ID : PotionModule.ID);
        if (above == null || !above.enabled || !above.isConfigEnabled()
                || above.anchor != (left ? HudAnchor.TOP_LEFT : HudAnchor.TOP_RIGHT)) return 0;
        int width = above.getScaledWidth();
        int x = above.screenX(lastScreenW, width);
        if (left ? x + width <= offsetX : x >= lastScreenW + offsetX) return 0;
        int height = above.getScaledHeight();
        int bottom = above.screenY(lastScreenH, height) + height + 2;
        // A deliberate overlap at the anchor itself cannot be fixed by wrapping the list.
        int single = Math.round(14 * scale);
        return bottom <= screenY(lastScreenH, single) ? bottom : 0;
    }

    private void measure(List<AlertHudState.EffectRow> rows) {
        int w = (int) (EffectAlertLayout.availableWidth(anchor, lastScreenW, offsetX) / scale);
        int h = (int) (EffectAlertLayout.availableHeight(anchor, lastScreenH, offsetY, topInset()) / scale);
        long style = AuroraFontRenderer.metricsKey();
        if (lastRows == rows && measuredWidth == w && measuredHeight == h && measuredStyle == style) return;
        Font font = Minecraft.getInstance().font;
        measuredWidth = w;
        measuredHeight = h;
        measuredStyle = style;
        lastRows = rows;
        if (labels.length < rows.size()) labels = new String[rows.size()];
        int maxText = 50;
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            labels[i] = row.name() + " · " + row.secondsLeft() + "s";
            maxText = Math.max(maxText, font.width(textCache.text(i, labels[i])));
        }
        layout = EffectAlertLayout.fit(rows.size(), maxText, w, h);
        int budget = layout.cellWidth() - layout.icon() - ICON_GAP;
        int named = layout.visible();
        if (named < rows.size()) {
            named--;
            labels[named] = "+" + (rows.size() - named);
        }
        if (maxText <= budget) return;
        for (int i = 0; i < named; i++) {
            if (font.width(textCache.text(i, labels[i])) <= budget) continue;
            var row = rows.get(i);
            String seconds = row.secondsLeft() + "s";
            String suffix = " · " + seconds;
            int room = budget - font.width(textCache.text(i, suffix));
            String name = room <= 0 ? "" : AuroraFontRenderer.ellipsize(font, row.name(), room, 0);
            labels[i] = name.isEmpty() ? seconds : name + suffix;
        }
    }

    private float rowsFadeT() {
        var rows = AlertHudState.effects();
        long now = System.currentTimeMillis();
        if (now == cachedFadeTMs && lastRows == rows) return cachedFadeT;
        cachedFadeTMs = now;
        if (!rows.isEmpty()) {
            measure(rows);
            lastRowsPresentMs = now;
            return cachedFadeT = 1f;
        }
        lastRows = rows;
        long dt = now - lastRowsPresentMs;
        if (dt >= FADE_MS) layout = EMPTY;
        return cachedFadeT = dt >= FADE_MS ? 0f : 1f - dt / (float) FADE_MS;
    }

    @Override public boolean showsNothing() { return rowsFadeT() <= 0f; }
    @Override protected float backgroundAlpha() { return rowsFadeT(); }
    @Override public int getWidth() { rowsFadeT(); return layout.width(); }
    @Override public int getHeight() { rowsFadeT(); return layout.height(); }

    @Override
    protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
        var rows = lastRows;
        if (rows.isEmpty()) return;
        if (client.player == null || client.font == null) return;
        Font tr = client.font;
        AuroraConfig cfg = AuroraConfig.get();
        int color = com.aurora.client.theme.HudText.color(cfg.effectExpiryTextColor, cfg.hudColor);

        for (int i = 0; i < layout.visible(); i++) {
            int left = x + (i / layout.rows()) * (layout.cellWidth() + EffectAlertLayout.GAP);
            int top = y + (i % layout.rows()) * layout.rowHeight();
            int ty = top + (layout.rowHeight() - tr.lineHeight) / 2;
            boolean summary = i == layout.visible() - 1 && layout.visible() < rows.size();
            var row = rows.get(i);
            if (!summary && row.sprite() != null) {
                ctx.blitSprite(NativePipelines.GUI_TEXTURED, row.sprite(),
                        left, top + 2, layout.icon(), layout.icon());
            }
            com.aurora.client.hud.HudTextPainter.draw(ctx, tr, textCache.text(i, labels[i]),
                    summary ? left : left + layout.icon() + ICON_GAP, ty, color);
        }
    }

    @Override public String featureRegistryId() { return "alerts"; }
}
