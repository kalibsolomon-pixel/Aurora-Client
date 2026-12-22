package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.GuiItemAnimation;
import com.aurora.client.util.GuiItemGlint;
import com.aurora.client.util.SpriteAnimationClock;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import java.util.Map;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;


/** Reuse sprite-only atlas drawings between animation ticks. Vanilla owns the atlas and frame guard. */
@Mixin(GuiRenderer.class)
public abstract class GuiItemAtlasBakingMixin {
    @Shadow @Final private Map<Object, ?> atlasPositions;
    @Unique private final Object2LongOpenHashMap<Object> aurora$drawnAt = new Object2LongOpenHashMap<>();

    @WrapOperation(method = "method_71055", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/renderer/item/TrackingItemStackRenderState;isAnimated()Z"))
    private boolean aurora$animateSprites(TrackingItemStackRenderState item, Operation<Boolean> original) {
        if (!original.call(item)) return false;
        if (!AuroraConfig.get().perfGuiItemBaking
                || !(item instanceof GuiItemAnimation animation) || animation.aurora$everyFrame()
                || item instanceof GuiItemGlint glint && glint.aurora$glint()) return true;
        if (aurora$drawnAt.size() > 64 && aurora$drawnAt.size() > 2 * atlasPositions.size()) {
            aurora$drawnAt.keySet().retainAll(atlasPositions.keySet());
        }
        long step = SpriteAnimationClock.ticks();
        Object key = item.getModelIdentity();
        if (aurora$drawnAt.getOrDefault(key, -1L) == step) return false;
        aurora$drawnAt.put(key, step);
        return true;
    }
}
