package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.GlintBakeTracker;
import com.aurora.client.util.GuiItemGlint;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 1.21.11 caches slots in GuiRenderer and consults isAnimated before reusing a slot. */
@Mixin(GuiRenderer.class)
public abstract class GuiItemAtlasGlintMixin {
    @Shadow @Final private Map<Object, ?> atlasPositions;

    @Unique private final GlintBakeTracker aurora$glints = new GlintBakeTracker();
    @Unique private boolean aurora$invisible;

    /** What a drawing depends on now: the item glint's texture transform, unless the glint is invisible. */
    @Unique
    private @Nullable Matrix4fc aurora$glintKey() {
        if (aurora$invisible) return GlintBakeTracker.INVISIBLE;
        return (Object) TextureTransform.GLINT_TEXTURING instanceof TextureTransformAccessor transform
                ? transform.aurora$supplier().get() : null;
    }

    @WrapOperation(method = "method_71055", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/renderer/item/TrackingItemStackRenderState;isAnimated()Z"))
    private boolean aurora$redrawMovedGlint(TrackingItemStackRenderState item, Operation<Boolean> original) {
        if (original.call(item)) return true;
        if (!(item instanceof GuiItemGlint glint) || !glint.aurora$glintOnly()) return false;
        Object key = item.getModelIdentity();
        if (!aurora$glints.firstThisFrame(key)) return false;
        AuroraConfig cfg = AuroraConfig.get();
        double strength = Minecraft.getInstance().options.glintStrength().get();
        aurora$glints.inputs(strength, (cfg.glintColorEnabled ? 1 : 0) | (com.aurora.client.util.GlintColor.useMask(cfg) ? 2 : 0));
        aurora$invisible = strength == 0.0;
        return aurora$glints.stale(key, aurora$glintKey());
    }

    // The second check chooses between clearing the existing slot and allocating a new one.
    @WrapOperation(method = "method_71055", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/minecraft/client/renderer/item/TrackingItemStackRenderState;isAnimated()Z"))
    private boolean aurora$reuseGlintSlot(TrackingItemStackRenderState item, Operation<Boolean> original) {
        return original.call(item) || item instanceof GuiItemGlint glint && glint.aurora$glintOnly();
    }

    @Unique private @Nullable Matrix4fc aurora$before;

    @Inject(method = "renderItemToAtlas", at = @At("HEAD"))
    private void aurora$beforeDraw(TrackingItemStackRenderState item, PoseStack pose,
                                   int x, int y, int size, CallbackInfo ci) {
        if (item instanceof GuiItemGlint glint && glint.aurora$glintOnly()) {
            aurora$before = aurora$glintKey();
        }
    }

    @Inject(method = "renderItemToAtlas", at = @At("RETURN"))
    private void aurora$recordDrawn(TrackingItemStackRenderState item, PoseStack pose,
                                    int x, int y, int size, CallbackInfo ci) {
        if (item instanceof GuiItemGlint glint && glint.aurora$glintOnly()) {
            aurora$glints.drawn(item.getModelIdentity(), aurora$before, aurora$glintKey());
        }
    }

    @Inject(method = "incrementFrameNumber", at = @At("HEAD"))
    private void aurora$endGlintFrame(CallbackInfo ci) {
        aurora$glints.endFrame(atlasPositions.keySet());
    }
}
