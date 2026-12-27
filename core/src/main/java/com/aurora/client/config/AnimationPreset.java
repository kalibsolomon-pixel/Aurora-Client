package com.aurora.client.config;

/** Presets are recipes. A manual edit or a profile switch changes the displayed match immediately. */
public enum AnimationPreset {
    VANILLA("Vanilla"), CLASSIC_PVP("Classic PvP"), IMMERSIVE("Immersive"), CUSTOM("Custom");

    public final String label;
    AnimationPreset(String label) { this.label = label; }

    public void apply(AuroraConfig c, boolean externalPoses) {
        if (this == CUSTOM) return;
        boolean classic = this == CLASSIC_PVP, immersive = this == IMMERSIVE;
        c.smoothAnimationsEnabled = true;
        c.swingAnimationCurve = classic ? AuroraConfig.AnimationCurve.QUARTIC_OUT
                : immersive ? AuroraConfig.AnimationCurve.SINE : AuroraConfig.AnimationCurve.LINEAR;
        c.swingStyle = classic ? AuroraConfig.SwingStyle.LEGACY_1_8 : AuroraConfig.SwingStyle.VANILLA;
        c.animHandSway = classic ? 0.5 : 1;
        c.animEatStyle = classic ? AuroraConfig.EatStyle.COMPACT
                : immersive ? AuroraConfig.EatStyle.DETAILED : AuroraConfig.EatStyle.VANILLA;
        c.animFirstPersonBrush = c.animFirstPersonGoatHorn = immersive;
        c.animBlockStyle = classic ? AuroraConfig.BlockStyle.CLASSIC : AuroraConfig.BlockStyle.VANILLA;
        c.animBlockHitSwing = c.animNoUseDip = c.animNoCooldownDip = classic;
        c.animReequip = classic ? AuroraConfig.ReequipMode.SLOT_ONLY : AuroraConfig.ReequipMode.VANILLA;
        c.animRetroBackwardsWalk = c.animClassicSneak = c.damageTiltEnabled = classic;
        c.damageTiltStrength = 1;
        c.viewBobAmplitude = classic ? 0.5 : 1;
        c.hotbarBounceEnabled = false;
        if (!externalPoses) {
            c.animSprint = c.animSwim = c.animGlide = immersive;
            c.animConsumePose = c.animShieldTracking = c.animCrawl = immersive;
            c.animDetailedConsume = c.animBrush = c.animGoatHorn = immersive;
            c.animArchery = c.animMapReading = c.animRowing = c.animLadder = immersive;
        }
    }

    public static AnimationPreset current(AuroraConfig c, boolean externalPoses) {
        if (!c.smoothAnimationsEnabled || c.damageTiltStrength != 1.0 || c.hotbarBounceEnabled) return CUSTOM;
        if (matches(c, false, false, externalPoses)) return VANILLA;
        if (matches(c, true, false, externalPoses)) return CLASSIC_PVP;
        if (matches(c, false, true, externalPoses)) return IMMERSIVE;
        return CUSTOM;
    }

    private static boolean matches(AuroraConfig c, boolean classic, boolean immersive, boolean external) {
        AuroraConfig.AnimationCurve expectedCurve = classic ? AuroraConfig.AnimationCurve.QUARTIC_OUT
                : immersive ? AuroraConfig.AnimationCurve.SINE : AuroraConfig.AnimationCurve.LINEAR;
        AuroraConfig.SwingStyle expectedSwing = classic ? AuroraConfig.SwingStyle.LEGACY_1_8 : AuroraConfig.SwingStyle.VANILLA;
        double expectedSway = classic ? 0.5 : 1.0;
        AuroraConfig.EatStyle expectedEat = classic ? AuroraConfig.EatStyle.COMPACT
                : immersive ? AuroraConfig.EatStyle.DETAILED : AuroraConfig.EatStyle.VANILLA;
        AuroraConfig.BlockStyle expectedBlock = classic ? AuroraConfig.BlockStyle.CLASSIC : AuroraConfig.BlockStyle.VANILLA;
        AuroraConfig.ReequipMode expectedReequip = classic ? AuroraConfig.ReequipMode.SLOT_ONLY : AuroraConfig.ReequipMode.VANILLA;
        return c.swingAnimationCurve == expectedCurve
                && c.swingStyle == expectedSwing
                && c.animHandSway == expectedSway
                && c.animEatStyle == expectedEat
                && c.animFirstPersonBrush == immersive && c.animFirstPersonGoatHorn == immersive
                && c.animBlockStyle == expectedBlock
                && c.animBlockHitSwing == classic && c.animNoUseDip == classic && c.animNoCooldownDip == classic
                && c.animReequip == expectedReequip
                && c.animRetroBackwardsWalk == classic && c.animClassicSneak == classic && c.damageTiltEnabled == classic
                && c.viewBobAmplitude == expectedSway
                && (external || (c.animConsumePose == immersive && c.animShieldTracking == immersive
                && c.animDetailedConsume == immersive && c.animBrush == immersive && c.animGoatHorn == immersive
                && c.animCrawl == immersive && c.animArchery == immersive && c.animMapReading == immersive
                && c.animSprint == immersive && c.animSwim == immersive && c.animGlide == immersive
                && c.animRowing == immersive && c.animLadder == immersive));
    }
}
