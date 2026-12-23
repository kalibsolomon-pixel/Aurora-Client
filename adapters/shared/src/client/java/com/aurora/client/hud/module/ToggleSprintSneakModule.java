package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.ToggleSprintFeature;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * HUD module for the Toggle Sprint/Sneak feature.
 *
 * <p>Rendering depends on {@link AuroraConfig.ToggleSprintDisplayMode}:
 * <ul>
 *   <li>{@code BOTH} — two rows, {@code "Sprint: ON/OFF"} and
 *       {@code "Sneak: ON/OFF"}.</li>
 *   <li>{@code BRACKETED_TEXT} — a single compact line listing only the
 *       currently active toggles inside brackets, e.g.
 *       {@code "[Sprint]"} / {@code "[Sneak]"} / {@code "[Sprint] [Sneak]"}.
 *       Renders nothing while neither toggle is active.</li>
 *   <li>{@code INDIVIDUAL} — this module is dormant; two separate
 *       {@link ToggleIndividualModule}s take over.</li>
 * </ul>
 */
public class ToggleSprintSneakModule extends HudModule {
    public static final String ID = "toggle_sprint_sneak";

    // State colors come from the HUD layer's shared status palette
    // (com.aurora.client.theme.HudStatus); label text stays plain white.
    private static final int COLOR_ON    = com.aurora.client.theme.HudStatus.ON;
    private static final int COLOR_OFF   = com.aurora.client.theme.HudStatus.OFF;
    private static int textColor(int fallback) {
        Integer override = AuroraConfig.get().toggleSprintSneakTextColor;
        return override == null ? fallback : override;
    }

    // Pre-built strings and Component instances — these never change at runtime.
    private static final String LABEL_SPRINT = "Sprint: ";
    private static final String LABEL_SNEAK  = "Sneak: ";
    private static final Component TEXT_SPRINT_LABEL = Component.literal(LABEL_SPRINT);
    private static final Component TEXT_SNEAK_LABEL  = Component.literal(LABEL_SNEAK);
    private static final Component TEXT_ON  = Component.literal("ON");
    private static final Component TEXT_OFF = Component.literal("OFF");

    // Bracketed-text fragments.
    private static final String BRACKET_SPRINT = "[Sprint]";
    private static final String BRACKET_SNEAK  = "[Sneak]";
    private static final String SEPARATOR      = " ";

    // Font-measured label widths keyed by (Font, AuroraFontRenderer.metricsKey()).
    private Font measuredFont;
    private long measuredStyleKey = Long.MIN_VALUE;
    private int sprintLabelW;
    private int sneakLabelW;
    private int onW;
    private int offW;
    private int bracketSprintW;
    private int bracketSneakW;
    private int sepW;

    // Exact state-keyed width cache: updates on the exact frame sprint/sneak/mode/font changes.
    private AuroraConfig.ToggleSprintDisplayMode cachedWidthMode;
    private boolean cachedWidthSprint;
    private boolean cachedWidthSneak;
    private long cachedWidthStyleKey = Long.MIN_VALUE;
    private Font cachedWidthFont;
    private int cachedWidthValue = 80;

    public ToggleSprintSneakModule() {
        super(ID);
        // Default home: the bottom-right corner, which no other module claims.
        // At TOP_LEFT (4,4) it rendered on top of the Info readout.
        this.anchor = com.aurora.client.hud.HudAnchor.BOTTOM_RIGHT;
        this.offsetX = -4;
        this.offsetY = -4;
    }

    @Override protected AuroraConfig.HudBackground backgroundMode() { return AuroraConfig.get().sprintHudBgMode; }
    @Override protected int backgroundColor() { return AuroraConfig.get().sprintHudBgColor; }

    /**
     * In BRACKETED_TEXT mode, hide the background panel when neither
     * toggle is active — otherwise a tiny empty rectangle would linger
     * on screen. Both/Individual modes always keep their background.
     */
    @Override
    public boolean showsNothing() {
        AuroraConfig cfg = AuroraConfig.get();
        if (cfg.toggleSprintSneakDisplayMode != AuroraConfig.ToggleSprintDisplayMode.BRACKETED_TEXT) {
            return false;
        }
        return !ToggleSprintFeature.isSprintToggled() && !ToggleSprintFeature.isSneakToggled();
    }

    @Override
    protected float backgroundAlpha() {
        return showsNothing() ? 0.0f : 1.0f;
    }

    private void ensureLabelWidths(Font tr) {
        long sk = AuroraFontRenderer.metricsKey();
        if (tr == measuredFont && sk == measuredStyleKey) return;
        measuredFont = tr;
        measuredStyleKey = sk;
        sprintLabelW = tr.width(LABEL_SPRINT);
        sneakLabelW = tr.width(LABEL_SNEAK);
        onW = tr.width("ON");
        offW = tr.width("OFF");
        bracketSprintW = tr.width(BRACKET_SPRINT);
        bracketSneakW = tr.width(BRACKET_SNEAK);
        sepW = tr.width(SEPARATOR);
    }

