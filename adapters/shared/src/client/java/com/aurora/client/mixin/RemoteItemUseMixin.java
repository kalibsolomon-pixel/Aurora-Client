package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.RemotePlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keep the third-person use poses in time when vanilla loses another player's use clock.
 *
 * <p>A player who swaps to an item and uses it in the same tick sends the use flag before the
 * new held item (servers before 26.3). When the item arrives, the client clears its use item and
 * remaining ticks but the flag stays set, so the use time is only the partial tick and every pose
 * restarts each tick. Only the interpolated time that renderers read is corrected; the player's
 * use item, remaining ticks and sounds stay vanilla's.
 */
@Mixin(RemotePlayer.class)
public abstract class RemoteItemUseMixin extends AbstractClientPlayer {
    @Unique private int aurora$useTicks;

    private RemoteItemUseMixin(ClientLevel level, GameProfile profile) {
        super(level, profile);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void aurora$countUse(CallbackInfo ci) {
        aurora$useTicks = isUsingItem() ? aurora$useTicks + 1 : 0;
    }

    @Override
    public float getTicksUsingItem(float partial) {
        if (isUsingItem() && getUseItem().isEmpty()) {
            AuroraConfig cfg = AuroraConfig.get();
            if (cfg.smoothAnimationsEnabled && (cfg.animConsumePose || cfg.animBrush || cfg.animGoatHorn
                    || cfg.animShieldTracking || cfg.animArchery)) return aurora$useTicks + partial;
        }
        return super.getTicksUsingItem(partial);
    }
}
