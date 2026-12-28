package com.aurora.client.feature;

import com.aurora.client.SourceTree;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ShieldCooldownTest {
    private static final int READY = 0x2000FF00;
    private static final int DISABLED = 0xA0FF0000;

    @Test void fadesColorAndOpacityOrWaitsForTheLastTick() {
        assertEquals(DISABLED, ShieldCooldown.color(READY, DISABLED, true, 1));
        assertEquals(0x60FFFF00, ShieldCooldown.color(READY, DISABLED, true, .5f));
        assertEquals(0x80000000, ShieldCooldown.color(0, 0xff000000, true, .5f));
        assertEquals(0xff606060, ShieldCooldown.color(0xff404040, 0xff808080, true, .5f));
        assertEquals(DISABLED, ShieldCooldown.color(READY, DISABLED, false, .001f));
        for (boolean fade : new boolean[]{true, false}) {
            assertEquals(READY, ShieldCooldown.color(READY, DISABLED, fade, 0));
        }
    }

    @Test void remoteEstimateExpiresAndRejectsAmbiguousSounds() {
        assertEquals(1f, ShieldCooldown.estimate(0, 0));
        assertEquals(.495f, ShieldCooldown.estimate(50, .5f), .00001f);
        assertEquals(0f, ShieldCooldown.estimate(100, 0));
        assertEquals(0f, ShieldCooldown.estimate(-1, 0));
        assertFalse(ShieldCooldown.laterBlock(0));
        assertFalse(ShieldCooldown.laterBlock(1));
        assertTrue(ShieldCooldown.laterBlock(20));
        assertTrue(ShieldCooldown.clearMatch(.04, 1));
        assertTrue(ShieldCooldown.clearMatch(1, Double.POSITIVE_INFINITY));
        assertFalse(ShieldCooldown.clearMatch(4, Double.POSITIVE_INFINITY));
        assertFalse(ShieldCooldown.clearMatch(.04, .09));
    }

    @Test void masksProtectTheBannerAndKeepTheRimAndHandleAtPickerOpacity() throws Exception {
        for (String name : new String[]{"rim", "banner", "banner_rim"}) {
            var image = ImageIO.read(SourceTree.resolve(
                    "adapters/shared/src/client/resources/assets/aurora/textures/shield/" + name + ".png").toFile());
            assertEquals(64, image.getWidth());
            assertEquals(64, image.getHeight());
            for (int y = 0; y < 64; y++) {
                for (int x = 0; x < 64; x++) {
                    boolean front = x >= 2 && x < 12 && y >= 2 && y < 22;
                    boolean back = x >= 15 && x < 25 && y >= 2 && y < 22;
                    int expected = front && name.startsWith("banner") ? 0
                            : (front || back) && name.endsWith("rim") ? 128 : 255;
                    assertEquals(expected, image.getRGB(x, y) >>> 24);
                }
            }
        }
    }
}
