package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.render.AuroraSky;
import com.aurora.client.render.AuroraSkyPipeline;
import com.aurora.client.util.PackTweaksMath;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.world.level.MoonPhase;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overlays custom sky colors, presets, celestial toggles, star brightness,
 * and void dark-disc suppression on Minecraft 26.2.
 */
@Mixin(SkyRenderer.class)
public abstract class CustomSkyMixin {

    @Unique private final AuroraSky aurora$sky = new AuroraSky();

    @WrapOperation(method = "renderSkyDisc", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/DynamicUniforms;writeTransform(Lorg/joml/Matrix4f;Lorg/joml/Vector4f;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"))
    private GpuBufferSlice aurora$skyParameters(DynamicUniforms uniforms, Matrix4f view, Vector4f color,
                                                Operation<GpuBufferSlice> original) {
        if (!aurora$sky.active()) return original.call(uniforms, view, color);
        return uniforms.writeTransform(view, color, new Vector3f(), aurora$sky.parameters());
    }

    @ModifyArg(method = "renderSkyDisc", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderPass;setPipeline(Lcom/mojang/blaze3d/pipeline/RenderPipeline;)V"), index = 0)
    private RenderPipeline aurora$skyPipeline(RenderPipeline base) {
        return aurora$sky.active() ? AuroraSkyPipeline.CACHE.select(base) : base;
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void aurora$applyCustomSky(ClientLevel level, float partialTick, Camera camera,
                                       SkyRenderState state, CallbackInfo ci) {
        if (state == null) return;
        AuroraConfig cfg = AuroraConfig.get();
        aurora$sky.extract(cfg, state.starBrightness, level.getGameTime(), partialTick);
        if (!cfg.overlaysEnabled) return;
        boolean northernLights = cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT;
        if (!northernLights && cfg.customSkyMode != AuroraConfig.CustomSkyMode.VANILLA) {
            int rgb = PackTweaksMath.skyRgb(cfg.customSkyMode, cfg.customSkyColor, state.skyColor);
            state.skyColor = (state.skyColor & 0xFF000000) | rgb;
            state.sunriseAndSunsetColor = PackTweaksMath.sunriseSunsetArgb(cfg.customSkyMode, state.sunriseAndSunsetColor);
        }
        if (!cfg.customSkyShowStars || Math.abs(cfg.customSkyStarBrightness - 1.0) > 1e-4
                || northernLights) {
            state.starBrightness = PackTweaksMath.starBrightness(
                    state.starBrightness, aurora$sky.fade(), cfg.customSkyStarBrightness, cfg.customSkyShowStars);
        }
        if (cfg.customSkyHideVoid) {
            state.shouldRenderDarkDisc = false;
        }
    }

    @Inject(method = "renderSun", at = @At("HEAD"), cancellable = true)
    private void aurora$maybeHideSun(float alpha, PoseStack poseStack, CallbackInfo ci) {
        if (AuroraConfig.get().overlaysEnabled && !AuroraConfig.get().customSkyShowSun) ci.cancel();
    }

    @Inject(method = "renderMoon", at = @At("HEAD"), cancellable = true)
    private void aurora$maybeHideMoon(MoonPhase phase, float alpha, PoseStack poseStack, CallbackInfo ci) {
        if (AuroraConfig.get().overlaysEnabled && !AuroraConfig.get().customSkyShowMoon) ci.cancel();
    }

    @Inject(method = "renderStars", at = @At("HEAD"), cancellable = true)
    private void aurora$maybeHideStars(float brightness, PoseStack poseStack, CallbackInfo ci) {
        if (AuroraConfig.get().overlaysEnabled && !AuroraConfig.get().customSkyShowStars) ci.cancel();
    }
}
