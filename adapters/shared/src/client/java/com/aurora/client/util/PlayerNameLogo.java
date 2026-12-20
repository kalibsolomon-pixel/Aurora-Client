package com.aurora.client.util;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.mixin.AvatarSkinPartsAccessor;
import net.minecraft.client.Minecraft;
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

    public static MutableComponent worldName(Component name, Minecraft client, double distanceSq) {
        // Estimate the projected height solely for filtering. Vanilla still positions and sizes the tag.
        double height = 9 * NametagStyle.VANILLA_BASE_SCALE * NametagStyle.clampScale(AuroraConfig.get().nametagStyleScale);
        double halfFov = Math.toRadians(client.options.fov().get()) * 0.5;
        return prefix(name, height * client.getWindow().getHeight() / (2 * Math.tan(halfFov) * Math.sqrt(distanceSq)));
    }

    public static MutableComponent prefix(Component name, double pixels) {
        // Geometric midpoints between the 12, 24, 48 and 96 px coverage filters.
        int tier = pixels < 17 ? 0 : pixels < 34 ? 1 : pixels < 68 ? 2 : 3;
        return PREFIXES[tier].copy().append(name);
    }
}
