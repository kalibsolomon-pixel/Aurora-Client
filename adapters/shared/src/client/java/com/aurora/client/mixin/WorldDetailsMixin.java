package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/** Vanilla builds both metadata labels once. Its #808080 loses contrast on selected rows. */
@Mixin(WorldSelectionList.WorldListEntry.class)
public abstract class WorldDetailsMixin {
    @Shadow @Final private LevelSummary summary;

    // Keep distinct folder names and vanilla's localized timestamp. Only the displayed label changes.
    @ModifyArg(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/chat/Component;literal(Ljava/lang/String;)Lnet/minecraft/network/chat/MutableComponent;",
            ordinal = 1), index = 0, require = 0)
    private String aurora$metadata(String text) {
        if (!AuroraConfig.get().customTitleScreen || summary == null) return text;
        String id = summary.getLevelId();
        if (id.equals(summary.getLevelName()) && text.startsWith(id + " (") && text.endsWith(")"))
            return text.substring(id.length() + 2, text.length() - 1);
        return text;
    }

    // Native baselines start at 1, 12 and 21 within a 32-unit thumbnail.
    // Even out the two gaps without moving the icon or replacing the text widgets.
    @ModifyArg(method = "extractContent", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/StringWidget;setPosition(II)V", ordinal = 0), index = 1, require = 0)
    private int aurora$nameY(int y) {
        return AuroraConfig.get().customTitleScreen ? y + 1 : y;
    }

    @ModifyArg(method = "extractContent", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/StringWidget;setPosition(II)V", ordinal = 2), index = 1, require = 0)
    private int aurora$infoY(int y) {
        return AuroraConfig.get().customTitleScreen ? y + 1 : y;
    }

    @ModifyConstant(method = "<init>", constant = @Constant(intValue = 0xff808080), require = 0)
    private static int aurora$metadataInk(int original) {
        return AuroraConfig.get().customTitleScreen ? ThemeManager.color(ThemeToken.MATERIAL_TEXT_SECONDARY) : original;
    }
}
