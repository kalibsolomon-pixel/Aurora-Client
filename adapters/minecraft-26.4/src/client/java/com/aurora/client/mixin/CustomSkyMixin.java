package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.render.AuroraSky;
import com.aurora.client.render.AuroraSkyDome;
import com.aurora.client.render.AuroraSkyPipeline;
import com.aurora.client.util.PackTweaksMath;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.world.level.MoonPhase;
import net.minecraft.world.level.dimension.DimensionType;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overlays custom sky colors, presets, celestial toggles, star brightness,
 * and void dark-disc suppression on Minecraft 26.4.
 */
@Mixin(SkyRenderer.class)
public abstract class CustomSkyMixin {
    @Unique private final Vector3f aurora$skyScratch = new Vector3f();
    @Unique private final Vector4f aurora$sunsetScratch = new Vector4f();
    @Unique private final AuroraSky aurora$sky = new AuroraSky();
    @Unique private boolean aurora$domeSelected;

    @Inject(method = "prepare", at = @At("HEAD"))
    private void aurora$prepareSkyDome(SkyRenderState state, CallbackInfo ci) {
        if (state == null || state.skybox != DimensionType.Skybox.OVERWORLD) {
            aurora$sky.clear();
            return;
        }
        AuroraSkyDome.prepare(aurora$sky);
    }

    @WrapOperation(method = "renderSkyDisc", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/DynamicGpuData;writeTransform(Lorg/joml/Matrix4f;Lorg/joml/Vector4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"))
    private GpuBufferSlice aurora$skyParameters(DynamicGpuData uniforms, Matrix4f view, Vector4f color,
                                                Operation<GpuBufferSlice> original) {
        if (!aurora$sky.active()) return original.call(uniforms, view, color);
        Matrix4f params = AuroraSkyDome.ready()
                ? aurora$sky.parameters(AuroraSkyDome.blend(), AuroraSkyDome.width(), AuroraSkyDome.height())
                : aurora$sky.parameters();
        return uniforms.writeTransform(view, color, AuroraSky.ZERO_OFFSET, params);
    }

    @WrapOperation(method = "renderSkyDisc", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;getCompiledPipeline(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lcom/mojang/renderpearl/api/pipeline/RenderPassLayout$Subpass;)Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;"))
    private CompiledRenderPipeline aurora$skyPipeline(RenderPipeline base, RenderPassLayout.Subpass subpass,
                                                      Operation<CompiledRenderPipeline> original) {
        aurora$domeSelected = false;
        if (!aurora$sky.active()) return original.call(base, subpass);
        AuroraSkyPipeline.observeSubpass(subpass);
        if (AuroraSkyDome.ready()) {
            CompiledRenderPipeline dome = AuroraSkyPipeline.selectDome(base, subpass);
            if (dome != null) {
                aurora$domeSelected = true;
                return dome;
            }
        }
        CompiledRenderPipeline direct = AuroraSkyPipeline.selectDirect(base, aurora$sky.qualityIndex(), subpass);
        return direct != null ? direct : original.call(base, subpass);
    }

    @Inject(method = "renderSkyDisc", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/commands/RenderPass;draw(IIII)V"))
    private void aurora$bindSkyDome(RenderPass pass, org.joml.Vector3fc skyColor, CallbackInfo ci) {
        if (aurora$domeSelected) {
            AuroraSkyDome.bind(pass);
        }
    }

    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void aurora$applyCustomSky(ClientLevel level, float partialTick, Camera camera,
                                       SkyRenderState state, CallbackInfo ci) {
        if (state == null || state.skybox != DimensionType.Skybox.OVERWORLD) {
            aurora$sky.clear();
            return;
        }
        AuroraConfig cfg = AuroraConfig.get();
        Minecraft mc = Minecraft.getInstance();
        float fov = mc != null && mc.options != null ? mc.options.fov().get() : 70f;
        RenderTarget target = mc != null ? NativeUi.mainTarget(mc) : null;
        int targetHeight = target != null && target.height > 0 ? target.height
                : (mc != null && mc.getWindow() != null ? mc.getWindow().getHeight() : 1080);
        float pitch = camera != null ? camera.xRot() : 0f;
        aurora$sky.extract(cfg, state.starBrightness, level.getGameTime(), partialTick, pitch, fov, targetHeight);
        if (!cfg.overlaysEnabled) return;
        boolean northernLights = cfg.customSkyMode == AuroraConfig.CustomSkyMode.AURORA_NIGHT;
        if (!northernLights && cfg.customSkyMode != AuroraConfig.CustomSkyMode.VANILLA) {
            int vanillaRgb = state.skyColor == null ? 0
                    : (((int) (state.skyColor.x() * 255f) & 0xFF) << 16)
                    | (((int) (state.skyColor.y() * 255f) & 0xFF) << 8)
                    | ((int) (state.skyColor.z() * 255f) & 0xFF);
            int rgb = PackTweaksMath.skyRgb(cfg.customSkyMode, cfg.customSkyColor, vanillaRgb);
            aurora$skyScratch.set(
                    ((rgb >> 16) & 0xFF) / 255.0f,
                    ((rgb >> 8) & 0xFF) / 255.0f,
                    (rgb & 0xFF) / 255.0f);
            state.skyColor = aurora$skyScratch;

            int sunrise = PackTweaksMath.sunriseSunsetArgb(cfg.customSkyMode, 0);
            if (sunrise == 0) {
                aurora$sunsetScratch.set(0f, 0f, 0f, 0f);
            } else {
                aurora$sunsetScratch.set(
                        ((sunrise >> 16) & 0xFF) / 255.0f,
                        ((sunrise >> 8) & 0xFF) / 255.0f,
                        (sunrise & 0xFF) / 255.0f,
                        ((sunrise >>> 24) & 0xFF) / 255.0f);
            }
            state.sunriseAndSunsetColor = aurora$sunsetScratch;
        }
        if (!cfg.customSkyShowStars || Math.abs(cfg.customSkyStarBrightness - 1.0) > 1e-4
                || northernLights) {
            state.starBrightness = PackTweaksMath.starBrightness(
                    state.starBrightness, aurora$sky.fade(), cfg.customSkyStarBrightness, cfg.customSkyShowStars);
        }
        if (cfg.customSkyHideVoid) {
            state.hasSkyOccluder = false;
        }
    }

    @Inject(method = "renderSun", at = @At("HEAD"), cancellable = true)
    private void aurora$maybeHideSun(RenderPass pass, float alpha, PoseStack poseStack, CallbackInfo ci) {
        if (AuroraConfig.get().overlaysEnabled && !AuroraConfig.get().customSkyShowSun) ci.cancel();
    }

    @Inject(method = "renderMoon", at = @At("HEAD"), cancellable = true)
    private void aurora$maybeHideMoon(RenderPass pass, MoonPhase phase, float alpha, PoseStack poseStack, CallbackInfo ci) {
        if (AuroraConfig.get().overlaysEnabled && !AuroraConfig.get().customSkyShowMoon) ci.cancel();
    }

    @Inject(method = "renderStars", at = @At("HEAD"), cancellable = true)
    private void aurora$maybeHideStars(RenderPass pass, float brightness, PoseStack poseStack, CallbackInfo ci) {
        if (AuroraConfig.get().overlaysEnabled && !AuroraConfig.get().customSkyShowStars) ci.cancel();
    }
}
