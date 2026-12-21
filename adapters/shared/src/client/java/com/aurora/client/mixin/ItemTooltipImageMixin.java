package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.preview.AuroraContainerTooltipData;
import com.aurora.client.hud.preview.EnderChestSnapshot;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.EnderChestBlock;
import org.spongepowered.asm.mixin.Mixin;
import com.aurora.client.hud.preview.ContainerPreviewGrid;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Optional;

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

        List<ItemStack> cached = ContainerPreviewGrid.items(contents, shulker);
        if (cached.isEmpty()) return;

        cir.setReturnValue(Optional.of(new AuroraContainerTooltipData(
                cached, 9, cached.size() / 9,
                cfg.containerPreviewShowCounts)));
    }
}
