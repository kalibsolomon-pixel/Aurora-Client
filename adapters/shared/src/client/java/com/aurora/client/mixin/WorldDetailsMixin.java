package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/** Vanilla builds both metadata labels once. Its #808080 loses contrast on selected rows. */
@Mixin(WorldSelectionList.WorldListEntry.class)
public abstract class WorldDetailsMixin {
    @ModifyConstant(method = "<init>", constant = @Constant(intValue = 0xff808080), require = 0)
    private static int aurora$metadataInk(int original) {
        return AuroraConfig.get().customTitleScreen ? ThemeManager.color(ThemeToken.MATERIAL_TEXT_SECONDARY) : original;
    }
}
