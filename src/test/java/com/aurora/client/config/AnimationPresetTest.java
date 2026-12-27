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

    @Test void flippingAnyPresetFieldReturnsCustom() {
        java.util.List<java.util.function.Consumer<AuroraConfig>> coreMutations = java.util.List.of(
                c -> c.smoothAnimationsEnabled = false,
                c -> c.damageTiltStrength = 0.5,
                c -> c.hotbarBounceEnabled = true,
                c -> c.swingAnimationCurve = c.swingAnimationCurve == AuroraConfig.AnimationCurve.SINE
                        ? AuroraConfig.AnimationCurve.LINEAR : AuroraConfig.AnimationCurve.SINE,
                c -> c.swingStyle = c.swingStyle == AuroraConfig.SwingStyle.LEGACY_1_8
                        ? AuroraConfig.SwingStyle.VANILLA : AuroraConfig.SwingStyle.LEGACY_1_8,
                c -> c.animHandSway = 0.75,
                c -> c.animEatStyle = c.animEatStyle == AuroraConfig.EatStyle.DETAILED
                        ? AuroraConfig.EatStyle.VANILLA : AuroraConfig.EatStyle.DETAILED,
                c -> c.animFirstPersonBrush = !c.animFirstPersonBrush,
                c -> c.animFirstPersonGoatHorn = !c.animFirstPersonGoatHorn,
                c -> c.animBlockStyle = c.animBlockStyle == AuroraConfig.BlockStyle.CLASSIC
                        ? AuroraConfig.BlockStyle.VANILLA : AuroraConfig.BlockStyle.CLASSIC,
                c -> c.animBlockHitSwing = !c.animBlockHitSwing,
                c -> c.animNoUseDip = !c.animNoUseDip,
                c -> c.animNoCooldownDip = !c.animNoCooldownDip,
                c -> c.animReequip = c.animReequip == AuroraConfig.ReequipMode.SLOT_ONLY
                        ? AuroraConfig.ReequipMode.VANILLA : AuroraConfig.ReequipMode.SLOT_ONLY,
                c -> c.animRetroBackwardsWalk = !c.animRetroBackwardsWalk,
                c -> c.animClassicSneak = !c.animClassicSneak,
                c -> c.damageTiltEnabled = !c.damageTiltEnabled,
                c -> c.viewBobAmplitude = 0.75
        );
        java.util.List<java.util.function.Consumer<AuroraConfig>> poseMutations = java.util.List.of(
                c -> c.animConsumePose = !c.animConsumePose,
                c -> c.animShieldTracking = !c.animShieldTracking,
                c -> c.animDetailedConsume = !c.animDetailedConsume,
                c -> c.animBrush = !c.animBrush,
                c -> c.animGoatHorn = !c.animGoatHorn,
                c -> c.animCrawl = !c.animCrawl,
                c -> c.animArchery = !c.animArchery,
                c -> c.animMapReading = !c.animMapReading,
                c -> c.animSprint = !c.animSprint,
                c -> c.animSwim = !c.animSwim,
                c -> c.animGlide = !c.animGlide,
                c -> c.animRowing = !c.animRowing,
                c -> c.animLadder = !c.animLadder
        );
        for (var preset : new AnimationPreset[]{VANILLA, CLASSIC_PVP, IMMERSIVE}) {
            for (boolean external : new boolean[]{false, true}) {
                for (var mutate : coreMutations) {
                    AuroraConfig c = new AuroraConfig();
                    preset.apply(c, external);
                    assertEquals(preset, AnimationPreset.current(c, external));
                    mutate.accept(c);
                    assertEquals(CUSTOM, AnimationPreset.current(c, external));
                }
                for (var mutate : poseMutations) {
                    AuroraConfig c = new AuroraConfig();
                    preset.apply(c, external);
                    mutate.accept(c);
                    assertEquals(external ? preset : CUSTOM, AnimationPreset.current(c, external));
                }
            }
        }
    }
}
