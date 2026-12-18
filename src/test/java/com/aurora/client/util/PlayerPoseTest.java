package com.aurora.client.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayerPoseTest {
    @Test void liftAndSwimmingTransitionsStayBoundedAndTakeTheShortArc() {
        assertEquals(0f, PlayerPose.ease(-1f));
        assertEquals(0.5f, PlayerPose.ease(0.5f));
        assertEquals(1f, PlayerPose.ease(2f));
        assertEquals(3f, PlayerPose.blend(3f, -3f, 0f));
        assertEquals(Math.PI, PlayerPose.blend(3f, -3f, 0.5f), 1e-6);
    }

    @Test void shieldAddsOnlyTheTurnBeyondVanillaAndCapsExtremeYaw() {
        assertEquals(0f, PlayerPose.shieldTurn(0.5f));
        assertEquals(Math.PI / 6, PlayerPose.shieldTurn((float) Math.PI / 3), 1e-6);
        assertEquals(-PlayerPose.shieldTurn(1f), PlayerPose.shieldTurn(-1f));
        assertEquals(PlayerPose.shieldTurn(1.22f), PlayerPose.shieldTurn(3f));
    }

    @Test void crawlStopsAtRestAndAlternatesWithDistance() {
        assertEquals(0f, PlayerPose.stride(2f, 0f));
        float halfCycle = (float) Math.PI / 0.67f;
        assertEquals(1f, PlayerPose.stride(halfCycle / 2, 1f), 1e-6);
        assertEquals(-1f, PlayerPose.stride(1.5f * halfCycle, 1f), 1e-6);
    }

    @Test void drinkingLiftsHigherThanEatingAndHeadPitchIsLimited() {
        assertTrue(PlayerPose.consumePitch(8f, 0f, true) < PlayerPose.consumePitch(8f, 0f, false));
        assertEquals(PlayerPose.consumePitch(4f, 0.7f, false), PlayerPose.consumePitch(4f, 2f, false));
        assertNotEquals(PlayerPose.consumePitch(4f, 0f, false), PlayerPose.consumePitch(6f, 0f, false));
    }
}
