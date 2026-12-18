package com.aurora.client.mixin;

import com.aurora.client.util.GlintBakeTracker;
import com.aurora.client.util.GlintColor;
import net.minecraft.client.renderer.texture.TextureProvider2d;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.client.renderer.texture.TextureResources;

@Mixin(TextureProvider2d.class)
public abstract class ReloadableTextureMixin {
    @Inject(method = "createTexture(Lnet/minecraft/client/renderer/texture/TextureContents;Lnet/minecraft/resources/Identifier;)Lnet/minecraft/client/renderer/texture/TextureResources;", at = @At("HEAD"))
    private void aurora$tintGlintTexture(TextureContents contents, Identifier id, CallbackInfoReturnable<TextureResources> ci) {
        // GUI Glint Baking keeps glint items drawn with the old pixels.
        if (GlintColor.GLINT_ITEM.equals(id)) GlintBakeTracker.glintTextureChanged();
        GlintColor.applyToLoadedContents(id, contents);
    }
}
