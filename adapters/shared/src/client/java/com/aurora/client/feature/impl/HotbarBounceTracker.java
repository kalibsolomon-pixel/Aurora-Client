package com.aurora.client.feature.impl;

import com.aurora.client.util.RoundedRect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/**
 * Per-slot pulse animation when a hotbar slot's item count increases. The
 * pulse is a fading white outline drawn over the slot for ~250ms.
 */
public final class HotbarBounceTracker {

    private static final int SLOTS = 9;
    private static final long PULSE_NANOS = 250_000_000L;

    private static final int[] lastCount = new int[SLOTS];
    private static final long[] pulseStart = new long[SLOTS];
    private static Object lastPlayer;

    private HotbarBounceTracker() {}

    /** Resets cached counts and active pulses on world join/disconnect. */
    public static void resetSession() {
        lastPlayer = null;
        java.util.Arrays.fill(lastCount, 0);
        java.util.Arrays.fill(pulseStart, 0L);
    }

    public static void tickAndRender(GuiGraphicsExtractor ctx, Minecraft mc) {
        if (mc.player == null) {
            lastPlayer = null;
            return;
        }

        if (mc.player != lastPlayer) {
            lastPlayer = mc.player;
            for (int i = 0; i < SLOTS; i++) {
                ItemStack s = mc.player.getInventory().getItem(i);
                lastCount[i] = s == null ? 0 : s.getCount();
                pulseStart[i] = 0L;
            }
            return;
        }

        long now = System.nanoTime();

        for (int i = 0; i < SLOTS; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            int count = stack == null ? 0 : stack.getCount();
            if (count > lastCount[i]) pulseStart[i] = now;
            lastCount[i] = count;
        }

        // Render pulses. Hotbar is 182x22 centered horizontally: 1px outer border
        // plus nine 20x20 slots (16x16 item icons centered at +2,+2 inside each slot).
        int screenW = ctx.guiWidth();
        int screenH = ctx.guiHeight();
        int hotbarW = 182;
        int hotbarX = (screenW - hotbarW) / 2;
        int hotbarY = screenH - 22;

        for (int i = 0; i < SLOTS; i++) {
            long start = pulseStart[i];
            if (start == 0L) continue;
            long age = now - start;
            if (age < 0L || age > PULSE_NANOS) {
                pulseStart[i] = 0L;
                continue;
            }
            float t = age / (float) PULSE_NANOS; // 0..1
            float alpha = 1f - t;
            alpha = alpha * alpha; // ease-out
            int alphaByte = Math.round(alpha * 200f);
            if (alphaByte < 4) continue;
            int color = (alphaByte << 24) | 0x00FFFFFF;
            int slotX = hotbarX + 1 + i * 20;
            int slotY = hotbarY + 1;
            // Pulse outline expands symmetrically around the 20x20 slot frame.
            int expand = Math.round(t * 2f);
            RoundedRect.outline(ctx,
                    slotX - expand, slotY - expand,
                    slotX + 20 + expand, slotY + 20 + expand,
                    2, color);
        }
    }
}
