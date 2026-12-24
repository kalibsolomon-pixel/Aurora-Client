package com.aurora.client.ui.util;

import net.minecraft.network.chat.Style;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FontStyleReuseTest {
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
