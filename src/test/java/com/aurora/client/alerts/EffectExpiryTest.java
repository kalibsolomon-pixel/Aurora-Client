package com.aurora.client.alerts;

import com.aurora.client.hud.HudAnchor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EffectExpiryTest {
    private final EffectExpiry expiry = new EffectExpiry();

    @Test void alertBeginsAtTheThresholdAndCountsThroughTheLastTick() {
        assertFalse(expiry.observe("speed", "Speed", 61, 3));
        assertTrue(expiry.finishTick().isEmpty());
        assertTrue(expiry.observe("speed", "Speed", 60, 3));
        var displayed = expiry.finishTick();
        assertEquals(3, displayed.getFirst().secondsLeft());
        assertFalse(expiry.observe("speed", "Speed", 59, 3));
        assertSame(displayed, expiry.finishTick());
        for (int ticks = 58; ticks > 0; ticks--) {
            assertFalse(expiry.observe("speed", "Speed", ticks, 3));
            assertEquals((ticks + 19) / 20, expiry.finishTick().getFirst().secondsLeft());
        }
        assertFalse(expiry.observe("speed", "Speed", 0, 3));
        assertTrue(expiry.finishTick().isEmpty());
        assertFalse(expiry.observe("speed", "Speed", -1, 3));
        assertEquals(107374183, EffectExpiry.secondsLeft(Integer.MAX_VALUE));
    }

    @Test void refreshedRemovedAndResetEffectsCanAlertAgain() {
        assertTrue(expiry.observe("haste", "Haste", 40, 2));
        expiry.finishTick();
        assertFalse(expiry.observe("haste", "Haste", 80, 2));
        assertTrue(expiry.finishTick().isEmpty());
        assertTrue(expiry.observe("haste", "Haste", 40, 2));
        expiry.finishTick();
        assertTrue(expiry.finishTick().isEmpty());
        assertTrue(expiry.observe("haste", "Haste", 40, 2));
        expiry.finishTick();
        expiry.clear();
        assertTrue(expiry.observe("haste", "Haste", 40, 2));
    }

    @Test void soonestExpiryComesFirstWithStableTies() {
        expiry.observe("speed", "Speed", 20, 3);
        expiry.observe("strength", "Strength", 42, 3);
        expiry.observe("haste", "Haste", 20, 3);
        assertEquals(List.of("haste", "speed", "strength"),
                expiry.finishTick().stream().map(EffectExpiry.Row::id).toList());
    }

    @Test void crowdedDisplayWrapsInsideTheScaledSpaceAndLeavesRoomForKeys() {
        int w = EffectAlertLayout.availableWidth(HudAnchor.MIDDLE_LEFT, 427, 4);
        int h = EffectAlertLayout.availableHeight(HudAnchor.MIDDLE_LEFT, 240, 40, 126);
        assertEquals(68, h);
        var small = EffectAlertLayout.fit(11, 240, w, h);
        assertEquals(11, small.visible());
        assertEquals(3, small.columns());
        assertTrue(small.width() <= w && small.height() <= h);
        var large = EffectAlertLayout.fit(11, 90, 636, 278);
        assertEquals(1, large.columns());
        assertEquals(242, large.height());
        var zoom = EffectAlertLayout.fit(11, 90, w / 2, h / 2);
        assertEquals(6, zoom.visible());
        assertTrue(zoom.width() * 2 <= w && zoom.height() * 2 <= h);
        assertEquals(96, EffectAlertLayout.availableWidth(HudAnchor.BOTTOM_RIGHT, 100, -4));
        assertEquals(92, EffectAlertLayout.availableHeight(HudAnchor.BOTTOM_RIGHT, 100, -8, 0));
        assertEquals(60, EffectAlertLayout.availableWidth(HudAnchor.CENTER, 100, 20));
    }
}
