package com.aurora.client.mixin;

import com.aurora.client.util.GuiFlatFaces;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * GUI Flat Faces (ADR 0009): inside a GUI item atlas drawing
 * ({@code GuiItemAtlasFlatFacesMixin}), a quad with no area on screen is not
 * written ({@link GuiFlatFaces}). 1.21.11 writes the main, glint and outline
 * passes of an item in {@code renderItem}.
 */
@Mixin(ItemRenderer.class)
public abstract class ItemFeatureRendererFlatFacesMixin {
    @WrapOperation(method = "renderQuadList", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/resources/model/geometry/BakedQuad;FFFFII)V"))
    private static void aurora$skipEdgeOn(VertexConsumer buffer, PoseStack.Pose pose, BakedQuad quad, float red, float green, float blue, float alpha, int light, int overlay,
            Operation<Void> original) {
        if (!GuiFlatFaces.skip(pose, quad)) original.call(buffer, pose, quad, red, green, blue, alpha, light, overlay);
    }
}
