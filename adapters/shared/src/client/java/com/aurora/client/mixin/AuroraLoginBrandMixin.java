package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.AuroraLogo;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Decorate only the brand Minecraft already sends at login, leaving local branding alone. */
@Mixin(ClientHandshakePacketListenerImpl.class)
public abstract class AuroraLoginBrandMixin {
    @ModifyExpressionValue(method = "handleLoginFinished", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/ClientBrandRetriever;getClientModName()Ljava/lang/String;"))
    private String aurora$loginBrand(String original) {
        return AuroraLogo.loginBrand(original, AuroraConfig.get().shareAuroraLogo);
    }
}
