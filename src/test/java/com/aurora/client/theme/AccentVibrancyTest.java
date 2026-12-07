package com.aurora.client.theme;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import static org.junit.jupiter.api.Assertions.*;

/** Enabled feature icons use the chosen accent at full strength (owner, 2026-12-07). */
class AccentVibrancyTest {
    private static final int RAISED = 0xff1d1f27;

    /** Hue in degrees, HSL saturation and lightness in 0..1. */
    private static float[] hsl(int argb) {
        float r = (argb >>> 16 & 255) / 255f, g = (argb >>> 8 & 255) / 255f, b = (argb & 255) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), l = (max + min) / 2, d = max - min;
        if (d == 0) return new float[]{0, 0, l};
        float s = d / (1 - Math.abs(2 * l - 1));
        float h = max == r ? ((g - b) / d % 6) : max == g ? (b - r) / d + 2 : (r - g) / d + 4;
        return new float[]{(h * 60 + 360) % 360, s, l};
    }

    @Test void aReadableAccentIsKeptExactly() {
        for (int accent : new int[]{0xffff2525, 0xffeb0029, 0xff00e5ff, 0xff7c4dff, 0xffffd600})
            assertEquals(accent, UnifiedPalette.marker(accent, RAISED, ThemeMode.DARK));
    }

    @Test void aDarkAccentIsLiftedInLightnessOnly() {
        int navy = 0xff1a237e;
        int lifted = UnifiedPalette.marker(navy, RAISED, ThemeMode.DARK);
        assertTrue(UnifiedPalette.contrast(lifted, RAISED) >= 3);
        assertEquals(hsl(navy)[0], hsl(lifted)[0], 2f, "hue kept");
        assertEquals(hsl(navy)[1], hsl(lifted)[1], .03f, "saturation kept");
        assertTrue(hsl(lifted)[2] > hsl(navy)[2]);
    }

    @Test void theAccentMarkerRoleIsUnchangedByTheSharedHelper() {
        for (int accent : new int[]{0xffff2525, 0xff1a237e, 0xff303030, 0xff00e5ff})
            assertEquals(UnifiedPalette.marker(accent, RAISED, ThemeMode.DARK),
                    UnifiedPalette.accent(accent, ThemeMode.DARK).marker());
    }

    @Test void enabledTileIconsAreNoLongerWashedTowardWhite() throws Exception {
        String screen = Files.readString(SourceTree.resolve(SourceTree.ADAPTER
                + "/src/client/java/com/aurora/client/screen/AuroraScreen.java"));
        assertFalse(screen.contains("lerpArgb(color, color | 0x00ffffff, .25f)"));
        assertTrue(screen.contains("if (MaterialSurface.unified()) color = readableIconAccent(color);"));
    }
}
