package com.aurora.client.feature.impl;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.object.equipment.ShieldModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.entity.BannerPatternLayers;

/** One translucent pass over the vanilla model, using its original 64x64 UVs. */
public final class ShieldStatusRenderer {
    private ShieldStatusRenderer() {}

    private static final Identifier FULL = mask("white");
    private static final Identifier RIM = mask("rim");
    private static final Identifier BANNER = mask("banner");
    private static final Identifier BANNER_RIM = mask("banner_rim");

    private static Identifier mask(String name) {
        return Identifier.fromNamespaceAndPath("aurora", "textures/shield/" + name + ".png");
    }

    public static void submit(ShieldModel model, DataComponentMap components, PoseStack pose,
                              SubmitNodeCollector collector, int light, int overlay, int outline) {
        int color = ShieldStatusFeature.resolveOverlayArgb();
        if ((color >>> 24) == 0) return;

        boolean decorated = components != null && (components.has(DataComponents.BASE_COLOR)
                || !components.getOrDefault(DataComponents.BANNER_PATTERNS, BannerPatternLayers.EMPTY).layers().isEmpty());
        boolean rim = AuroraConfig.get().shieldStatusHighlightRim;
        // The banner's 10x20 face stays clear even at full opacity. With rim highlighting
        // the inset wood takes half the tint, leaving the rim and handle at picker opacity.
        Identifier texture = decorated ? (rim ? BANNER_RIM : BANNER) : (rim ? RIM : FULL);
        var type = RenderTypes.entityTranslucent(texture);
        NativeUi.submitModelPart(collector, model.handle(), pose, type, light, overlay, null, color, outline);
        NativeUi.submitModelPart(collector, model.plate(), pose, type, light, overlay, null, color, outline);
    }
}
