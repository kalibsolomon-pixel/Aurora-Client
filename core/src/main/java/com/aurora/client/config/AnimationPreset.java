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
        c.idleSwayEnabled = immersive;
        c.idleSwayStrength = 1;
        c.idleSwayCurve = AuroraConfig.IdleSwayCurve.SINE_BREATH;
        if (!externalPoses) {
            c.animSprint = c.animSwim = c.animGlide = immersive;
            c.animConsumePose = c.animShieldTracking = c.animCrawl = immersive;
            c.animDetailedConsume = c.animBrush = c.animGoatHorn = immersive;
            c.animArchery = c.animMapReading = c.animRowing = c.animLadder = immersive;
        }
    }

    private static final class Examples {
        static final AuroraConfig VANILLA = example(AnimationPreset.VANILLA);
        static final AuroraConfig CLASSIC = example(CLASSIC_PVP);
        static final AuroraConfig IMMERSIVE = example(AnimationPreset.IMMERSIVE);
        private static AuroraConfig example(AnimationPreset preset) {
            AuroraConfig c = new AuroraConfig();
            preset.apply(c, false);
            return c;
        }
    }

    public static AnimationPreset current(AuroraConfig c, boolean externalPoses) {
        if (matches(c, Examples.VANILLA, externalPoses)) return VANILLA;
        if (matches(c, Examples.CLASSIC, externalPoses)) return CLASSIC_PVP;
        if (matches(c, Examples.IMMERSIVE, externalPoses)) return IMMERSIVE;
        return CUSTOM;
    }

    private static boolean matches(AuroraConfig c, AuroraConfig p, boolean external) {
        return c.smoothAnimationsEnabled && c.swingAnimationCurve == p.swingAnimationCurve && c.swingStyle == p.swingStyle
                && c.animHandSway == p.animHandSway && c.animEatStyle == p.animEatStyle
                && c.animFirstPersonBrush == p.animFirstPersonBrush && c.animFirstPersonGoatHorn == p.animFirstPersonGoatHorn
                && c.animBlockStyle == p.animBlockStyle && c.animBlockHitSwing == p.animBlockHitSwing
                && c.animNoUseDip == p.animNoUseDip && c.animNoCooldownDip == p.animNoCooldownDip
                && c.animReequip == p.animReequip && c.animRetroBackwardsWalk == p.animRetroBackwardsWalk
                && c.animClassicSneak == p.animClassicSneak && c.damageTiltEnabled == p.damageTiltEnabled
                && c.damageTiltStrength == p.damageTiltStrength && c.viewBobAmplitude == p.viewBobAmplitude
                && c.hotbarBounceEnabled == p.hotbarBounceEnabled && c.idleSwayEnabled == p.idleSwayEnabled
                && c.idleSwayStrength == p.idleSwayStrength && c.idleSwayCurve == p.idleSwayCurve
                && (external || (c.animConsumePose == p.animConsumePose && c.animShieldTracking == p.animShieldTracking
                && c.animDetailedConsume == p.animDetailedConsume && c.animBrush == p.animBrush && c.animGoatHorn == p.animGoatHorn
                && c.animCrawl == p.animCrawl && c.animArchery == p.animArchery && c.animMapReading == p.animMapReading
                && c.animSprint == p.animSprint && c.animSwim == p.animSwim && c.animGlide == p.animGlide
                && c.animRowing == p.animRowing && c.animLadder == p.animLadder));
    }
}
