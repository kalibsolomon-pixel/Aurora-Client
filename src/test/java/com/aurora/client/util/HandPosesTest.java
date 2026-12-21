package com.aurora.client.util;

import com.aurora.client.config.AnimationPreset;
import com.aurora.client.config.AuroraConfig;
import net.minecraft.world.item.ItemUseAnimation;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static com.aurora.client.util.PlayerPose.Meal.*;
import static net.minecraft.world.item.ItemUseAnimation.*;
import static org.junit.jupiter.api.Assertions.*;

class HandPosesTest {
    private static final class Pose implements HandPoses.PoseSink {
        float x, y, z, pitch, yaw, roll;
        int calls;

        public void translate(float x, float y, float z) {
            if (calls++ == 0) {
                this.x = x;
                this.y = y;
                this.z = z;
            }
        }
        public void rotateX(float angle) { pitch = angle; }
        public void rotateY(float angle) { yaw = angle; }
        public void rotateZ(float angle) { roll = angle; }
    }

    @Test void onlySelectedActiveUsesReplaceTheVanillaTransform() {
        var cfg = new AuroraConfig();
        var selected = EnumSet.of(EAT, DRINK, BRUSH, TOOT_HORN);
        for (var use : ItemUseAnimation.values()) assertFalse(ItemUsePose.customFirstPerson(cfg, use));
        AnimationPreset.IMMERSIVE.apply(cfg, true);
        for (var use : ItemUseAnimation.values())
            assertEquals(selected.contains(use), ItemUsePose.customFirstPerson(cfg, use), use.name());
        cfg.animFirstPersonBrush = false;
        assertFalse(ItemUsePose.customFirstPerson(cfg, BRUSH));
        assertTrue(ItemUsePose.customFirstPerson(cfg, TOOT_HORN));
        cfg.smoothAnimationsEnabled = false;
        for (var use : selected) assertFalse(ItemUsePose.customFirstPerson(cfg, use));
    }

    @Test void biteLiftsFoodInwardAndUpBeforeDrawingBack() {
        var away = new Pose();
        var bite = new Pose();
        HandPoses.meal(away, BITE, 4, 28, 1, false);
        HandPoses.meal(bite, BITE, 8, 24, 1, false);
        assertTrue(bite.x < away.x && bite.y > away.y + 0.1f);
        assertTrue(bite.z > away.z);
        assertTrue(Math.abs(bite.roll - away.roll) < 10);
    }

    @Test void compactEatNeverKicksBackBeforeTheFirstUseTick() {
        var start = new Pose();
        HandPoses.compactEat(start, 32.75f, 32, 1);
        assertEquals(0, start.x);
        assertEquals(0, start.yaw);
    }

    @Test void mealsHaveDistinctTiltsAndMirrorAroundTheActiveHand() {
        var tilts = new java.util.HashSet<Float>();
        for (var meal : PlayerPose.Meal.values()) {
            var right = new Pose();
            var left = new Pose();
            HandPoses.meal(right, meal, 10, 22, 1, false);
            HandPoses.meal(left, meal, 10, 22, -1, false);
            assertEquals(-right.x, left.x);
            assertEquals(right.y, left.y);
            assertEquals(right.z, left.z);
            assertEquals(right.pitch, left.pitch);
            assertEquals(-right.roll, left.roll);
            assertEquals(-right.yaw, left.yaw);
            assertTrue(tilts.add(right.roll));
        }
    }

    @Test void useStartsAndEndsAtRestAndReducedMotionSteadiesTheStroke() {
        var rest = new Pose();
        for (float ticks : new float[]{0, 20}) {
            HandPoses.meal(rest, BITE, ticks, 20 - ticks, 1, false);
            HandPoses.brush(rest, ticks, 20 - ticks, 1, false);
            HandPoses.horn(rest, ticks, 20 - ticks, 1, false);
        }
        assertEquals(0, rest.calls);
        var outward = new Pose();
        var inward = new Pose();
        HandPoses.brush(outward, 12.5f, 100, 1, false);
        HandPoses.brush(inward, 17.5f, 100, 1, false);
        assertNotEquals(outward.roll, inward.roll);
        HandPoses.brush(outward, 12.5f, 100, 1, true);
        HandPoses.brush(inward, 17.5f, 100, 1, true);
        assertEquals(outward.roll, inward.roll);
    }
}
