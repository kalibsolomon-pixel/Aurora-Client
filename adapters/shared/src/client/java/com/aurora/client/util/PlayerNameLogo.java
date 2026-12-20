package com.aurora.client.util;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.mixin.AvatarSkinPartsAccessor;
import com.aurora.client.ui.text.PlayerNameText;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

/** Shared by overhead names and the tab list. Keep team formatting out of the bitmap glyph. */
public final class PlayerNameLogo {
    private static final FontDescription FONT = new FontDescription.Resource(
            Identifier.fromNamespaceAndPath("aurora", "nametag_logo"));
    private static final Component[] PREFIXES = {
            glyph("\ue000"), glyph("\ue001"), glyph("\ue002"), glyph("\ue003")
    };

    private PlayerNameLogo() {}

    public static boolean visible(Player player, boolean self, boolean masked) {
        return !masked && (!self || AuroraConfig.get().shareAuroraLogo)
                && !MixinHealth.failed("AvatarSkinPartsAccessor")
                && AuroraLogo.shared(player.getEntityData().get(AvatarSkinPartsAccessor.aurora$skinParts()));
    }

    private static Component glyph(String mark) {
        return Component.empty().append(Component.literal(mark).withStyle(style -> style.withFont(FONT))).append(" ");
    }

    public static MutableComponent prefix(Component name, double pixels) {
        return prefixForTier(name, PlayerNameText.filterFor(pixels));
    }

    public static MutableComponent prefixForTier(Component name, int tier) {
        return PREFIXES[tier].copy().append(name);
    }
}
