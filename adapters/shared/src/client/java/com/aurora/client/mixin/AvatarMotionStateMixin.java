package com.aurora.client.mixin;

import com.aurora.client.util.ActionPose;
import com.aurora.client.util.PlayerMotion;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(AvatarRenderState.class)
public abstract class AvatarMotionStateMixin implements PlayerMotion {
    @Unique private ActionPose aurora$sample;
    @Override public ActionPose aurora$motion() { return aurora$sample; }
    @Override public ActionPose aurora$ensureMotion() {
        if (aurora$sample == null) aurora$sample = new ActionPose();
        return aurora$sample;
    }
}
