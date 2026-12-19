package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.TotemPopFeature;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.hud.module.PingModule;
import com.aurora.client.util.AuroraLogo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Decorates visible nametags with the Aurora logo, a colored ping value and an
 * optional totem-pop counter, by mutating {@link AvatarRenderState#nameTag}
 * after vanilla's {@link AvatarRenderer#extractRenderState} has populated
 * it.
 *
 * <p>This is the simplest possible hook point: vanilla then renders our
 * combined component through its own pipeline (correct background, sneak
 * dimming, distance culling, lighting). The previous approach of issuing
 * a second {@code submitNameTag} call was fragile because the underlying
 * PoseStack state at TAIL of vanilla's submit method differs from what
 * vanilla itself used for the name, leading to mis-positioned text or no
 * text at all.
 *
 * <p>The local player's tag only gets the logo or a Streamer Mode alias.
 */
@Mixin(AvatarRenderer.class)
public abstract class PlayerEntityRendererMixin {
    // A neutral parent keeps team formatting on the name and the bitmap font on the mark.
    @Unique private static final Component AURORA$LOGO = Component.empty()
            .append(Component.literal("\ue000").withStyle(style -> style.withFont(
                    new FontDescription.Resource(Identifier.fromNamespaceAndPath("aurora", "nametag_logo")))))
            .append(" ");
    @Unique private static final Component AURORA$SPACE_SEP = Component.literal("  ");
    @Unique private static final Component AURORA$TOTEM_SEP = Component.literal("  \u2620");
    @Unique private static final Component AURORA$PING_UNKNOWN =
            Component.literal("?").withColor(com.aurora.client.theme.HudStatus.OFF);
    @Unique private static final Component[] AURORA$PING_CACHE = new Component[512];

    @Unique
    private static Component aurora$pingComponent(int ms) {
        if (ms < 0) return AURORA$PING_UNKNOWN;
        if (ms < AURORA$PING_CACHE.length) {
            Component cached = AURORA$PING_CACHE[ms];
            if (cached == null) {
                cached = Component.literal(ms + "ms").withColor(PingModule.pingColor(ms));
                AURORA$PING_CACHE[ms] = cached;
            }
            return cached;
        }
        return Component.literal(ms + "ms").withColor(PingModule.pingColor(ms));
    }

    @Inject(
            method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
            at = @At("TAIL")
    )
    private void aurora$decorateNameTag(Avatar entity, AvatarRenderState state, float partial, CallbackInfo ci) {
        if (state == null || state.nameTag == null) return;
        if (!(entity instanceof Player player)) return;

        AuroraConfig cfg = AuroraConfig.get();
        boolean wantPing  = cfg.nametagPingEnabled;
        boolean wantTotem = cfg.nametagTotemPopsEnabled;
        boolean hideSelf  = com.aurora.client.util.StreamerMode.hideOwnName();
        boolean hideOthers = com.aurora.client.util.StreamerMode.hideOtherNames();
        boolean wantLogo = cfg.nametagAuroraLogo && !MixinHealth.failed("AvatarSkinPartsAccessor");
        if (!wantLogo && !wantPing && !wantTotem && !hideSelf && !hideOthers) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;

        boolean isSelf = mc.player != null && player.getUUID().equals(mc.player.getUUID());
        boolean logo = wantLogo && (isSelf ? cfg.shareAuroraLogo && !hideSelf : !hideOthers)
                && AuroraLogo.shared(player.getEntityData().get(AvatarSkinPartsAccessor.aurora$skinParts()));
        if (isSelf) {
            if (hideSelf) {
                state.nameTag = Component.literal(com.aurora.client.util.StreamerMode.ownAlias())
                        .setStyle(state.nameTag.getStyle());
            } else if (logo) {
                state.nameTag = AURORA$LOGO.copy().append(state.nameTag);
            }
            return;
        }

        if (!logo && !wantPing && !wantTotem) {
            if (hideOthers) state.nameTag = com.aurora.client.util.StreamerMode.cachedOpponentComponent(player.getUUID());
            return;
        }

        MutableComponent decorated;
        boolean changed = false;
        if (hideOthers) {
            decorated = com.aurora.client.util.StreamerMode.opponentComponent(player.getUUID());
            changed = true;
        } else if (logo) {
            decorated = AURORA$LOGO.copy().append(state.nameTag);
            changed = true;
        } else {
            decorated = state.nameTag.copy();
        }

        if (wantPing && mc.getConnection() != null) {
            PlayerInfo entry = mc.getConnection().getPlayerInfo(player.getUUID());
            if (entry != null) {
                decorated.append(AURORA$SPACE_SEP)
                         .append(aurora$pingComponent(entry.getLatency()));
                changed = true;
            }
        }

        if (wantTotem) {
            TotemPopFeature feat = TotemPopFeature.get();
            if (feat != null) {
                Integer pops = feat.otherPops().get(player.getUUID());
                if (pops != null && pops > 0) {
                    // Gold accent so the count visually pops without
                    // looking like a mob-health bar.
                    decorated.append(AURORA$TOTEM_SEP)
                             .append(Component.literal(String.valueOf(pops)).withColor(0xFFFFAA00));
                    changed = true;
                }
            }
        }

        if (changed) state.nameTag = decorated;
    }
}
