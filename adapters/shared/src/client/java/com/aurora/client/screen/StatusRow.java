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
    StatusRow(String label, Supplier<String> value) {
        super(label);
        this.value = value;
        description(value);
    }

    /** Avoid rebuilding bridge summaries at the display refresh rate. */
    static StatusRow summary(String label, Supplier<String> source) {
        return new StatusRow(label, new Supplier<>() {
            private String cached;
            private long lastRead;

            @Override public String get() {
                long now = System.nanoTime();
                if (cached == null || now - lastRead >= 1_000_000_000L) {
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
            int room = Math.max(0, w - 30);
            fittedValue = AuroraFontRenderer.ellipsize(font, current, Math.max(room / 2, room - font.width(label)), 0);
            valueWidth = font.width(fittedValue);
            fittedLabel = AuroraFontRenderer.ellipsize(font, label, Math.max(0, room - valueWidth), 0);
            tooltip = fittedLabel.equals(label) && fittedValue.equals(current) ? null : label + "  " + current;
        }
        int yText = AuroraFontRenderer.textY(font, y, baseHeight());
        g.text(font, fittedLabel, x + 12, yText, MaterialSurface.color(ThemeToken.ON_BACKGROUND), false);
        g.text(font, fittedValue, x + w - 8 - valueWidth, yText, MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        if (tooltip != null) hoverTooltip(this, tooltip, x, y, w, baseHeight(), mx, my);
    }
}
