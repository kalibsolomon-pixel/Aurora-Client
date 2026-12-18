package com.aurora.client.screen.setting;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase B ColorSetting rollout: the row-level canonical contract —
 * canonical-by-construction, the swatch-trigger open/close state machine
 * (which never writes the value), disabled rejection, the Escape adapter,
 * control existence, and the close lifecycle. The semantic feedback adapter and
 * picker drags touch the live Minecraft instance / config save — those are
 * runtime-verified by the DevPilot harness.
 */
class ColorSettingPilotTest {

    // ColorSetting assigns the swatch rect in render(); unrendered (headless)
    // it keeps the field defaults — swatch at (0, 0), the UiDensity square
    // (14x14). Clicks target THAT rect: inside = (7, 7), outside = (100, 20).
    private static final int ROW_X = 0, ROW_Y = 0, ROW_W = 320;
    private static final double IN_X = 7, IN_Y = 7;
    private static final double OUT_X = 100, OUT_Y = 20;

    private static ColorSetting row(AtomicReference<Integer> v, AtomicInteger writes) {
        v.set(0xFF30A5FF);
        return new ColorSetting("Pilot", v::get, c -> {
            writes.incrementAndGet();
            v.set(c);
        });
    }

    @Test
    void constructionIsCanonicalByDefaultWithNoOptInEscape() {
        AtomicReference<Integer> v = new AtomicReference<>();
        AtomicInteger writes = new AtomicInteger();
        ColorSetting row = row(v, writes);
        var sw = (com.aurora.client.ui.component.ColorSwatch) field(row, "swatch");
        assertTrue(sw.canonical(), "every ColorSetting row is canonical by construction");
        // The pilot's opt-in mechanism is retired with the flag (the Enum
        // seam). Reintroducing an opt-in seam is a deliberate decision that
        // must update this pin.
        assertThrows(NoSuchMethodException.class,
                () -> ColorSetting.class.getMethod("canonicalStates"),
                "canonicalStates() was the pilot's isolation mechanism — the rollout removed it");
    }

    @Test
    void swatchClickTogglesTheEditorExactlyOnceAndNeverWritesTheValue() {
        AtomicReference<Integer> v = new AtomicReference<>();
        AtomicInteger writes = new AtomicInteger();
        ColorSetting row = row(v, writes);

        assertFalse(row.mouseClicked(OUT_X, OUT_Y, com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, ROW_X, ROW_Y, ROW_W)); // outside the swatch
        assertTrue(row.mouseClicked(IN_X, IN_Y, com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, ROW_X, ROW_Y, ROW_W));
        assertTrue((boolean) field(row, "expanded"), "first click opens the editor");
        assertTrue(row.mouseClicked(IN_X, IN_Y, com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, ROW_X, ROW_Y, ROW_W));
        assertFalse((boolean) field(row, "expanded"), "second click closes it");
        assertEquals(0, writes.get(), "opening/closing never writes the color value");
        assertEquals(0xFF30A5FF, v.get());

        // Right-click never opens.
        assertFalse(row.mouseClicked(IN_X, IN_Y, 3, ROW_X, ROW_Y, ROW_W));
        assertFalse((boolean) field(row, "expanded"));
    }

    @Test
    void disabledRejectsOpenAndKeyboardAndKeepsTheValue() {
        AtomicReference<Integer> v = new AtomicReference<>();
        AtomicInteger writes = new AtomicInteger();
        ColorSetting row = row(v, writes);
        row.disabled(() -> true);
        assertFalse(row.mouseClicked(IN_X, IN_Y, com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, ROW_X, ROW_Y, ROW_W));
        assertFalse((boolean) field(row, "expanded"), "a disabled color row must not open");
        assertFalse(row.onKeyPress(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0));
        assertEquals(0, writes.get());

        row.disabled(() -> false);
        assertTrue(row.mouseClicked(IN_X, IN_Y, com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, ROW_X, ROW_Y, ROW_W));
        assertTrue((boolean) field(row, "expanded"));
    }

