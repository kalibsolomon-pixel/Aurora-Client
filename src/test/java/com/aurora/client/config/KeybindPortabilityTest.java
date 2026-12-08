package com.aurora.client.config;

import com.aurora.client.util.KeyCombo;
import org.junit.jupiter.api.Test;

import static com.aurora.client.config.KeybindPortability.Support.*;
import static org.junit.jupiter.api.Assertions.*;

class KeybindPortabilityTest {
    @Test
    void recognizesSharedPhysicalKeysAndCombinations() {
        for (int scan : new int[]{4, 41, 79, 115, 224, 229, 230}) {
            assertEquals(PORTABLE, KeybindPortability.check(scan));
            assertEquals(PORTABLE, KeybindPortability.check(KeyCombo.of(scan, KeyCombo.MODIFIER_MASK)));
        }
    }

    @Test
    void findsSdlOnlyKeysEvenWithModifiers() {
        for (int scan : new int[]{99, 129, 135, 176, 271, 290}) {
            assertEquals(SDL_ONLY, KeybindPortability.check(KeyCombo.of(scan, KeyCombo.CTRL | KeyCombo.SHIFT)));
            assertEquals(-1, KeyboardCodes.toGlfw(scan));
        }
        assertTrue(SDL_ONLY.warning().contains("26.1.2 and 26.2"));
    }

    @Test
    void distinguishesUnboundFromUnknownReservedAndInvalidCodes() {
        assertEquals(UNBOUND, KeybindPortability.check(KeyCombo.UNBOUND));
        assertNull(UNBOUND.warning());
        for (int scan : new int[]{0, 3, 130, 165, 222, 232, 291, 400, 511, 512, 65535}) {
            assertEquals(UNSUPPORTED, KeybindPortability.check(KeyCombo.of(scan, KeyCombo.ALT)), "scancode " + scan);
        }
    }

    @Test
    void agreesWithTheGlfwTranslationForEveryMappedScancode() {
        for (int glfw = 0; glfw <= 348; glfw++) {
            int scan = KeybindMigrator.fromGlfw(glfw);
            if (scan < 0) continue;
            assertEquals(glfw, KeyboardCodes.toGlfw(scan));
            assertEquals(PORTABLE, KeybindPortability.check(scan), "GLFW key " + glfw);
        }
    }
}