    @Override
    public int getWidth() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 80;
        Font tr = client.font;
        long sk = AuroraFontRenderer.metricsKey();
        AuroraConfig.ToggleSprintDisplayMode mode = AuroraConfig.get().toggleSprintSneakDisplayMode;
        boolean sprint = ToggleSprintFeature.isSprintToggled();
        boolean sneak = ToggleSprintFeature.isSneakToggled();
        if (tr == cachedWidthFont && sk == cachedWidthStyleKey && mode == cachedWidthMode
                && sprint == cachedWidthSprint && sneak == cachedWidthSneak) {
            return cachedWidthValue;
        }
        ensureLabelWidths(tr);
        int w;
        if (mode == AuroraConfig.ToggleSprintDisplayMode.BRACKETED_TEXT) {
            int bw = 0;
            if (sprint) bw += bracketSprintW;
            if (sprint && sneak) bw += sepW;
            if (sneak) bw += bracketSneakW;
            w = bw + 4;
        } else {
            int sprintW = sprintLabelW + (sprint ? onW : offW);
            int sneakW = sneakLabelW + (sneak ? onW : offW);
            w = Math.max(sprintW, sneakW) + 4;
        }
        cachedWidthFont = tr;
        cachedWidthStyleKey = sk;
        cachedWidthMode = mode;
        cachedWidthSprint = sprint;
        cachedWidthSneak = sneak;
        cachedWidthValue = w;
        return w;
    }
    @Override
    public int getHeight() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 22;
        AuroraConfig.ToggleSprintDisplayMode mode = AuroraConfig.get().toggleSprintSneakDisplayMode;
        if (mode == AuroraConfig.ToggleSprintDisplayMode.BRACKETED_TEXT) {
            return client.font.lineHeight + 2;
        }
        return client.font.lineHeight * 2 + 4;
    }

    @Override
    public boolean isConfigEnabled() {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.toggleSprintSneakEnabled) return false;
        if (!cfg.toggleSprintSneakHudEnabled) return false;
        // In INDIVIDUAL mode the combined module hides so the two
        // individual modules take over.
        return cfg.toggleSprintSneakDisplayMode != AuroraConfig.ToggleSprintDisplayMode.INDIVIDUAL;
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.toggleSprintSneakEnabled) return;
        if (!cfg.toggleSprintSneakHudEnabled) return;

        Font tr = client.font;
        if (tr == null) return;

        if (cfg.toggleSprintSneakDisplayMode == AuroraConfig.ToggleSprintDisplayMode.BRACKETED_TEXT) {
            renderBracketed(ctx, tr, x, y);
            return;
        }

        // BOTH (classic two-row layout).
        ensureLabelWidths(tr);
        int row2Y = y + tr.lineHeight + 2;
        drawRow(ctx, tr, x, y,     TEXT_SPRINT_LABEL, sprintLabelW, ToggleSprintFeature.isSprintToggled());
        drawRow(ctx, tr, x, row2Y, TEXT_SNEAK_LABEL,  sneakLabelW,  ToggleSprintFeature.isSneakToggled());
    }

    /**
     * Renders the compact single-line bracketed status. Draws nothing
     * when neither toggle is active.
     */
    private void renderBracketed(GuiGraphicsExtractor ctx, Font tr, int x, int y) {
        boolean sprint = ToggleSprintFeature.isSprintToggled();
        boolean sneak  = ToggleSprintFeature.isSneakToggled();
        if (!sprint && !sneak) return;
        ensureLabelWidths(tr);

        int drawX = x;
        if (sprint) {
            com.aurora.client.hud.HudTextPainter.draw(ctx,tr, BRACKET_SPRINT, drawX, y, textColor(COLOR_ON));
            drawX += bracketSprintW;
        }
        if (sprint && sneak) {
            com.aurora.client.hud.HudTextPainter.draw(ctx,tr, SEPARATOR, drawX, y, textColor(0xFFFFFFFF));
            drawX += sepW;
        }
        if (sneak) {
            com.aurora.client.hud.HudTextPainter.draw(ctx,tr, BRACKET_SNEAK, drawX, y, textColor(COLOR_ON));
        }
    }

    private static void drawRow(GuiGraphicsExtractor ctx, Font tr, int x, int y,
                                Component label, int labelWidth, boolean on) {
        com.aurora.client.hud.HudTextPainter.draw(ctx,tr, label, x, y, textColor(0xFFFFFFFF));
        com.aurora.client.hud.HudTextPainter.draw(ctx,tr, on ? TEXT_ON : TEXT_OFF, x + labelWidth, y, textColor(on ? COLOR_ON : COLOR_OFF));
    }
}
