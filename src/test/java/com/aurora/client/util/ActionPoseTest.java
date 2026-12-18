package com.aurora.client.util;

import org.junit.jupiter.api.Test;

import static com.aurora.client.util.ActionPose.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class ActionPoseTest {
    @Test void blendsOncePerTickAndReleasesBeforeChangingHandsOrActions() {
        var pose = new ActionPose();
        pose.update(BOW, 1, false, true, 0, 0, false);
        pose.update(BOW, 3, false, true, 2, 0, false);
        pose.update(BOW, 3, false, true, 2, 0, false);
        assertEquals(0.5f, pose.weight);
        pose.update(BOW, 5, false, true, 4, 0, false);
        assertEquals(1, pose.weight);
        pose.update(MAP, 6, true, false, 0, 0, false);
        assertEquals(BOW, pose.action);
        assertFalse(pose.left);
        assertEquals(2f / 3, pose.weight, 0.001);
        pose.update(MAP, 8, true, false, 0, 0, false);
        assertEquals(MAP, pose.action);
        assertTrue(pose.left);
        assertEquals(0, pose.weight);
        pose.update(MAP, 12, true, false, 0, 0, false);
        pose.update(IDLE, 15, false, false, 0, 0, false);
        assertEquals(0, pose.weight);
        assertEquals(IDLE, pose.action);
    }

    @Test void reducedMotionSnapsAndDeferredSamplesStayIndependent() {
        var pose = new ActionPose();
        pose.update(ROW, 20, false, true, 0.2f, 0.7f, true);
        var extracted = new ActionPose();
        extracted.copyFrom(pose);
        pose.update(LADDER, 21, false, true, 1, 1, true);
        assertEquals(LADDER, pose.action);
        assertEquals(ROW, extracted.action);
        assertEquals(0.2f, extracted.phase);
        assertEquals(0.7f, extracted.otherPhase);
        assertEquals(1, extracted.weight);
        pose.update(LADDER, 45, false, true, 0, 0, false);
        assertEquals(0, pose.weight);
    }
}
