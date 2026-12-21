package com.aurora.client.util;

import org.junit.jupiter.api.Test;

import static com.aurora.client.util.PlayerPose.Meal.*;
import static org.junit.jupiter.api.Assertions.*;

class PlayerPoseTest {
    @Test void bitesAndSipsHaveDifferentCadencesAndSmoothContact() {
        assertEquals(0f, BITE.contact(4, false));
        assertEquals(0.5f, BITE.contact(6, false), 1e-5);
        assertEquals(1f, BITE.contact(8, false));
        assertEquals(0f, BITE.contact(12, false));
        assertEquals(0f, SIP.contact(5, false));
        assertEquals(1f, SIP.contact(10, false));
        assertEquals(0.5f, BOWL.contact(7.5f, false), 1e-5);
        assertTrue(BITE.headPitch(1) > 0 && SIP.headPitch(1) < 0);
        assertTrue(BOWL.armPitch(1, 0) > SIP.armPitch(1, 0));
        for (var meal : PlayerPose.Meal.values()) {
            assertEquals(meal.contact(0, true), meal.contact(7, true));
            assertTrue(meal.wristDegrees(1) > meal.wristDegrees(0));
            assertEquals(meal.armPitch(1, 0.7f), meal.armPitch(1, 2));
        }
    }

    @Test void brushCrossesAtDustTicksAndHornSettlesAfterTheLift() {
        assertEquals(1f, PlayerPose.brushSweep(2.5f), 1e-5);
        assertEquals(-1f, PlayerPose.brushSweep(7.5f), 1e-5);
        for (int tick = 5; tick <= 195; tick += 10) assertEquals(0f, PlayerPose.brushSweep(tick), 1e-5);
        assertEquals(0f, PlayerPose.hornLift(0));
        assertTrue(PlayerPose.hornLift(6) > 1);
        assertEquals(1f, PlayerPose.hornLift(15), 1e-5);
    }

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
