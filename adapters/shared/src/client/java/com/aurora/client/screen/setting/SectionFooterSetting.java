package com.aurora.client.screen.setting;

import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import com.aurora.client.ui.util.WordWrap;

import java.util.List;

/**
 * Non-interactive explanatory footer rendered below a section's last row,
 * before the next section header (design language §3: body text belongs
 * to a group, positioned immediately after it — not inline with the rows,
 * not tooltip-only). Small, left-aligned at the row-label indent, wrapped
 * to the list width, in {@code ON_BACKGROUND_MUTED}.
 *
 * <p>The spec's restraint rule applies: only add a footer where a group's
 * purpose genuinely isn't self-evident from its header + row labels alone
 * — never one per section reflexively. First user: Better Hitreg's
 * Tracking section, whose "Alert" toggles no longer alert anything (chat
 * alerts were retired at integration; the toggles now gate live figures).
 */
public class SectionFooterSetting extends FeatureSetting {

    /** Blank band above the text, inside the row. */
    private static final int PAD_ABOVE = 4;
    /** Blank band below the text, inside the row. */
    private static final int PAD_BELOW = 2;
    /** Matches {@code BooleanSetting#LABEL_PAD} (=12) so the footer lines
     *  up with the group's row labels. */
    private static final int LABEL_PAD = 12;

    private int lastWidth = 240;
    private int cachedWidth = -1;
    private List<net.minecraft.network.chat.Component> cachedLines = List.of();

    private final java.util.function.Supplier<String> content;
    private String last;
    private int cachedStyle;

    public SectionFooterSetting(String text) {
        this("", () -> text);
    }

    public SectionFooterSetting(String label, java.util.function.Supplier<String> content) {
        super(label);
        this.content = content;
    }

    @Override protected void measureCompactChildren(int width) {
        lastWidth = width;
        ensureLines(Minecraft.getInstance().font, width);
    }

    private void ensureLines(Font tr, int width) {
        if (tr == null) return;
        int style = AuroraFontRenderer.styleKey();
        String text = content.get();
        if (width == cachedWidth && style == cachedStyle && java.util.Objects.equals(text, last)) return;
        last = text;
        cachedLines = WordWrap.lines(text, Math.max(1, width - 2 * LABEL_PAD), 64,
                word -> tr.width(AuroraFontRenderer.caption(word))).stream()
                .map(AuroraFontRenderer::caption).toList();
        cachedWidth = width;
        cachedStyle = style;
    }

    @Override
    public int baseHeight() {
        Font tr = Minecraft.getInstance().font;
        if (tr == null) return PAD_ABOVE + PAD_BELOW + 9;
        ensureLines(tr, lastWidth);
        return PAD_ABOVE + PAD_BELOW + cachedLines.size() * (AuroraFontRenderer.captionPitch(tr));
    }

    @Override
    public int height() { return baseHeight(); }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        Font tr = Minecraft.getInstance().font;
        if (tr == null) return;
        lastWidth = width;
        ensureLines(tr, width);
        int ty = y + PAD_ABOVE;
        for (var line : cachedLines) {
            ctx.text(tr, line, x + LABEL_PAD, ty, AuroraTheme.TEXT_DIM, false);
            ty += AuroraFontRenderer.captionPitch(tr);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button,
                                int rowX, int rowY, int rowWidth) {
        // Non-interactive: never consume.
        return false;
    }
}
