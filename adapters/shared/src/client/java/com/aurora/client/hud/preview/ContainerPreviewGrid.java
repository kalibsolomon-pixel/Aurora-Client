package com.aurora.client.hud.preview;

import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import java.util.List;
import java.util.WeakHashMap;

/** Both tooltip hooks must agree on whether the grid replaces the vanilla text. */
public final class ContainerPreviewGrid {
    private ContainerPreviewGrid() {}
    private static final List<ItemStack> EMPTY_MARKER = List.of();
    private static final WeakHashMap<ItemContainerContents, List<ItemStack>> CONTAINERS = new WeakHashMap<>();

    private static final WeakHashMap<ItemContainerContents, List<ItemStack>> SHULKERS = new WeakHashMap<>();

    public static List<ItemStack> items(ItemContainerContents contents, boolean shulker) {
        var cache = shulker ? SHULKERS : CONTAINERS;
        List<ItemStack> cached = cache.get(contents);
        if (cached == null) {
            // Serialized containers can have sparse stacks. Keep their slot indices and
            // leave oversized grids to the vanilla tooltip instead of clipping the tail.
            var buf = NonNullList.withSize(256, ItemStack.EMPTY);
            contents.copyInto(buf);
            int used = buf.size();
            while (used > 0 && buf.get(used - 1).isEmpty()) used--;
            int slots = shulker ? 27 : (used + 8) / 9 * 9;
            cached = used == 0 || used > slots || slots > 54 ? EMPTY_MARKER : List.copyOf(buf.subList(0, slots));
            if (cache.size() > 128) cache.clear();
            cache.put(contents, cached);
        }
        return cached;
    }
}
