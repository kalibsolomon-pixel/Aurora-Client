package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.ui.text.PlayerNameText;
import com.aurora.client.util.PlayerNameLogo;
import com.aurora.client.util.StreamerMode;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Only decorate the visual row, before vanilla measures it. Narration uses the original name. */
@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabLogoMixin {
    @ModifyExpressionValue(method = {"extractRenderState", "extractContents"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/PlayerTabOverlay;getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)Lnet/minecraft/network/chat/Component;"))
    private Component aurora$tabLogo(Component name, @Local PlayerInfo entry) {
        return PlayerNameText.tab(aurora$decorateRow(name, entry));
    }

    @Unique
    private static Component aurora$decorateRow(Component name, PlayerInfo entry) {
        if (!AuroraConfig.get().nametagAuroraLogo || name == null || entry.getProfile() == null) return name;
        var client = Minecraft.getInstance();
        var level = client.level;
        var id = entry.getProfile().id();
        // The UUID index avoids scanning every loaded player for each row. A tab-only
        // entry has no synchronized skin flags, so never guess or retain a stale badge.
        if (level == null || !(level.getEntity(id) instanceof Player player)) return name;
        boolean self = StreamerMode.isLocalPlayer(id);
        boolean masked = self ? StreamerMode.hideOwnName() : StreamerMode.hideOtherNames();
        return PlayerNameLogo.visible(player, self, masked)
                ? PlayerNameLogo.prefix(name, 9 * client.getWindow().getGuiScale()) : name;
    }
}
