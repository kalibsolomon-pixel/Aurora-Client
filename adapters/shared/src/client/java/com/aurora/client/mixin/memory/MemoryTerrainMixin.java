package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryLayer;
import com.aurora.client.memory.MemoryVisuals;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Memory's viewer can leave the blocks out of a clip. By name only, because the parameters
 * change with the renderer from version to version.
 * Harmless alone: it acts only while a clip plays with that part of the picture switched off.
 */
@Mixin(ChunkSectionsToRender.class)
public abstract class MemoryTerrainMixin {
    @Inject(method = "renderGroup", at = @At("HEAD"), cancellable = true)
    private void aurora$memory$blocks(CallbackInfo ci) {
        if (MemoryVisuals.hides(MemoryLayer.BLOCKS)) ci.cancel();
    }
}
