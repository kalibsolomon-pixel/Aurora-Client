package com.aurora.client.config;

import org.junit.jupiter.api.Test;

import static com.aurora.client.config.AnimationPreset.*;
import static org.junit.jupiter.api.Assertions.*;

class AnimationPresetTest {
    @Test void classicTiltOverridesVanillaOnlyWhileBothSwitchesAreOn() {
        AuroraConfig config = new AuroraConfig();
        CLASSIC_PVP.apply(config, false);
        assertEquals(1.0, config.effectiveDamageTiltStrength(0.0));
        config.damageTiltStrength = 0.5;
        assertEquals(0.5, config.effectiveDamageTiltStrength(0.4));
        config.damageTiltStrength = 0;
        assertEquals(0.0, config.effectiveDamageTiltStrength(1.0));
        config.smoothAnimationsEnabled = false;
        assertEquals(0.4, config.effectiveDamageTiltStrength(0.4));
        VANILLA.apply(config, false);
        assertEquals(0.4, config.effectiveDamageTiltStrength(0.4));
    }

    @Test void factoryMatchesVanillaAndRecipesRoundTrip() {
        AuroraConfig config = new AuroraConfig();
        assertEquals(VANILLA, AnimationPreset.current(config, false));
        assertFalse(config.animDetailedConsume || config.animBrush || config.animGoatHorn);
        assertFalse(config.animFirstPersonBrush || config.animFirstPersonGoatHorn);
        config.perfDebugEntryCache = false;
        for (var preset : new AnimationPreset[]{IMMERSIVE, CLASSIC_PVP, VANILLA}) {
            preset.apply(config, false);
            assertEquals(preset, AnimationPreset.current(config, false));
            assertEquals(preset == IMMERSIVE, config.animArchery && config.animMapReading
                    && config.animRowing && config.animLadder && config.animGlide && config.animSprint && config.animSwim);
            assertEquals(preset == CLASSIC_PVP, config.animClassicSneak);
            assertEquals(preset == IMMERSIVE, config.animDetailedConsume);
            assertEquals(preset == IMMERSIVE, config.animBrush);
            assertEquals(preset == IMMERSIVE, config.animGoatHorn);
            assertEquals(preset == IMMERSIVE, config.animFirstPersonBrush);
            assertEquals(preset == IMMERSIVE, config.animFirstPersonGoatHorn);
            assertEquals(preset == IMMERSIVE, config.animEatStyle == AuroraConfig.EatStyle.DETAILED);
            assertEquals(preset == CLASSIC_PVP, config.animEatStyle == AuroraConfig.EatStyle.COMPACT);
            assertEquals(preset == CLASSIC_PVP, config.swingStyle == AuroraConfig.SwingStyle.LEGACY_1_8);
            assertFalse(config.perfDebugEntryCache);
            config.animHandSway = 0.33;
            assertEquals(CUSTOM, AnimationPreset.current(config, false));
        }
    }

    @Test void externallyManagedPosesSurvivePresetChanges() {
        AuroraConfig config = new AuroraConfig();
        config.animRowing = config.animCrawl = config.animGoatHorn = true;
        IMMERSIVE.apply(config, true);
        assertTrue(config.animFirstPersonBrush && config.animFirstPersonGoatHorn);
        assertEquals(AuroraConfig.EatStyle.DETAILED, config.animEatStyle);
        assertFalse(config.animDetailedConsume || config.animBrush);
        assertFalse(config.animGlide || config.animSprint || config.animSwim);
        assertFalse(config.animArchery || config.animMapReading || config.animLadder || config.animConsumePose);
        assertEquals(IMMERSIVE, AnimationPreset.current(config, true));
        assertEquals(CUSTOM, AnimationPreset.current(config, false));
        VANILLA.apply(config, true);
        assertFalse(config.animFirstPersonBrush || config.animFirstPersonGoatHorn);
        assertEquals(AuroraConfig.EatStyle.VANILLA, config.animEatStyle);
        assertTrue(config.animRowing && config.animCrawl);
        assertTrue(config.animGoatHorn);
    }

    @Test void savedEatingPoseKeepsItsOriginalMotionUntilDetailedIsSelected() {
        AuroraConfig config = new com.google.gson.Gson().fromJson("{\"animConsumePose\":true}", AuroraConfig.class);
        assertTrue(config.animConsumePose);
        assertFalse(config.animDetailedConsume);
        IMMERSIVE.apply(config, false);
        config.animDetailedConsume = false;
        assertEquals(CUSTOM, AnimationPreset.current(config, false));
        assertEquals(IMMERSIVE, AnimationPreset.current(config, true));
        config.animFirstPersonBrush = false;
        assertEquals(CUSTOM, AnimationPreset.current(config, true));
    }
}
