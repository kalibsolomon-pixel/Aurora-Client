package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.preview.AuroraContainerTooltipData;
import com.aurora.client.hud.preview.EnderChestSnapshot;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.EnderChestBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * Injects Aurora's rich container preview into {@link Item#getTooltipImage}
 * for carried container blocks and the local player's ender chest.
 *
 * <p>Shulker contents come from the stack's {@link DataComponents#CONTAINER}
 * component. Ender chest contents are mirrored from the open ender chest
 * screen via {@link EnderChestSnapshot} (the client-side
 * {@code PlayerEnderChestContainer} is not populated by vanilla on 1.21.x).
 *
 * <p>Bundles are unaffected because {@code BundleItem} overrides
 * {@code getTooltipImage} and Java polymorphism dispatches to that
 * override before this mixin's HEAD inject runs.
 */
@Mixin(Item.class)
public class ItemTooltipImageMixin {

    @Unique private static final List<ItemStack> EMPTY_MARKER = List.of();
    @Unique private static final WeakHashMap<ItemContainerContents, List<ItemStack>> CONTAINER_CACHE = new WeakHashMap<>();

    @Inject(method = "getTooltipImage", at = @At("HEAD"), cancellable = true)
    private void aurora$injectContainerPreview(ItemStack stack,
                                               CallbackInfoReturnable<Optional<TooltipComponent>> cir) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.containerPreviewEnabled) return;

        Item self = (Item) (Object) this;

        // ---- Ender Chest (snapshot of the local screen's contents) ----
        if (cfg.containerPreviewEnderChest && self instanceof BlockItem bi
                && bi.getBlock() instanceof EnderChestBlock) {
            if (EnderChestSnapshot.hasData()) {
                cir.setReturnValue(Optional.of(new AuroraContainerTooltipData(
                        EnderChestSnapshot.view(), 9, 3,
                        cfg.containerPreviewShowCounts)));
            }
            return;
        }

        // Only inspect contents already present on a carried block. Ender chests use the local snapshot above.
        if (!(self instanceof BlockItem block) || block.getBlock() instanceof EnderChestBlock) return;
        boolean shulker = block.getBlock() instanceof ShulkerBoxBlock;
        if (!(shulker ? cfg.containerPreviewShulker : cfg.containerPreviewOtherBlocks)) return;
        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        if (contents == null || contents == ItemContainerContents.EMPTY) return;

        List<ItemStack> cached = CONTAINER_CACHE.get(contents);
        if (cached == null) {
            // Serialized containers can have sparse stacks. Keep their slot indices and
            // leave oversized grids to the vanilla tooltip instead of clipping the tail.
            var buf = NonNullList.withSize(shulker ? 27 : 256, ItemStack.EMPTY);
            contents.copyInto(buf);
            int used = buf.size();
            while (used > 0 && buf.get(used - 1).isEmpty()) used--;
            int slots = shulker ? 27 : (used + 8) / 9 * 9;
            cached = used == 0 || slots > 54 ? EMPTY_MARKER : List.copyOf(buf.subList(0, slots));
            if (CONTAINER_CACHE.size() > 128) CONTAINER_CACHE.clear();
            CONTAINER_CACHE.put(contents, cached);
        }
        if (cached == EMPTY_MARKER) return;

        cir.setReturnValue(Optional.of(new AuroraContainerTooltipData(
                cached, 9, cached.size() / 9,
                cfg.containerPreviewShowCounts)));
    }
}
