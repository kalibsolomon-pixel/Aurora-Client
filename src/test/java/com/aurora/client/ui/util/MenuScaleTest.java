package com.aurora.client.ui.util;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileFieldSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Core unit tests for ADR 0011 Menu size resolution and coordinate conversions. */
class MenuScaleTest {

    @Test void scaledClipKeepsTheEntireTrailingControlAndLastLine() {
        // Appearance at 1280x960, GUI 4, Menu 2.5. Truncating origin and size loses 6 pixels.
        var pose = new org.joml.Matrix3x2f().scale(2.5f / 4);
        var clip = MenuScaleContext.scissorBounds(pose, 70, 82, 466, 299);
        assertEquals(43, clip.left());
        assertEquals(292, clip.right());
        assertEquals(187, clip.bottom());
        pose.identity().translate(10.5f, 2.25f).scale(0.5f);
        var animated = MenuScaleContext.scissorBounds(pose, 2, 4, 12, 16);
        assertEquals(11, animated.left());
        assertEquals(17, animated.right());
        assertEquals(11, animated.bottom());
    }

    @Test void autoMatchesDisplayHeightFormula() {
        // 1080p -> 1080 / 540 = 2.0
        var fhd = MenuScale.resolve(1920, 1080, 4, MenuScale.AUTO, false);
        assertEquals(2.0f, fhd.menuScale(), 1e-4f);
        assertEquals(0.5f, fhd.factor(), 1e-4f);
        assertEquals(960, fhd.auroraWidth());
        assertEquals(540, fhd.auroraHeight());

        // 1440p -> 1440 / 540 = 2.6667 -> 2.75
        var qhd = MenuScale.resolve(2560, 1440, 3, MenuScale.AUTO, false);
        assertEquals(2.75f, qhd.menuScale(), 1e-4f);
        assertEquals(2.75f / 3f, qhd.factor(), 1e-4f);
        assertEquals(931, qhd.auroraWidth());
        assertEquals(524, qhd.auroraHeight());

        // 4K -> 2160 / 540 = 4.0
        var uhd = MenuScale.resolve(3840, 2160, 4, MenuScale.AUTO, false);
        assertEquals(4.0f, uhd.menuScale(), 1e-4f);
        assertEquals(1.0f, uhd.factor(), 1e-4f);
        assertTrue(uhd.isIdentity());

        // 720p -> 720 / 540 = 1.333 -> clamped to MIN (1.5)
        var hd = MenuScale.resolve(1280, 720, 2, MenuScale.AUTO, false);
        assertEquals(1.5f, hd.menuScale(), 1e-4f);
    }

    @Test void changingMinecraftGuiScaleNeverResizesAuroraWindow() {
        var gui2 = MenuScale.resolve(1920, 1080, 2, MenuScale.AUTO, false);
        var gui4 = MenuScale.resolve(1920, 1080, 4, MenuScale.AUTO, false);
        assertEquals(gui2.menuScale(), gui4.menuScale(), 1e-4f);
        assertEquals(gui2.auroraWidth(), gui4.auroraWidth());
        assertEquals(gui2.auroraHeight(), gui4.auroraHeight());
        assertEquals(1.0f, gui2.factor(), 1e-4f);
        assertEquals(0.5f, gui4.factor(), 1e-4f);
    }

    @Test void fitBeforeReflowLowersScaleBeforeShrinkingWindow() {
        // 1920x1080 can fit 484x332 at most at 1080/332 = 3.253 -> 3.25.
        // Asking for 4.0 drops to 3.25 so the 460x308 window still fits without shrinking.
        var space = MenuScale.resolve(1920, 1080, 3, 4.0f, false);
        assertEquals(3.25f, space.menuScale(), 1e-4f);
        var window = UiDensity.window(space.auroraWidth(), space.auroraHeight());
        assertEquals(UiDensity.WINDOW_WIDTH, window.width());
        assertEquals(UiDensity.WINDOW_HEIGHT, window.height());

        // Tiny window where even 1.5 cannot fit 484x332 stays at 1.5 and lets UiDensity shrink.
        var tiny = MenuScale.resolve(640, 420, 2, 3.0f, false);
        assertEquals(1.5f, tiny.menuScale(), 1e-4f);
        var shrunk = UiDensity.window(tiny.auroraWidth(), tiny.auroraHeight());
        assertTrue(shrunk.width() < UiDensity.WINDOW_WIDTH || shrunk.height() < UiDensity.WINDOW_HEIGHT);
    }

    @Test void smallSdfTextKeepsSubunitMetricsAndBitmapFallbackStaysNative() {
        for (int gui = 1; gui <= 6; gui++) {
            assertEquals(Math.max(3, gui), AuroraFontQuality.rasterScale(gui, true));
            assertEquals(gui, AuroraFontQuality.rasterScale(gui, false));
        }
    }

    @Test void bitmapTextRoundsDownToWholeNumbers() {
        // 1440p Auto is 2.75 for SDF, floors to 2.0 for bitmap text.
        var qhdBitmap = MenuScale.resolve(2560, 1440, 3, MenuScale.AUTO, true);
        assertEquals(2.0f, qhdBitmap.menuScale(), 1e-4f);

        // Explicit 1.5 floors to 1.0 (at least 1).
        var minBitmap = MenuScale.resolve(1920, 1080, 2, 1.5f, true);
        assertEquals(1.0f, minBitmap.menuScale(), 1e-4f);
    }

    @Test void conversionsRoundTripAndFormatCleanly() {
        var space = MenuScale.resolve(2560, 1440, 4, 2.75f, false);
        assertEquals(100.0, space.toGui(space.toAurora(100.0)), 1e-6);
        assertEquals(11, space.scaleKey());
        assertEquals("Auto", MenuScale.formatConfigured(0f));
        assertEquals("2×", MenuScale.formatConfigured(2.0f));
        assertEquals("2.5×", MenuScale.formatConfigured(2.5f));
        assertEquals("2.75×", MenuScale.formatConfigured(2.75f));
    }

    @Test void settingsAreMachineScopedAndDefaultCorrectly() {
        AuroraConfig fresh = new AuroraConfig();
        assertEquals(MenuScale.AUTO, fresh.menuScale);
        assertEquals(AuroraConfig.TextSize.DEFAULT, fresh.textSize);
        assertFalse(ProfileFieldSet.isProfileScoped("menuScale"));
        assertFalse(ProfileFieldSet.isProfileScoped("textSize"));
    }
}
