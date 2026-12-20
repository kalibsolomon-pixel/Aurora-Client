package com.aurora.client.util;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.mixin.AvatarSkinPartsAccessor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

/** Shared by overhead names and the tab list. Keep team formatting out of the bitmap glyph. */
public final class PlayerNameLogo {
    private static final Component PREFIX = Component.empty()
            .append(Component.literal("\ue000").withStyle(style -> style.withFont(
                    new FontDescription.Resource(Identifier.fromNamespaceAndPath("aurora", "nametag_logo")))))
            .append(" ");

    private PlayerNameLogo() {}

    public static boolean visible(Player player, boolean self, boolean masked) {
        return !masked && (!self || AuroraConfig.get().shareAuroraLogo)
                && !MixinHealth.failed("AvatarSkinPartsAccessor")
                && AuroraLogo.shared(player.getEntityData().get(AvatarSkinPartsAccessor.aurora$skinParts()));
    }

    public static MutableComponent prefix(Component name) {
        return PREFIX.copy().append(name);
    }
}
