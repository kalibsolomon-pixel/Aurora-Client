package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryCamera;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory's camera path rolls the view as its keyframes ask, where the hurt
 * camera tilts it. Ahead of the hurt camera's own hooks (priority), so turning
 * the hurt camera off in Pack Tweaks does not take the roll with it.
 * Harmless alone: it acts only while a clip is flying a camera path.
 */
@Mixin(value = GameRenderer.class, priority = 900)
public abstract class MemoryRollMixin {
    @Inject(method = "bobHurt", at = @At("HEAD"))
    private void aurora$memory$roll(CameraRenderState camera, PoseStack pose, CallbackInfo ci) {
        float roll = MemoryCamera.roll(Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
        // rotateAround is the rotation call every supported version shares.
        if (roll != 0) pose.rotateAround(Axis.ZP.rotationDegrees(roll), 0, 0, 0);
    }
}
