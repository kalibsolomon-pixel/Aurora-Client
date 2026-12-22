package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Classic Damage Tilt: vanilla's own hurt roll, drawn the way 1.7/1.8 drew it.
 *
 * <p>{@code bobHurt} turns the view by the entity's {@code hurtDir}, rolls it,
 * and turns it back, so modern clients roll toward the hit. 1.8 reset that
 * angle to zero on every hurt it was told about, so on a server the camera
 * always rolled the same way. Reading the angle as zero restores that; the
 * timing stays vanilla's.
 *
 * <p>Override strength only for this roll. Leave the saved accessibility
 * option untouched so it takes effect again when classic tilt is off.
 */
@Mixin(GameRenderer.class)
public abstract class DamageTiltMixin {

    @ModifyExpressionValue(method = "bobHurt", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/renderer/state/level/CameraEntityRenderState;hurtDir:F"))
    private float aurora$fixedHurtDirection(float hurtDir) {
        return AuroraConfig.get().classicDamageTiltActive() ? 0.0F : hurtDir;
    }

    @ModifyExpressionValue(method = "bobHurt", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/renderer/state/OptionsRenderState;damageTiltStrength:D"))
    private double aurora$tiltStrength(double vanillaStrength) {
        return AuroraConfig.get().effectiveDamageTiltStrength(vanillaStrength);
    }
}
