package com.aurora.client.hud.module;

import com.aurora.client.util.HudBackgrounds;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.HudGrowth;
import com.aurora.client.util.CachedValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Renders occupied equipment slots — worn armor plus, optionally, the main
 * and off hands — with item icon + durability text. Empty slots are never
 * drawn, so the module always shows a compact row/column of what the
 * player actually has.
 *
 * <p>Format is controlled by {@link AuroraConfig#armorDurabilityFormat}; an
 * optional thin durability bar (under each icon, mirrors vanilla hotbar
 * style) is gated by {@link AuroraConfig#armorShowDurabilityBars}.
 *
 * <p>Slots are square and a fixed pitch apart in every layout: a durability
 * readout wider than its slot is drawn smaller, never widening the slot
 * (2026-11-22). Only the vertical layouts' text column follows the widest
 * readout, which changes slowly, so that width is cached with a 150ms TTL.
 *
 * <p>The module grows away from the screen centre along its layout axis
 * ({@link HudGrowth#AWAY_FROM_CENTER}): beside the hotbar, extra pieces
 * extend outward instead of into it. The anchor places a full four-piece set.
 *
 * <p>When the Armor HUD background is set to {@link AuroraConfig.HudBackground#VANILLA},
 * the pieces sit on one continuous vanilla hotbar-strip graphic (a look
 * popularised by mods like Uku's ArmorHUD) with the durability readout
 * drawn beside the slot — not per-piece offhand-slot boxes.
 */
public class ArmorModule extends HudModule {
    public static final String ID = "armor";
    private static final int ROW_H = 18;
    private static final int ICON  = 16;
    private static final int TEXT_GAP = 3;
    /** Horizontal layout: gap between adjacent cells. */
    private static final int COL_GAP = 4;

    // Durability-bar geometry (matches vanilla hotbar item bar conventions:
    // 13x2 dark frame with a 12x1 colored fill on the top row).
    private static final int BAR_W = 13;
    private static final int BAR_H = 2;
    private static final int BAR_FRAME = 0xFF000000;

    /** Vanilla hotbar-strip geometry: 20 px cell pitch, 22 px strip height. */
    private static final int STRIP_CELL_W = HudBackgrounds.CELL_PITCH;

    /** Plain horizontal layout: slot pitch (16 px icon + gap). */
    private static final int PLAIN_PITCH = ICON + COL_GAP;
    /** The slot count the anchor places: a full armor set. */
    private static final int NOMINAL_SLOTS = 4;
    /** Smallest scale a readout is drawn at to fit its slot. */
    private static final float MIN_TEXT_SCALE = 0.5f;

    private final CachedValue<Integer> cachedMaxText = new CachedValue<>(150L, this::computeMaxText);
    private final HudTextCache textCache = new HudTextCache(6);
    private final com.aurora.client.hud.HudTextPainter.Slot[] readoutSlots = createReadoutSlots();

    private static com.aurora.client.hud.HudTextPainter.Slot[] createReadoutSlots() {
        var slots = new com.aurora.client.hud.HudTextPainter.Slot[6];
        for (int i = 0; i < slots.length; i++) slots[i] = new com.aurora.client.hud.HudTextPainter.Slot();
        return slots;
    }
    /** Reused per-frame scratch (render thread only) to avoid ArrayList allocations in HUD ticks. */
    private final ItemStack[] scratchSlots = new ItemStack[6];
    /** True while inside {@link #render} so width/height/showsNothing/renderContent share one equipment scan. */
    private boolean frameScratchValid;
    private AuroraConfig frameCfg;
    private Minecraft frameClient;
    private int frameSlotCount;
    private boolean frameAnyDamage;
    private final int[] cachedMaxDamage = new int[6];
    private final int[] cachedDamage = new int[6];
    private final AuroraConfig.ArmorDurabilityFormat[] cachedFmt = new AuroraConfig.ArmorDurabilityFormat[6];
    private final String[] cachedText = new String[6];
    private final int[] cachedWidth = new int[6];
    private Font cachedWidthFont;
    private long cachedWidthStyleKey = Long.MIN_VALUE;

    // Per-slot durability bar cache (avoids Mth.hsvToRgb every frame) + batched single-element submission.
    private final int[] cachedBarMax = new int[6];
    private final int[] cachedBarDmg = new int[6];
    private final int[] cachedBarFilled = new int[6];
    private final int[] cachedBarColor = new int[6];
    private final int[] barX = new int[6], barY = new int[6], barFilled = new int[6], barColor = new int[6];
    private int barCount;
    private float lastBarM00, lastBarM01, lastBarM10, lastBarM11, lastBarM20, lastBarM21;
    private int lastBarCount;
    private final int[] lastBarX = new int[6], lastBarY = new int[6], lastBarFilled = new int[6], lastBarColor = new int[6];
    private net.minecraft.client.gui.navigation.ScreenRectangle lastBarScissor;
    private DurabilityBarElement lastBarElement;

    public ArmorModule() {
        super(ID);
        this.anchor = com.aurora.client.hud.HudAnchor.MIDDLE_LEFT;
        this.offsetX = 4;
        this.offsetY = -40;
    }

    /**
     * Populates {@code out} with occupied slots in display order: worn armor
     * (head → feet), then main hand, then off hand, returning the slot count.
     */
    private static int fillVisibleSlots(Minecraft client, ItemStack[] out) {
        if (client.player == null) return 0;
        AuroraConfig cfg = AuroraConfig.get();
        int n = 0;
        n = addSlot(client, out, n, EquipmentSlot.HEAD);
        n = addSlot(client, out, n, EquipmentSlot.CHEST);
        n = addSlot(client, out, n, EquipmentSlot.LEGS);
        n = addSlot(client, out, n, EquipmentSlot.FEET);
        if (cfg.armorHudShowMainHand) n = addSlot(client, out, n, EquipmentSlot.MAINHAND);
        if (cfg.armorHudShowOffHand) n = addSlot(client, out, n, EquipmentSlot.OFFHAND);
        return n;
    }

    /** The size of {@link #fillVisibleSlots} without populating an array. */
    private static int visibleSlotCount(Minecraft client) {
        if (client.player == null) return 0;
        AuroraConfig cfg = AuroraConfig.get();
        int n = occupied(client, EquipmentSlot.HEAD) + occupied(client, EquipmentSlot.CHEST)
                + occupied(client, EquipmentSlot.LEGS) + occupied(client, EquipmentSlot.FEET);
        if (cfg.armorHudShowMainHand) n += occupied(client, EquipmentSlot.MAINHAND);
        if (cfg.armorHudShowOffHand) n += occupied(client, EquipmentSlot.OFFHAND);
        return n;
    }

    private static int occupied(Minecraft client, EquipmentSlot slot) {
        ItemStack s = client.player.getItemBySlot(slot);
        return s != null && !s.isEmpty() ? 1 : 0;
    }

    private static int addSlot(Minecraft client, ItemStack[] out, int n, EquipmentSlot slot) {
        ItemStack s = client.player.getItemBySlot(slot);
        if (s != null && !s.isEmpty()) out[n++] = s;
        return n;
    }

    private String formatDurabilitySlot(int slot, ItemStack s, AuroraConfig.ArmorDurabilityFormat fmt) {
        if (fmt == AuroraConfig.ArmorDurabilityFormat.NONE) return "";
        int max = s.getMaxDamage();
        if (max <= 0) return "";
        int dmg = s.getDamageValue();
        if (cachedText[slot] != null && cachedMaxDamage[slot] == max
                && cachedDamage[slot] == dmg && cachedFmt[slot] == fmt) {
            return cachedText[slot];
        }
        String text = formatDurability(s, fmt);
        cachedMaxDamage[slot] = max;
        cachedDamage[slot] = dmg;
        cachedFmt[slot] = fmt;
        cachedText[slot] = text;
        cachedWidth[slot] = -1;
        return text;
    }

    private int widthForSlot(Font tr, int slot, String text) {
        long sk = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (tr != cachedWidthFont || sk != cachedWidthStyleKey) {
            cachedWidthFont = tr;
            cachedWidthStyleKey = sk;
            java.util.Arrays.fill(cachedWidth, -1);
        }
        int w = cachedWidth[slot];
        if (w < 0) {
            w = tr.width(text);
            cachedWidth[slot] = w;
        }
        return w;
    }

    private static String formatDurability(ItemStack s, AuroraConfig.ArmorDurabilityFormat fmt) {
        if (fmt == AuroraConfig.ArmorDurabilityFormat.NONE || s.getMaxDamage() <= 0) return "";
        int remaining = s.getMaxDamage() - s.getDamageValue();
        return switch (fmt) {
            case REMAINING        -> Integer.toString(remaining);
            case REMAINING_OF_MAX -> remaining + "/" + s.getMaxDamage();
            case PERCENTAGE       -> Math.round(100f * remaining / s.getMaxDamage()) + "%";
            case NONE             -> "";
        };
    }

    private AuroraConfig activeCfg() {
        return frameScratchValid ? frameCfg : AuroraConfig.get();
    }

    /** Whether the VANILLA (hotbar-strip) background is currently active. */
    private boolean isVanillaBg() {
        return activeCfg().armorHudBgMode == AuroraConfig.HudBackground.VANILLA;
    }

    /** Widest durability readout among the shown pieces (0 without any). */
    private int computeMaxText() {
        Minecraft client = frameScratchValid ? frameClient : Minecraft.getInstance();
        if (client == null || client.font == null) return 0;
        AuroraConfig.ArmorDurabilityFormat fmt = activeCfg().armorDurabilityFormat;
        if (fmt == null) fmt = AuroraConfig.ArmorDurabilityFormat.REMAINING;
        int n = frameScratchValid ? frameSlotCount : fillVisibleSlots(client, scratchSlots);
        int maxText = 0;
        for (int i = 0; i < n; i++) {
            String text = formatDurabilitySlot(i, scratchSlots[i], fmt);
            if (!text.isEmpty()) maxText = Math.max(maxText, widthForSlot(client.font, i, text));
        }
        return maxText;
    }

    /** Intrinsic width for {@code n} shown slots. Horizontal layouts never depend on the text. */
    private int widthFor(int n) {
        if (n == 0) return STRIP_CELL_W;
        AuroraConfig cfg = activeCfg();
        if (cfg.armorHorizontal) {
            return cfg.armorHudBgMode == AuroraConfig.HudBackground.VANILLA ? n * STRIP_CELL_W + 2 : n * ICON + (n - 1) * COL_GAP;
        }
        int maxText = cfg.armorDurabilityFormat == AuroraConfig.ArmorDurabilityFormat.NONE ? 0 : cachedMaxText.get();
        if (cfg.armorHudBgMode == AuroraConfig.HudBackground.VANILLA) {
            // Vertical strip: 20 px cells, text in a column to the right.
            return STRIP_CELL_W + 2 + (maxText > 0 ? TEXT_GAP + maxText : 0);
        }
        return ICON + TEXT_GAP + Math.max(maxText, 30);
    }

    /** Intrinsic height for {@code n} shown slots. */
    private int heightFor(int n, Minecraft client) {
        if (n == 0) return ROW_H;
        AuroraConfig cfg = activeCfg();
        int lineH = (client != null && client.font != null) ? client.font.lineHeight : 9;
        AuroraConfig.ArmorDurabilityFormat fmt = cfg.armorDurabilityFormat;
        boolean hasText = fmt != null && fmt != AuroraConfig.ArmorDurabilityFormat.NONE;
        if (cfg.armorHudBgMode == AuroraConfig.HudBackground.VANILLA) {
            if (cfg.armorHorizontal) {
                boolean anyText = hasText && (frameScratchValid ? frameAnyDamage
                        : (client != null && anyDurabilityText(client, fmt)));
                return (anyText ? lineH + TEXT_GAP : 0) + HudBackgrounds.CELL_PITCH + 2; // strip: 22 px tall
            }
            return n * HudBackgrounds.CELL_PITCH + 2;
        }
        if (cfg.armorHorizontal) {
            // Icon row + optional text row above the icons.
            return ICON + (hasText ? TEXT_GAP + lineH : 0);
        }
        // Durability bars render inside the icon's 16-px footprint (vanilla
        // hotbar style), so they no longer change row spacing.
        return ROW_H * n;
    }

    @Override protected HudGrowth growthX() {
        return activeCfg().armorHorizontal ? HudGrowth.AWAY_FROM_CENTER : HudGrowth.ANCHORED;
    }

    @Override protected HudGrowth growthY() {
        return activeCfg().armorHorizontal ? HudGrowth.ANCHORED : HudGrowth.AWAY_FROM_CENTER;
    }

    @Override protected int referenceWidth() { return widthFor(NOMINAL_SLOTS); }

    @Override protected int referenceHeight() {
        return heightFor(NOMINAL_SLOTS, frameScratchValid ? frameClient : Minecraft.getInstance());
    }

    @Override
    public boolean isConfigEnabled() {
        return activeCfg().armorHudEnabled;
    }

    @Override
    public void render(GuiGraphicsExtractor ctx, Minecraft client, int screenW, int screenH) {
        if (!enabled) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.armorHudEnabled || client == null || client.player == null || client.font == null) return;
        int n = fillVisibleSlots(client, scratchSlots);
        if (n == 0) return;
        boolean anyDmg = false;
        for (int i = 0; i < n; i++) {
            if (scratchSlots[i].getMaxDamage() > 0) {
                anyDmg = true;
                break;
            }
        }
        frameCfg = cfg;
        frameClient = client;
        frameSlotCount = n;
        frameAnyDamage = anyDmg;
        frameScratchValid = true;
        try {
            super.render(ctx, client, screenW, screenH);
        } finally {
            frameScratchValid = false;
            frameCfg = null;
            frameClient = null;
        }
    }

    @Override public int getWidth() {
        if (frameScratchValid) return widthFor(frameSlotCount);
        Minecraft client = Minecraft.getInstance();
        return widthFor(client != null ? visibleSlotCount(client) : 0);
    }

    @Override public int getHeight() {
        if (frameScratchValid) return heightFor(frameSlotCount, frameClient);
        Minecraft client = Minecraft.getInstance();
        return heightFor(client != null ? visibleSlotCount(client) : 0, client);
    }

    /** Whether any visible slot actually has a durability reading (format != NONE). */
    private static boolean anyDurabilityText(Minecraft client, AuroraConfig.ArmorDurabilityFormat fmt) {
        if (fmt == AuroraConfig.ArmorDurabilityFormat.NONE || client.player == null) return false;
        AuroraConfig cfg = AuroraConfig.get();
        return hasDamage(client, EquipmentSlot.HEAD)
                || hasDamage(client, EquipmentSlot.CHEST)
                || hasDamage(client, EquipmentSlot.LEGS)
                || hasDamage(client, EquipmentSlot.FEET)
                || (cfg.armorHudShowMainHand && hasDamage(client, EquipmentSlot.MAINHAND))
                || (cfg.armorHudShowOffHand && hasDamage(client, EquipmentSlot.OFFHAND));
    }

    private static boolean hasDamage(Minecraft client, EquipmentSlot slot) {
        ItemStack s = client.player.getItemBySlot(slot);
        return s != null && !s.isEmpty() && s.getMaxDamage() > 0;
    }

    @Override protected AuroraConfig.HudBackground backgroundMode() {
        // VANILLA is rendered as the strip in renderContent; signal NONE to
        // the shared HudBackgrounds dispatcher so it doesn't also paint a panel.
        AuroraConfig.HudBackground mode = activeCfg().armorHudBgMode;
        return mode == AuroraConfig.HudBackground.VANILLA ? AuroraConfig.HudBackground.NONE : mode;
    }
    @Override protected int backgroundColor() { return activeCfg().armorHudBgColor; }

    @Override public boolean showsNothing() {
        if (frameScratchValid) return frameSlotCount == 0;
        Minecraft client = Minecraft.getInstance();
        return client == null || client.player == null || visibleSlotCount(client) == 0;
    }

    /** Hide the panel entirely when the player has nothing in the shown slots. */
    @Override protected float backgroundAlpha() {
        return showsNothing() ? 0f : 1f;
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
        AuroraConfig cfg = activeCfg();
        if (!cfg.armorHudEnabled) return;
        if (client.player == null) return;
        if (client.font == null) return;

        if (cfg.armorHudBgMode == AuroraConfig.HudBackground.VANILLA) {
            renderContentVanilla(ctx, client, cfg, x, y);
            return;
        }

        Font tr = client.font;

        AuroraConfig.ArmorDurabilityFormat fmt = cfg.armorDurabilityFormat;
        if (fmt == null) fmt = AuroraConfig.ArmorDurabilityFormat.REMAINING;
        int n = frameScratchValid ? frameSlotCount : fillVisibleSlots(client, scratchSlots);
        int color = com.aurora.client.theme.HudText.color(cfg.armorHudTextColor, cfg.hudColor);
        boolean drawBars = cfg.armorShowDurabilityBars;
        if (n == 0) return;

        barCount = 0;
        if (cfg.armorHorizontal) {
            // Horizontal layout: helmet → chest → legs → boots (→ hands),
            // left to right, one 16 px icon per slot at a fixed pitch.
            int textSpace = (fmt != AuroraConfig.ArmorDurabilityFormat.NONE) ? tr.lineHeight + TEXT_GAP : 0;
            for (int i = 0; i < n; i++) {
                ItemStack s = scratchSlots[i];
                int iconX = x + i * PLAIN_PITCH;
                int iconY = y + textSpace;
                ctx.item(s, iconX, iconY);

                String text = formatDurabilitySlot(i, s, fmt);
                if (!text.isEmpty()) {
                    drawFitted(ctx, tr, i, text, iconX + ICON / 2f, y, PLAIN_PITCH - 2, color);
                }

                if (drawBars && s.getMaxDamage() > 0) {
                    queueDurabilityBar(i, s, iconX + 2, iconY + 13);
                }
            }
            if (barCount > 0) flushDurabilityBars(ctx);
            return;
        }

        for (int i = 0; i < n; i++) {
            ItemStack s = scratchSlots[i];
            int rowY = y + i * ROW_H;
            int iconY = rowY + (ROW_H - ICON) / 2;
            ctx.item(s, x, iconY);

            String Component = formatDurabilitySlot(i, s, fmt);
            if (!Component.isEmpty()) {
                int ty = rowY + (ROW_H - tr.lineHeight) / 2;
                com.aurora.client.hud.HudTextPainter.draw(readoutSlots[i], ctx, tr, textCache.text(i, Component), x + ICON + TEXT_GAP, ty, color);
            }

            if (drawBars && s.getMaxDamage() > 0) {
                // Vanilla position: 13x2 bar at (icon.x + 2, icon.y + 13)
                // — inside the icon's 16-px footprint, not below it.
                queueDurabilityBar(i, s, x + 2, iconY + 13);
            }
        }
        if (barCount > 0) flushDurabilityBars(ctx);
    }

    /**
     * VANILLA (hotbar-strip) render: the occupied slots sit on one
     * continuous vanilla hotbar-strip graphic — horizontally a single
     * capped hotbar sprite, vertically the same strip rotated clockwise.
     * The 16×16 item icon is centered in its
     * 20 px cell exactly where vanilla draws hotbar items (+3, +3), the
     * optional durability bar sits in the icon's footprint, and the
     * durability text is drawn outside the strip (above it when
     * horizontal, beside the cell when vertical).
     */
    private void renderContentVanilla(GuiGraphicsExtractor ctx, Minecraft client, AuroraConfig cfg, int x, int y) {
        Font tr = client.font;
        AuroraConfig.ArmorDurabilityFormat fmt = cfg.armorDurabilityFormat;
        if (fmt == null) fmt = AuroraConfig.ArmorDurabilityFormat.REMAINING;
        int textColor = com.aurora.client.theme.HudText.color(cfg.armorHudTextColor, cfg.hudColor);
        boolean drawBars = cfg.armorShowDurabilityBars;
        boolean horizontal = cfg.armorHorizontal;

        int n = frameScratchValid ? frameSlotCount : fillVisibleSlots(client, scratchSlots);
        if (n == 0) return;

        boolean hasText = fmt != AuroraConfig.ArmorDurabilityFormat.NONE;
        barCount = 0;

        if (horizontal) {
            // Native 20 px square cells, always: the strip is never stretched to fit text.
            boolean anyText = hasText && (frameScratchValid ? frameAnyDamage : anyDurabilityText(client, fmt));
            int textSpace = anyText ? tr.lineHeight + TEXT_GAP : 0;
            int stripY = y + textSpace;

            HudBackgrounds.hotbarStrip(ctx, x, stripY, n, 1f, 1f);

            for (int i = 0; i < n; i++) {
                ItemStack stack = scratchSlots[i];
                // Cell k's icon sits where vanilla draws hotbar items: 1 px border + 2 px inset.
                int iconX = x + 3 + i * HudBackgrounds.CELL_PITCH;
                ctx.item(stack, iconX, stripY + 3);

                if (drawBars && stack.getMaxDamage() > 0) {
                    queueDurabilityBar(i, stack, iconX + 2, stripY + 3 + 13);
                }

                String text = formatDurabilitySlot(i, stack, fmt);
                if (hasText && !text.isEmpty()) {
                    drawFitted(ctx, tr, i, text, iconX + ICON / 2f, y, HudBackgrounds.CELL_PITCH - 3, textColor);
                }
            }
            if (barCount > 0) flushDurabilityBars(ctx);
            return;
        }

        // Rotate the same capped strip so the outer outline stays continuous.
        HudBackgrounds.hotbarVerticalStrip(ctx, x, y, n, 1f);
        for (int i = 0; i < n; i++) {
            ItemStack stack = scratchSlots[i];
            int rowY = y + i * HudBackgrounds.CELL_PITCH;

            int iconX = x + 3;
            ctx.item(stack, iconX, rowY + 3);

            if (drawBars && stack.getMaxDamage() > 0) {
                queueDurabilityBar(i, stack, iconX + 2, rowY + 3 + 13);
            }

            String text = formatDurabilitySlot(i, stack, fmt);
            if (hasText && !text.isEmpty()) {
                int tx = x + HudBackgrounds.CELL_PITCH + 2 + TEXT_GAP;
                int ty = rowY + (HudBackgrounds.CELL_PITCH + 2 - tr.lineHeight) / 2;
                com.aurora.client.hud.HudTextPainter.draw(readoutSlots[i], ctx, tr, textCache.text(i, text), tx, ty, textColor);
            }
        }
        if (barCount > 0) flushDurabilityBars(ctx);
    }

    /**
     * Draws a durability readout centred on {@code centerX}, at most {@code maxW}
     * wide, scaling down to {@value #MIN_TEXT_SCALE} to fit the slot.
     */
    private void drawFitted(GuiGraphicsExtractor ctx, Font tr, int slot, String text, float centerX, int y,
                            int maxW, int color) {
        int tw = widthForSlot(tr, slot, text);
        float s = tw > maxW ? Math.max(MIN_TEXT_SCALE, maxW / (float) tw) : 1f;
        if (s >= 0.999f) {
            com.aurora.client.hud.HudTextPainter.draw(readoutSlots[slot], ctx, tr,
                    textCache.text(slot, text), Math.round(centerX - tw / 2f), y, color);
        } else {
            // Keep the smaller line vertically centred in the full-size text row.
            float tx = centerX + Math.round(-tw / 2f) * s;
            float ty = y + tr.lineHeight * (1f - s) / 2f;
            com.aurora.client.hud.HudTextPainter.draw(readoutSlots[slot], ctx, tr,
                    textCache.text(slot, text), tx, ty, s, color);
        }
    }

    /**
     * Queues a vanilla-style durability bar at (x, y) into the per-frame batch.
     * Caches (filled, barColor) per slot so unchanged armor pieces skip Mth.hsvToRgb.
     */
    private void queueDurabilityBar(int slot, ItemStack s, int x, int y) {
        int max = s.getMaxDamage();
        if (max <= 0) return;
        int dmg = s.getDamageValue();
        int filled, color;
        if (cachedBarMax[slot] == max && cachedBarDmg[slot] == dmg) {
            filled = cachedBarFilled[slot];
            color = cachedBarColor[slot];
        } else {
            float frac = Math.max(0f, (max - dmg) / (float) max);
            // Vanilla's ItemStack.getBarWidth: round(13 - damage * 13 / max), so an item at a few
            // percent still shows a 1 px sliver (12 * frac rounded to 0 at 4%; 2026-11-15).
            filled = Math.max(0, Math.min(BAR_W, Math.round(BAR_W - dmg * (float) BAR_W / max)));
            // Vanilla algorithm: hue lerps from 0 (red) to 1/3 (green) via Mth.hsvToRgb (avoids AWT).
            float hue = frac / 3.0f;
            int rgb = net.minecraft.util.Mth.hsvToRgb(hue, 1.0f, 1.0f);
            color = 0xFF000000 | (rgb & 0x00FFFFFF);
            cachedBarMax[slot] = max;
            cachedBarDmg[slot] = dmg;
            cachedBarFilled[slot] = filled;
            cachedBarColor[slot] = color;
        }
        int idx = barCount++;
        barX[idx] = x;
        barY[idx] = y;
        barFilled[idx] = filled;
        barColor[idx] = color;
    }

    /** Submits all queued durability bars as one cached ColoredQuads element (0 B/frame when unchanged). */
    private void flushDurabilityBars(GuiGraphicsExtractor ctx) {
        int n = barCount;
        var pose = ctx.pose();
        float m00 = pose.m00(), m01 = pose.m01(), m10 = pose.m10(), m11 = pose.m11(), m20 = pose.m20(), m21 = pose.m21();
        var scissor = ctx.scissorStack.peek();
        if (lastBarElement != null && lastBarCount == n
                && lastBarM00 == m00 && lastBarM01 == m01 && lastBarM10 == m10 && lastBarM11 == m11
                && lastBarM20 == m20 && lastBarM21 == m21 && java.util.Objects.equals(lastBarScissor, scissor)) {
            boolean match = true;
            for (int i = 0; i < n; i++) {
                if (lastBarX[i] != barX[i] || lastBarY[i] != barY[i]
                        || lastBarFilled[i] != barFilled[i] || lastBarColor[i] != barColor[i]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                ctx.guiRenderState.addGuiElement(lastBarElement);
                return;
            }
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        int quadCount = 0;
        for (int i = 0; i < n; i++) {
            int bx = barX[i], by = barY[i];
            if (bx < minX) minX = bx;
            if (by < minY) minY = by;
            if (bx + BAR_W > maxX) maxX = bx + BAR_W;
            if (by + BAR_H > maxY) maxY = by + BAR_H;
            quadCount += barFilled[i] > 0 ? 2 : 1;
        }
        var bounds = com.aurora.client.ui.util.NativeShapeRenderer.transformedBounds(
                m00, m01, m10, m11, m20, m21, minX, minY, maxX, maxY, scissor);
        if (bounds == null) return;
        int[] quads = new int[quadCount * 5];
        int q = 0;
        for (int i = 0; i < n; i++) {
            int bx = barX[i], by = barY[i];
            quads[q] = bx; quads[q + 1] = by; quads[q + 2] = bx + BAR_W; quads[q + 3] = by + BAR_H; quads[q + 4] = BAR_FRAME;
            q += 5;
            if (barFilled[i] > 0) {
                quads[q] = bx; quads[q + 1] = by; quads[q + 2] = bx + barFilled[i]; quads[q + 3] = by + 1; quads[q + 4] = barColor[i];
                q += 5;
            }
        }
        DurabilityBarElement element = new DurabilityBarElement(m00, m01, m10, m11, m20, m21, quads, scissor, bounds);
        lastBarM00 = m00; lastBarM01 = m01; lastBarM10 = m10; lastBarM11 = m11; lastBarM20 = m20; lastBarM21 = m21;
        lastBarCount = n;
        for (int i = 0; i < n; i++) {
            lastBarX[i] = barX[i]; lastBarY[i] = barY[i];
            lastBarFilled[i] = barFilled[i]; lastBarColor[i] = barColor[i];
        }
        lastBarScissor = scissor;
        lastBarElement = element;
        ctx.guiRenderState.addGuiElement(element);
    }

    private record DurabilityBarElement(float m00, float m01, float m10, float m11, float m20, float m21, int[] quads,
                                        net.minecraft.client.gui.navigation.ScreenRectangle scissorArea,
                                        net.minecraft.client.gui.navigation.ScreenRectangle bounds)
            implements com.aurora.client.ui.util.NativeShapeRenderer.ColoredQuads {
        @Override public boolean invert() { return false; }
        @Override public void buildVertices(com.mojang.blaze3d.vertex.VertexConsumer out) {
            for (int i = 0; i < quads.length; i += 5) {
                float x0 = quads[i], y0 = quads[i + 1], x1 = quads[i + 2], y1 = quads[i + 3];
                int c = quads[i + 4];
                out.addVertex(m00 * x1 + m10 * y1 + m20, m01 * x1 + m11 * y1 + m21, 0f).setColor(c);
                out.addVertex(m00 * x1 + m10 * y0 + m20, m01 * x1 + m11 * y0 + m21, 0f).setColor(c);
                out.addVertex(m00 * x0 + m10 * y0 + m20, m01 * x0 + m11 * y0 + m21, 0f).setColor(c);
                out.addVertex(m00 * x0 + m10 * y1 + m20, m01 * x0 + m11 * y1 + m21, 0f).setColor(c);
            }
        }
    }
    @Override public String featureRegistryId() { return "armor_hud"; }
}
