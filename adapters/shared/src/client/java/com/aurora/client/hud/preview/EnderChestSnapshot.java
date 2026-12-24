package com.aurora.client.hud.preview;

import net.minecraft.client.Minecraft;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Client-side cache of the local player's ender chest contents.
 *
 * <p>On 1.21.x the container backing the open ender chest screen is a fresh
 * {@code SimpleContainer} created when the screen opens, not the
 * {@code PlayerEnderChestContainer} attached to {@code Player}, so reading
 * {@code player.getEnderChestInventory()} on the client always returns
 * empty stacks. This class captures the live menu's contents while the
 * ender chest screen is open (see {@code AuroraClient} tick hook) and
 * exposes a stable snapshot for the tooltip mixin.
 */
public final class EnderChestSnapshot {

    private static final ItemStack[] CACHE = new ItemStack[27];
    private static List<ItemStack> snapshotView = List.of();
    // A new connection must never inherit the previous server's inventory or keep it alive.
    private static java.lang.ref.WeakReference<Object> capturedOn = new java.lang.ref.WeakReference<>(null);

    static { Arrays.fill(CACHE, ItemStack.EMPTY); }

    private EnderChestSnapshot() {}

    /** Mirror the chest container's 27 slots into the cache, copying only changed slots. */
    public static void capture(ChestMenu menu) {
        if (menu.getRowCount() != 3) return;
        Container c = menu.getContainer();
        if (c.getContainerSize() < 27) return;
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null) return;
        boolean changed = capturedOn.get() != connection;
        if (changed) Arrays.fill(CACHE, ItemStack.EMPTY);
        for (int i = 0; i < 27; i++) {
            ItemStack item = c.getItem(i);
            if (!ItemStack.matches(CACHE[i], item)) {
                CACHE[i] = item.isEmpty() ? ItemStack.EMPTY : item.copy();
                changed = true;
            }
        }
        if (changed) {
            snapshotView = Collections.unmodifiableList(new ArrayList<>(Arrays.asList(CACHE)));
            capturedOn = new java.lang.ref.WeakReference<>(connection);
        }
    }

    /** Read-only view of the most recently captured slots. */
    public static List<ItemStack> view() {
        return hasData() ? snapshotView : List.of();
    }

    public static boolean hasData() {
        var client = Minecraft.getInstance();
        return client != null && client.getConnection() != null && capturedOn.get() == client.getConnection();
    }
}
