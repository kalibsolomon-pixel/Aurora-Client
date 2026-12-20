package com.aurora.client.screen;

import com.aurora.client.screen.setting.FeatureSetting;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.function.Supplier;

/** Passive inspector row with a live value. Measure again only on a text or layout change. */
final class StatusRow extends FeatureSetting {
    private final Supplier<String> value;
    private String last, fittedLabel, fittedValue, tooltip;
    private int lastWidth, valueWidth;
    private long style;
    private boolean stacked;
    StatusRow(String label, Supplier<String> value) {
        super(label);
        this.value = value;
        description(value);
    }

    /** Avoid rebuilding bridge summaries at the display refresh rate. */
    static StatusRow summary(String label, Supplier<String> source) {
        return summary(label, source, () -> 0L);
    }

    static StatusRow summary(String label, Supplier<String> source, java.util.function.LongSupplier revision) {
        return new StatusRow(label, new Supplier<>() {
            private String cached;
            private long lastRead, lastRevision;

            @Override public String get() {
                long now = System.nanoTime();
                long current = revision.getAsLong();
                if (cached == null || current != lastRevision || now - lastRead >= 1_000_000_000L) {
                    lastRevision = current;
                    cached = source.get();
                    lastRead = now;
                }
                return cached;
            }
        });
    }

    @Override public int baseHeight() { return 26; }
    @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int width) { return false; }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int w, int mx, int my) {
        var font = Minecraft.getInstance().font;
        String current = value.get();
        long key = compactMeasurementKey();
        if (w != lastWidth || key != style || !current.equals(last)) {
            lastWidth = w;
            style = key;
            last = current;
            // Match the inspector's horizontal inset on both sides. Narrow readings
            // get the full row on a second baseline before resorting to ellipses.
            int room = Math.max(0, w - 34);
            stacked = font.width(label) + font.width(current) > room && 2 * font.lineHeight <= baseHeight();
            if (stacked) room = Math.max(0, w - 24);
            fittedValue = AuroraFontRenderer.ellipsize(font, current, stacked ? room : Math.max(room / 2, room - font.width(label)), 0);
            valueWidth = font.width(fittedValue);
            fittedLabel = AuroraFontRenderer.ellipsize(font, label, stacked ? room : Math.max(0, room - valueWidth), 0);
            tooltip = fittedLabel.equals(label) && fittedValue.equals(current) ? null : label + "  " + current;
        }
        int band = stacked ? baseHeight() / 2 : baseHeight();
        int yText = AuroraFontRenderer.textY(font, y, band);
        g.text(font, fittedLabel, x + 12, yText, MaterialSurface.color(ThemeToken.ON_BACKGROUND), false);
        g.text(font, fittedValue, x + w - 12 - valueWidth, stacked ? yText + band : yText, MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        if (tooltip != null) hoverTooltip(this, tooltip, x, y, w, baseHeight(), mx, my);
    }
}
