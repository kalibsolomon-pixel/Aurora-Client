package com.aurora.client.config;

import org.junit.jupiter.api.Test;

import static com.aurora.client.config.AnimationPreset.*;
import static org.junit.jupiter.api.Assertions.*;

class AnimationPresetTest {
    @Test void factoryMatchesVanillaAndRecipesRoundTrip() {
        AuroraConfig config = new AuroraConfig();
        assertEquals(VANILLA, AnimationPreset.current(config, false));
        config.perfDebugEntryCache = false;
        for (var preset : new AnimationPreset[]{IMMERSIVE, CLASSIC_PVP, VANILLA}) {
            preset.apply(config, false);
            assertEquals(preset, AnimationPreset.current(config, false));
            assertEquals(preset == IMMERSIVE, config.animArchery && config.animMapReading
                    && config.animRowing && config.animLadder && config.animGlide && config.animSprint && config.animSwim);
            assertEquals(preset == CLASSIC_PVP, config.animClassicSneak);
            assertEquals(preset == CLASSIC_PVP, config.swingStyle == AuroraConfig.SwingStyle.LEGACY_1_8);
            assertFalse(config.perfDebugEntryCache);
            config.animHandSway = 0.33;
            assertEquals(CUSTOM, AnimationPreset.current(config, false));
        }
    }

    @Test void externallyManagedPosesSurvivePresetChanges() {
        AuroraConfig config = new AuroraConfig();
        config.animRowing = config.animCrawl = true;
        IMMERSIVE.apply(config, true);
        assertFalse(config.animGlide || config.animSprint || config.animSwim);
        assertFalse(config.animArchery || config.animMapReading || config.animLadder || config.animConsumePose);
        assertEquals(IMMERSIVE, AnimationPreset.current(config, true));
        assertEquals(CUSTOM, AnimationPreset.current(config, false));
        VANILLA.apply(config, true);
        assertTrue(config.animRowing && config.animCrawl);
    }
}