    @Test
    void escapeCollapsesAnExpandedPickerButFallsThroughWhenCollapsed() {
        AtomicReference<Integer> v = new AtomicReference<>();
        AtomicInteger writes = new AtomicInteger();
        ColorSetting row = row(v, writes);
        assertFalse(row.onKeyPress(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0),
                "collapsed Escape is the screen's, not the picker's");

        row.mouseClicked(IN_X, IN_Y, com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, ROW_X, ROW_Y, ROW_W);
        assertTrue(row.onKeyPress(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0),
                "Escape while expanded belongs to the picker");
        assertFalse((boolean) field(row, "expanded"));
        assertEquals(0, writes.get(), "dismissal never writes the value");
    }

    @Test
    void semanticControlExistsByDefaultAndMirrorsTheEnabledGate() {
        AtomicReference<Integer> v = new AtomicReference<>();
        AtomicInteger writes = new AtomicInteger();
        ColorSetting row = row(v, writes);
        var control = row.interactionControl();
        assertNotNull(control,
                "the semantic adapter is the default — every host that asks gets it");
        assertTrue(control.action().enabled());
        row.disabled(() -> true);
        assertFalse(control.action().enabled(),
                "the disabled gate must be the authoritative activation gate");
    }

    @Test
    void detailScreenCloseResetsCanonicalTransientState() {
        AtomicReference<Integer> v = new AtomicReference<>();
        AtomicInteger writes = new AtomicInteger();
        ColorSetting row = row(v, writes);
        row.mouseClicked(IN_X, IN_Y, com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, ROW_X, ROW_Y, ROW_W);
        row.onDetailScreenClose();
        assertFalse((boolean) field(row, "expanded"),
                "no stale expanded state or registry focus across screen opens");
    }

    @Test void editorUsesTheFullBandBesideTheSwatchAtEveryScrollPosition() {
        var band = new com.aurora.client.ui.util.ClipBand(103, 147, 412, 216);
        for (boolean opaque : new boolean[]{true, false}) {
            ColorSetting row = row(new AtomicReference<>(), new AtomicInteger());
            if (opaque) row.opaqueOnly();
            for (int y = band.y - 15; y < band.yEnd(); y++) {
                assertTrue(row.layoutEditor(band, 491, y));
                assertEquals(ColorSetting.editorHeight(), field(row, "editorHeight"));
                int x = (int) field(row, "editorX"), top = (int) field(row, "editorY");
                assertTrue(band.contains(x, top));
                assertTrue(x + (int) field(row, "editorWidth") <= 491);
                assertTrue(top + ColorSetting.editorHeight() <= band.yEnd());
            }
        }
    }

    @Test void pairedAndNarrowRowsLeaveTheTriggerAccessible() {
        ColorSetting row = row(new AtomicReference<>(), new AtomicInteger());
        for (int width : new int[]{120, 210, 320, 412}) {
            for (int height : new int[]{108, 176, 216}) {
                var band = new com.aurora.client.ui.util.ClipBand(0, 0, width, height);
                for (int x : new int[]{8, width / 2 - 8, width - 24}) {
                    for (int y : new int[]{0, height / 2 - 8, height - 16}) {
                        if (!row.layoutEditor(band, x, y)) {
                            assertTrue(width < 210 && height <= 108);
                            continue;
                        }
                        int left = (int) field(row, "editorX"), top = (int) field(row, "editorY");
                        int right = left + (int) field(row, "editorWidth");
                        int bottom = top + (int) field(row, "editorHeight");
                        assertTrue(band.contains(left, top) && band.contains(right - 1, bottom - 1));
                        assertTrue(right <= x || left >= x + 16 || bottom <= y || top >= y + 16);
                    }
                }
            }
        }
    }

    private static Object field(Object target, String name) {
        try {
            var f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
