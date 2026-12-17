package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.TitleBackdrop;
import com.aurora.client.screen.AuroraTitleScreen;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CubeMap;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Substitute only the title texture. Minecraft still owns the projection and rotation. */
@Mixin(CubeMap.class)
public abstract class TitlePanoramaMixin {
    @ModifyExpressionValue(method = "render", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/renderer/CubeMap;location:Lnet/minecraft/resources/Identifier;"))
    private Identifier aurora$titleScene(Identifier original) {
        if (!original.getNamespace().equals("minecraft")
                || !original.getPath().equals("textures/gui/title/background/panorama")) return original;
        var cfg = AuroraConfig.get();
        if (cfg.customTitleScreen && cfg.customTitleBackdrop == TitleBackdrop.ROTATION
                && NativeUi.screen(Minecraft.getInstance()) instanceof AuroraTitleScreen title) {
            return title.panoramaTexture(original);
        }
        return original;
    }
}
