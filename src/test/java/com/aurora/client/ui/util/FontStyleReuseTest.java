package com.aurora.client.ui.util;

import net.minecraft.network.chat.Style;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FontStyleReuseTest {
    @Test void alternatingColorsReuseTheOriginalStylesWithoutCrossingFonts() {
        Style font = Style.EMPTY.withBold(true);
        Style label = Style.EMPTY.withColor(0xffffff);
        Style value = Style.EMPTY.withColor(0x00ff00);
        Style first = AuroraFontRenderer.mergeFontStyle(font, label);
        Style second = AuroraFontRenderer.mergeFontStyle(font, value);
        assertSame(first, AuroraFontRenderer.mergeFontStyle(font, label));
        assertSame(second, AuroraFontRenderer.mergeFontStyle(font, value));
        Style other = Style.EMPTY.withItalic(true);
        assertEquals(other.applyTo(value), AuroraFontRenderer.mergeFontStyle(other, value));
    }

    @Test void successiveRunsReuseOnlyTheSameFontAndSource() {
        Style font = Style.EMPTY.withBold(true);
        Style base = Style.EMPTY.withItalic(true);
        Style first = AuroraFontRenderer.mergeFontStyle(font, base);
        assertEquals(font.applyTo(base), first);
        assertSame(first, AuroraFontRenderer.mergeFontStyle(font, base));
        Style other = Style.EMPTY.withBold(false);
        assertEquals(other.applyTo(base), AuroraFontRenderer.mergeFontStyle(other, base));
        assertEquals(font.applyTo(other), AuroraFontRenderer.mergeFontStyle(font, other));
    }
}
