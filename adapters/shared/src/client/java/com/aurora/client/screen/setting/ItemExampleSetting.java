package com.aurora.client.screen.setting;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.ItemSpriteRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Small static illustrations. No game entities, world reads or live inventory contents. */
public final class ItemExampleSetting extends FeatureSetting {
    public enum Example { INVENTORY, DROPS, SEAM }
    private final Example example;
    private ItemStack[] stacks;
    private static final String[] COUNTS = {"32", "8", "16", "64", "2", "5", "4", "1", "3"};

    public ItemExampleSetting(Example example) {
        super(switch (example) {
            case INVENTORY -> "Sample inventory";
            case DROPS -> "Dropped items";
            case SEAM -> "Magnified texture gaps";
        });
        this.example = example;
    }

    @Override public int baseHeight() { return example == Example.INVENTORY ? 46 : 58; }

    @Override public void onDetailScreenOpen() {
        stacks = switch (example) {
            case INVENTORY -> new ItemStack[] {
                    ItemScaleSetting.defaultStackOrEmpty(Items.COBBLESTONE),
                    ItemScaleSetting.defaultStackOrEmpty(Items.IRON_INGOT),
                    ItemScaleSetting.defaultStackOrEmpty(Items.TORCH),
                    ItemScaleSetting.defaultStackOrEmpty(Items.OAK_PLANKS),
                    ItemScaleSetting.defaultStackOrEmpty(Items.APPLE),
                    ItemScaleSetting.defaultStackOrEmpty(Items.DIAMOND),
                    ItemScaleSetting.defaultStackOrEmpty(Items.ENDER_PEARL),
                    ItemScaleSetting.defaultStackOrEmpty(Items.BOW),
                    ItemScaleSetting.defaultStackOrEmpty(Items.BREAD)};
            case DROPS -> new ItemStack[]{ItemScaleSetting.defaultStackOrEmpty(Items.GOLD_INGOT)};
            case SEAM -> null;
        };
    }

    @Override public void onDetailScreenClose() { stacks = null; }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int width, int mx, int my) {
        var cfg = AuroraConfig.get();
        var font = Minecraft.getInstance().font;
        int base = MaterialSurface.color(ThemeToken.SURFACE_INSET);
        int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int accent = MaterialSurface.color(ThemeToken.ACCENT);
        int center = x + width / 2;
        if (example == Example.INVENTORY) {
            int n = Math.min(9, (width - 24) / 22);
            caption(g, center, y + 2, width - 24, label);
            for (int i = 0; i < n; i++) {
                int left = center - n * 11 + i * 22;
                g.fill(left, y + 17, left + 21, y + 38, base);
                if (stacks == null || stacks[i].isEmpty()) g.fill(left + 4, y + 21, left + 14, y + 31, accent);
                else ItemSpriteRenderer.renderIcon(g, stacks[i], left + 2, y + 19);
                if (cfg.containerPreviewShowCounts && !"1".equals(COUNTS[i]))
                    g.text(font, COUNTS[i], left + 20 - font.width(COUNTS[i]), y + 37 - font.lineHeight, ink, true);
            }
            return;
        }
        for (int i = 0; i < 2; i++) {
            int cx = x + (i == 0 ? width / 4 : width * 3 / 4);
            if (example == Example.DROPS) {
                boolean flat = i == 1 && cfg.itemPhysicsFlatOnGround;
                int cy = y + (i == 0 ? 16 : flat ? 30 : 23);
                g.fill(cx - 24, y + 35, cx + 24, y + 37, base);
                g.pose().pushMatrix();
                g.pose().translate(cx, cy);
                if (i == 0) g.pose().rotate((float) cfg.itemPhysicsTumbleStrength * .9f);
                if (flat) g.pose().scale(1f, .45f);
                if (stacks != null && !stacks[0].isEmpty()) ItemSpriteRenderer.renderIcon(g, stacks[0], -8, -8);
                else g.fill(-9, -5, 9, 5, accent);
                g.pose().popMatrix();
                caption(g, cx, y + 40, width / 2 - 12, i == 0 ? "Falling" : "Landed");
            } else {
                int gap = i == 0 || cfg.heldItemInflation <= 1 ? 2 : 0;
                g.fill(cx - 22, y + 5, cx + 22, y + 34, base);
                g.fill(cx - 20, y + 7, cx - gap, y + 32, accent);
                g.fill(cx + gap, y + 7, cx + 20, y + 32, MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY));
                caption(g, cx, y + 40, width / 2 - 12, i == 0 ? "Gap · magnified" : "Fix · magnified");
            }
        }
    }

    private void caption(GuiGraphicsExtractor g, int x, int y, int room, String text) {
        var font = Minecraft.getInstance().font;
        AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, text, room)),
                x, y, MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY));
    }

    @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int w) { return false; }
}
