package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.diagnostics.Timed;
import com.aurora.client.memory.MemoryExport;
import com.aurora.client.render.WorldPostEffectRenderer;
import com.aurora.client.util.PackTweaksMath;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Blur the completed world before either hand submits geometry, including translucent items. */
@Mixin(GameRenderer.class)
public abstract class SharpHandsMixin {
    @Inject(method = "renderItemInHand", at = @At("HEAD"))
    private void aurora$blurBeforeHands(CallbackInfo ci) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.visualEffectsEnabled || !cfg.motionBlurKeepHandsSharp
                || PackTweaksMath.clampMotionBlur(cfg.motionBlurStrength) <= 0.001) return;
        // World-only exports capture before the GUI hook and have their own shutter.
        if (MemoryExport.active() || !Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        Timed.glass(WorldPostEffectRenderer::applyBeforeHands);
    }
}
