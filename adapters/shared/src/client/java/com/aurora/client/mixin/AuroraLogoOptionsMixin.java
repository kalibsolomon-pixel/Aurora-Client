package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.AuroraLogo;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Only decorate a settings update Minecraft already builds. Never trigger a broadcast. */
@Mixin(Options.class)
public abstract class AuroraLogoOptionsMixin {
    @ModifyArg(method = "buildPlayerInformation", index = 4, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ClientInformation;<init>(Ljava/lang/String;ILnet/minecraft/world/entity/player/ChatVisiblity;ZILnet/minecraft/world/entity/HumanoidArm;ZZLnet/minecraft/server/level/ParticleStatus;)V"))
    private int aurora$shareLogo(int parts) {
        return AuroraLogo.share(parts, AuroraConfig.get().shareAuroraLogo);
    }
}
