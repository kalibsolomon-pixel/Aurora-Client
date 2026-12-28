package com.aurora.client.feature.impl;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.ShieldCooldown;
import com.google.common.collect.MapMaker;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Held shields only. Item frames, inventory icons and dropped stacks have no holder. */
public final class ShieldStatusFeature {
    private ShieldStatusFeature() {}

    private static final class Holder {
        int id;
        ItemStack stack;
    }

    private static final ThreadLocal<Holder> CURRENT = ThreadLocal.withInitial(Holder::new);
    // Entity.equals compares numeric ids, which servers reuse. Weak identity keys scope
    // each estimate to the actual player instance without retaining its world.
    private static final Map<Player, Integer> DISABLED_AT = new MapMaker().weakKeys().makeMap();

    public static void pushHolder(int id, ItemStack stack) {
        Holder holder = CURRENT.get();
        holder.id = id;
        holder.stack = stack;
    }

    public static void popHolder() {
        CURRENT.get().stack = null;
    }

    public static int resolveOverlayArgb() {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.overlaysEnabled || !cfg.shieldStatusEnabled) return 0;
        Holder holder = CURRENT.get();
        if (holder.stack == null || !holder.stack.is(Items.SHIELD)) return 0;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return 0;

        float partial = cfg.shieldStatusFade ? mc.getDeltaTracker().getGameTimeDeltaPartialTick(true) : 0f;
        float remaining;
        if (holder.id == mc.player.getId()) {
            // Use this hand's actual cooldown group, including server-defined components.
            remaining = mc.player.getCooldowns().getCooldownPercent(holder.stack, partial);
        } else {
            if (!cfg.shieldStatusShowOthers || !(mc.level.getEntity(holder.id) instanceof Player player)) return 0;
            Integer start = DISABLED_AT.get(player);
            remaining = start == null ? 0 : ShieldCooldown.estimate(player.tickCount - start, partial);
            if (start != null && remaining <= 0) DISABLED_AT.remove(player);
        }
        return ShieldCooldown.color(cfg.shieldStatusAvailableColor, cfg.shieldStatusDisabledColor,
                cfg.shieldStatusFade, remaining);
    }

    /** Vanilla sends the disable sound at the blocker's feet, without an entity id. */
    public static void observeSound(ClientboundSoundPacket packet) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.overlaysEnabled || !cfg.shieldStatusEnabled || !cfg.shieldStatusShowOthers) return;
        if (packet.getSource() != SoundSource.PLAYERS) return;
        boolean disable = packet.getSound().is(SoundEvents.SHIELD_BREAK);
        if (!disable && !packet.getSound().is(SoundEvents.SHIELD_BLOCK)) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        Player nearest = null;
        double first = Double.POSITIVE_INFINITY, second = Double.POSITIVE_INFINITY;
        // Include ourselves so a local axe hit cannot be assigned to a nearby opponent.
        for (Player player : mc.level.players()) {
            double distance = player.distanceToSqr(packet.getX(), packet.getY(), packet.getZ());
            if (distance < first) {
                second = first;
                first = distance;
                nearest = player;
            } else if (distance < second) {
                second = distance;
            }
        }
        if (nearest == null || nearest == mc.player || !ShieldCooldown.clearMatch(first, second)
                || !nearest.isHolding(Items.SHIELD)) return;
        if (disable) {
            DISABLED_AT.put(nearest, nearest.tickCount);
        } else {
            Integer start = DISABLED_AT.get(nearest);
            if (start != null && ShieldCooldown.laterBlock(nearest.tickCount - start)) DISABLED_AT.remove(nearest);
        }
    }
}
