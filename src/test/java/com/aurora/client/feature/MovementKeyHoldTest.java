package com.aurora.client.feature;

import org.junit.jupiter.api.Test;

import static com.aurora.client.feature.MovementKeyHold.Step.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MovementKeyHoldTest {
    private final MovementKeyHold hold = new MovementKeyHold();

    @Test void holdModeLetsGoExactlyOnce() {
        assertEquals(PRESS, hold.tick(true, false, false, false));
        assertEquals(IDLE, hold.tick(true, true, false, false));
        assertEquals(RELEASE, hold.tick(false, true, false, false));
        assertEquals(IDLE, hold.tick(false, true, false, false));
    }

    @Test void toggleModePressesOncePerTransitionEvenWhileHeld() {
        assertEquals(PRESS, hold.tick(true, false, true, false));
        for (int tick = 0; tick < 100; tick++) assertEquals(IDLE, hold.tick(true, true, true, false));
        assertEquals(PRESS, hold.tick(false, true, true, false));
        assertEquals(IDLE, hold.tick(false, false, true, false));
    }

    @Test void leavesAnExistingVanillaToggleAlone() {
        assertEquals(IDLE, hold.tick(true, true, true, false));
        assertEquals(IDLE, hold.tick(false, true, true, false));
    }

    @Test void disableInSettingsWaitsForVanillaToRestoreKeysOnClose() {
        assertEquals(PRESS, hold.tick(true, false, true, false));
        assertEquals(IDLE, hold.tick(true, false, true, true));
        assertEquals(IDLE, hold.tick(false, false, true, true));
        assertEquals(PRESS, hold.tick(false, true, true, false));
    }

    @Test void lostMappingIsReassertedOnlyWhileRequested() {
        assertEquals(PRESS, hold.tick(true, false, true, false));
        assertEquals(PRESS, hold.tick(true, false, true, false));
        assertEquals(IDLE, hold.tick(false, false, true, false));
        assertEquals(IDLE, hold.tick(false, true, true, false));
    }
}
